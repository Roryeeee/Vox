import CoreBluetooth
import Foundation
import UIKit
import VoxCore

struct Peer: Identifiable {
    let id: String
    var name: String?
    var rssi: Int?
    var connected: Bool
    var lastSeen: Date
}

/// M1: BLE discovery, mirroring android/.../ble/BleMesh.kt.
/// Every phone is both:
///  - peripheral: advertises the Vox service and accepts writes, and
///  - central: scans for the Vox service and connects to what it finds.
/// After connecting, both sides exchange `HELLO|<nickname>`.
///
/// Known M1 limitations: two phones usually connect in both directions, so one phone can show up
/// twice (M2 peer IDs fix this). While the app is in the background iOS hides the advertised
/// service UUID, so Android can't find it; keep the app open on screen for now.
final class BleMesh: NSObject, ObservableObject {
    @Published private(set) var peers: [String: Peer] = [:]
    @Published private(set) var log: [String] = []
    @Published private(set) var running = false

    let nickname: String

    private static let helloPrefix = "HELLO|"
    private let serviceUUID = CBUUID(string: VoxUUIDs.service)
    private let characteristicUUID = CBUUID(string: VoxUUIDs.characteristic)

    private var central: CBCentralManager?
    private var peripheralManager: CBPeripheralManager?
    private var wantRunning = false

    // Peripheral (server) side
    private var serverCharacteristic: CBMutableCharacteristic?
    private var serviceAdded = false
    private var subscribers: [UUID: CBCentral] = [:]
    private var pendingHellos: [CBCentral] = []

    // Central (client) side. CoreBluetooth only keeps weak references, so we hold peripherals ourselves.
    private var discovered: [UUID: CBPeripheral] = [:]

    override init() {
        let saved = UserDefaults.standard.string(forKey: "nickname")
        if let saved {
            nickname = saved
        } else {
            let generated = "anon\(Int.random(in: 1000...9999))"
            UserDefaults.standard.set(generated, forKey: "nickname")
            nickname = generated
        }
        super.init()
    }

    private var hello: Data { Data((Self.helloPrefix + nickname).utf8) }

    // MARK: lifecycle

    func start() {
        guard !wantRunning else { return }
        wantRunning = true
        running = true
        UIApplication.shared.isIdleTimerDisabled = true // keep the screen on while the mesh runs
        addLog("Started as \"\(nickname)\"")
        // Creating the managers triggers the Bluetooth permission prompt the first time.
        if central == nil { central = CBCentralManager(delegate: self, queue: nil) }
        if peripheralManager == nil { peripheralManager = CBPeripheralManager(delegate: self, queue: nil) }
        startScanning()
        setupServer()
    }

    func stop() {
        guard wantRunning else { return }
        wantRunning = false
        central?.stopScan()
        for peripheral in discovered.values { central?.cancelPeripheralConnection(peripheral) }
        discovered.removeAll()
        peripheralManager?.stopAdvertising()
        peripheralManager?.removeAllServices()
        serviceAdded = false
        serverCharacteristic = nil
        subscribers.removeAll()
        pendingHellos.removeAll()
        peers = [:]
        running = false
        UIApplication.shared.isIdleTimerDisabled = false
        addLog("Stopped")
    }

    // MARK: setup helpers

    private func startScanning() {
        guard wantRunning, let central, central.state == .poweredOn else { return }
        central.scanForPeripherals(
            withServices: [serviceUUID],
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
        )
        addLog("Scanning")
    }

    private func setupServer() {
        guard wantRunning, let peripheralManager, peripheralManager.state == .poweredOn, !serviceAdded else { return }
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
        peripheralManager.add(service)
    }

    private func sendHello(to subscriber: CBCentral) {
        guard let peripheralManager, let characteristic = serverCharacteristic else { return }
        let sent = peripheralManager.updateValue(hello, for: characteristic, onSubscribedCentrals: [subscriber])
        if !sent { pendingHellos.append(subscriber) } // retried in peripheralManagerIsReady
    }

    // MARK: shared

    private func handleIncoming(from id: String, data: Data) {
        guard let text = String(data: data, encoding: .utf8), text.hasPrefix(Self.helloPrefix) else { return }
        let name = String(text.dropFirst(Self.helloPrefix.count).prefix(32))
        upsert(id) { $0.name = name; $0.lastSeen = Date() }
        addLog("Hello from \"\(name)\" (\(id.prefix(8)))")
    }

    private func upsert(_ id: String, _ change: (inout Peer) -> Void) {
        var peer = peers[id] ?? Peer(id: id, name: nil, rssi: nil, connected: false, lastSeen: Date())
        change(&peer)
        peers[id] = peer
    }

    private func markDisconnected(_ id: String) {
        upsert(id) { $0.connected = false }
        addLog("Lost link to \(id.prefix(8))")
    }

    private func addLog(_ message: String) {
        log.insert(message, at: 0)
        if log.count > 60 { log.removeLast() }
    }
}

// MARK: - Central role (scan + connect)

extension BleMesh: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: startScanning()
        case .poweredOff: addLog("Bluetooth is off. Turn it on.")
        case .unauthorized: addLog("Bluetooth permission denied. Enable it in Settings > Vox.")
        case .unsupported: addLog("Bluetooth LE is not supported on this device.")
        default: break
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let id = peripheral.identifier
        upsert(id.uuidString) { $0.rssi = RSSI.intValue; $0.lastSeen = Date() }
        guard discovered[id] == nil else { return }
        discovered[id] = peripheral
        peripheral.delegate = self
        addLog("Found \(id.uuidString.prefix(8)) (\(RSSI) dBm), connecting")
        central.connect(peripheral)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        upsert(peripheral.identifier.uuidString) { $0.connected = true }
        peripheral.discoverServices([serviceUUID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        discovered.removeValue(forKey: peripheral.identifier)
        addLog("Connect failed: \(error?.localizedDescription ?? "unknown")")
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        discovered.removeValue(forKey: peripheral.identifier)
        markDisconnected(peripheral.identifier.uuidString)
    }
}

extension BleMesh: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == serviceUUID }) else {
            addLog("\(peripheral.identifier.uuidString.prefix(8)) has no Vox service, disconnecting")
            central?.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.discoverCharacteristics([characteristicUUID], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let characteristic = service.characteristics?.first(where: { $0.uuid == characteristicUUID }) else {
            central?.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.setNotifyValue(true, for: characteristic)
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didUpdateNotificationStateFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        if let error {
            addLog("Subscribe failed: \(error.localizedDescription)")
            return
        }
        // Notifications are on; now introduce ourselves.
        if characteristic.isNotifying {
            peripheral.writeValue(hello, for: characteristic, type: .withoutResponse)
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let value = characteristic.value else { return }
        handleIncoming(from: peripheral.identifier.uuidString, data: value)
    }
}

// MARK: - Peripheral role (advertise + accept writes)

extension BleMesh: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        switch peripheral.state {
        case .poweredOn: setupServer()
        case .unsupported: addLog("This device cannot advertise over BLE.")
        default: break
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error {
            addLog("Could not add service: \(error.localizedDescription)")
            serviceAdded = false
            return
        }
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [serviceUUID]])
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        if let error {
            addLog("Advertising failed: \(error.localizedDescription)")
        } else {
            addLog("Advertising")
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didSubscribeTo characteristic: CBCharacteristic) {
        subscribers[central.identifier] = central
        upsert(central.identifier.uuidString) { $0.connected = true }
        addLog("Incoming link from \(central.identifier.uuidString.prefix(8))")
        sendHello(to: central) // tell the newly connected phone who we are
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom characteristic: CBCharacteristic) {
        subscribers.removeValue(forKey: central.identifier)
        markDisconnected(central.identifier.uuidString)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for request in requests {
            if let value = request.value {
                handleIncoming(from: request.central.identifier.uuidString, data: value)
            }
        }
    }

    func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        let waiting = pendingHellos
        pendingHellos.removeAll()
        waiting.forEach { sendHello(to: $0) }
    }
}
