import CoreBluetooth
import Foundation
import VoxCore

/// Bluetooth LE links. Every phone is both:
///  - peripheral: advertises the Vox service and accepts writes (links named "p:<id>"), and
///  - central: scans for the Vox service and connects out (links named "c:<id>").
/// Each link has a send queue, because BLE accepts only a limited number of packets at a time.
/// CoreBluetooth callbacks all arrive on the main queue; `links()`/`isCentral()` are safe from any thread.
final class BleTransport: NSObject, LinkTransport, ObservableObject {
    weak var listener: LinkTransportListener?

    @Published private(set) var status = "Stopped"
    @Published private(set) var running = false

    private let serviceUUID = CBUUID(string: VoxUUIDs.service)
    private let characteristicUUID = CBUUID(string: VoxUUIDs.characteristic)

    private final class Link {
        let id: String
        let central: Bool
        var peripheral: CBPeripheral?
        var characteristic: CBCharacteristic?
        var subscriber: CBCentral?
        var queue = [Data]()
        init(id: String, central: Bool) {
            self.id = id
            self.central = central
        }
    }

    private var centralManager: CBCentralManager?
    private var peripheralManager: CBPeripheralManager?
    private var wantRunning = false

    private var serverCharacteristic: CBMutableCharacteristic?
    private var serviceAdded = false

    private var linkMap = [String: Link]()           // main queue only
    private var discovered = [UUID: CBPeripheral]()  // main queue only
    private var blocked = [UUID: Date]()             // peripherals we must not reconnect to for a while

    private let lock = NSLock()
    private var snapshotIds = [String]()
    private var snapshotCentral = [String: Bool]()

    // MARK: LinkTransport (any thread)

    func links() -> [String] {
        lock.lock()
        defer { lock.unlock() }
        return snapshotIds
    }

    func isCentral(_ linkId: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return snapshotCentral[linkId] ?? false
    }

    func send(_ linkId: String, _ data: Data) {
        DispatchQueue.main.async {
            guard let link = self.linkMap[linkId] else { return }
            let isVoice = data.count > 1 && data[data.startIndex + 1] == 9
            if isVoice && link.queue.count > 40 { return } // stale audio is worthless
            if link.queue.count < 4000 { link.queue.append(data) }
            self.pump(link)
        }
    }

    func disconnect(_ linkId: String) {
        DispatchQueue.main.async {
            guard let link = self.linkMap[linkId], link.central, let peripheral = link.peripheral else { return }
            self.blocked[peripheral.identifier] = Date().addingTimeInterval(300)
            self.centralManager?.cancelPeripheralConnection(peripheral)
        }
    }

    // MARK: lifecycle (main thread)

    func start() {
        guard !wantRunning else { return }
        wantRunning = true
        running = true
        status = "Starting"
        // Creating the managers triggers the Bluetooth permission prompt the first time.
        if centralManager == nil { centralManager = CBCentralManager(delegate: self, queue: nil) }
        if peripheralManager == nil { peripheralManager = CBPeripheralManager(delegate: self, queue: nil) }
        startScanning()
        setupServer()
    }

    func stop() {
        guard wantRunning else { return }
        wantRunning = false
        running = false
        centralManager?.stopScan()
        for p in discovered.values { centralManager?.cancelPeripheralConnection(p) }
        discovered.removeAll()
        peripheralManager?.stopAdvertising()
        peripheralManager?.removeAllServices()
        serviceAdded = false
        serverCharacteristic = nil
        let ids = Array(linkMap.keys)
        linkMap.removeAll()
        refreshSnapshot()
        for id in ids { listener?.linkDown(id) }
        status = "Stopped"
    }

    private func refreshSnapshot() {
        lock.lock()
        snapshotIds = Array(linkMap.keys)
        snapshotCentral = linkMap.mapValues { $0.central }
        lock.unlock()
    }

    private func linkReady(_ link: Link) {
        linkMap[link.id] = link
        refreshSnapshot()
        status = "Connected links: \(linkMap.count)"
        listener?.linkUp(link.id)
    }

    private func linkGone(_ id: String) {
        if linkMap.removeValue(forKey: id) != nil {
            refreshSnapshot()
            listener?.linkDown(id)
        }
        status = "Connected links: \(linkMap.count)"
    }

    private func startScanning() {
        guard wantRunning, let central = centralManager, central.state == .poweredOn else { return }
        central.scanForPeripherals(withServices: [serviceUUID], options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        status = "Scanning"
    }

    private func setupServer() {
        guard wantRunning, let pm = peripheralManager, pm.state == .poweredOn, !serviceAdded else { return }
        let characteristic = CBMutableCharacteristic(
            type: characteristicUUID,
            properties: [.writeWithoutResponse, .notify],
            value: nil,
            permissions: [.writeable]
        )
        let service = CBMutableService(type: serviceUUID, primary: true)
        service.characteristics = [characteristic]
        serverCharacteristic = characteristic
        serviceAdded = true
        pm.add(service)
    }

    // MARK: sending

    private func pump(_ link: Link) {
        while let data = link.queue.first {
            if link.central {
                guard let peripheral = link.peripheral, let ch = link.characteristic, peripheral.canSendWriteWithoutResponse else { return }
                peripheral.writeValue(data, for: ch, type: .withoutResponse)
            } else {
                guard let pm = peripheralManager, let ch = serverCharacteristic, let sub = link.subscriber else { return }
                if !pm.updateValue(data, for: ch, onSubscribedCentrals: [sub]) { return } // retried in peripheralManagerIsReady
            }
            link.queue.removeFirst()
        }
    }

    private func pumpAll() {
        for link in linkMap.values { pump(link) }
    }
}

// MARK: - Central role (scan + connect)

extension BleTransport: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: startScanning()
        case .poweredOff: status = "Bluetooth is off. Turn it on."
        case .unauthorized: status = "Bluetooth permission denied. Enable it in Settings > Vox."
        case .unsupported: status = "Bluetooth LE is not supported on this device."
        default: break
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let id = peripheral.identifier
        if let until = blocked[id], Date() < until { return }
        guard discovered[id] == nil, discovered.count < 6 else { return }
        discovered[id] = peripheral // CoreBluetooth keeps only weak references, so we hold it
        peripheral.delegate = self
        central.connect(peripheral)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([serviceUUID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        discovered.removeValue(forKey: peripheral.identifier)
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        discovered.removeValue(forKey: peripheral.identifier)
        linkGone("c:" + peripheral.identifier.uuidString)
    }
}

extension BleTransport: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == serviceUUID }) else {
            centralManager?.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.discoverCharacteristics([characteristicUUID], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let ch = service.characteristics?.first(where: { $0.uuid == characteristicUUID }) else {
            centralManager?.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.setNotifyValue(true, for: ch)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        guard error == nil, characteristic.isNotifying else { return }
        let id = "c:" + peripheral.identifier.uuidString
        guard linkMap[id] == nil else { return }
        let link = Link(id: id, central: true)
        link.peripheral = peripheral
        link.characteristic = characteristic
        linkReady(link)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let value = characteristic.value else { return }
        listener?.linkData("c:" + peripheral.identifier.uuidString, value)
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        if let link = linkMap["c:" + peripheral.identifier.uuidString] { pump(link) }
    }
}

// MARK: - Peripheral role (advertise + accept writes)

extension BleTransport: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        switch peripheral.state {
        case .poweredOn: setupServer()
        case .unsupported: status = "This device cannot advertise over BLE."
        default: break
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error {
            status = "Could not add service: \(error.localizedDescription)"
            serviceAdded = false
            return
        }
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [serviceUUID]])
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        if let error { status = "Advertising failed: \(error.localizedDescription)" }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didSubscribeTo characteristic: CBCharacteristic) {
        let id = "p:" + central.identifier.uuidString
        guard linkMap[id] == nil else { return }
        let link = Link(id: id, central: false)
        link.subscriber = central
        linkReady(link)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom characteristic: CBCharacteristic) {
        linkGone("p:" + central.identifier.uuidString)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for request in requests {
            if let value = request.value {
                listener?.linkData("p:" + request.central.identifier.uuidString, value)
            }
        }
    }

    func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        pumpAll()
    }
}
