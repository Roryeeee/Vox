package app.vox.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A phone we have seen or are connected to. */
data class Peer(
    val address: String,
    val name: String? = null,
    val rssi: Int? = null,
    val connected: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
)

/**
 * M1: BLE discovery. Every phone is both:
 *  - peripheral: advertises the Vox service and runs a GATT server, and
 *  - central: scans for the Vox service and connects to what it finds.
 * After connecting, both sides exchange a HELLO with their nickname so we can prove the link works.
 *
 * Known M1 limitation: two phones usually connect to each other in BOTH directions, so one phone
 * can show up as two entries. Peer IDs in M2 fix this.
 */
@SuppressLint("MissingPermission") // The UI requests permissions before calling start().
class BleMesh(context: Context, private val nickname: String) {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private val _peers = MutableStateFlow<Map<String, Peer>>(emptyMap())
    val peers: StateFlow<Map<String, Peer>> = _peers.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private var gattServer: BluetoothGattServer? = null
    private var serverCharacteristic: BluetoothGattCharacteristic? = null
    private val subscribers = ConcurrentHashMap<String, BluetoothDevice>()

    private val clients = ConcurrentHashMap<String, BluetoothGatt>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()

    private val hello: ByteArray get() = (HELLO_PREFIX + nickname).toByteArray(Charsets.UTF_8)

    // ---------------------------------------------------------------- lifecycle

    fun start(): Boolean {
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            addLog("Bluetooth is off. Turn it on and try again.")
            return false
        }
        if (_running.value) return true
        startGattServer()
        startAdvertising()
        startScanning()
        _running.value = true
        addLog("Started as \"$nickname\"")
        return true
    }

    fun stop() {
        if (!_running.value) return
        manager.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        clients.values.forEach { runCatching { it.disconnect(); it.close() } }
        clients.clear()
        connecting.clear()
        subscribers.clear()
        runCatching { gattServer?.close() }
        gattServer = null
        serverCharacteristic = null
        _peers.value = emptyMap()
        _running.value = false
        addLog("Stopped")
    }

    // ---------------------------------------------------------------- peripheral side

    private fun startGattServer() {
        val server = manager.openGattServer(appContext, serverCallback)
        val characteristic = BluetoothGattCharacteristic(
            VoxUuids.CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        characteristic.addDescriptor(
            BluetoothGattDescriptor(
                VoxUuids.CCCD,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            ),
        )
        val service = BluetoothGattService(VoxUuids.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(characteristic)
        server.addService(service)
        gattServer = server
        serverCharacteristic = characteristic
    }

    private fun startAdvertising() {
        val advertiser = manager.adapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            addLog("This phone cannot advertise over BLE (peripheral mode unsupported).")
            return
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(VoxUuids.SERVICE))
            .build()
        advertiser.startAdvertising(settings, data, advertiseCallback)
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = addLog("Advertising")
        override fun onStartFailure(errorCode: Int) = addLog("Advertising failed (code $errorCode)")
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                upsert(device.address) { it.copy(connected = true) }
                addLog("Incoming link from ${device.address}")
            } else {
                subscribers.remove(device.address)
                markDisconnected(device.address)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, null)
            }
            if (descriptor.uuid == VoxUuids.CCCD &&
                value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            ) {
                subscribers[device.address] = device
                sendHelloTo(device) // tell the newly connected phone who we are
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, null)
            }
            handleIncoming(device.address, value)
        }
    }

    @Suppress("DEPRECATION") // Pre-API-33 overload; still works on all versions.
    private fun sendHelloTo(device: BluetoothDevice) {
        val characteristic = serverCharacteristic ?: return
        characteristic.value = hello
        gattServer?.notifyCharacteristicChanged(device, characteristic, false)
    }

    // ---------------------------------------------------------------- central side

    private fun startScanning() {
        val scanner = manager.adapter.bluetoothLeScanner
        if (scanner == null) {
            addLog("Cannot scan: Bluetooth scanner unavailable.")
            return
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(VoxUuids.SERVICE)).build())
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY) // M11 will tune this for battery
            .build()
        scanner.startScan(filters, settings, scanCallback)
        addLog("Scanning")
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val address = result.device.address
            upsert(address) { it.copy(rssi = result.rssi, lastSeenMs = System.currentTimeMillis()) }
            if (!clients.containsKey(address) && connecting.add(address)) {
                addLog("Found $address (${result.rssi} dBm), connecting")
                result.device.connectGatt(appContext, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
            }
        }

        override fun onScanFailed(errorCode: Int) = addLog("Scan failed (code $errorCode)")
    }

    @Suppress("DEPRECATION") // Pre-API-33 overloads; still work on all versions.
    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                clients[address] = gatt
                upsert(address) { it.copy(connected = true) }
                gatt.requestMtu(REQUESTED_MTU)
            } else {
                clients.remove(address)
                connecting.remove(address)
                runCatching { gatt.close() }
                markDisconnected(address)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            addLog("MTU with ${gatt.device.address}: $mtu")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val characteristic = gatt.getService(VoxUuids.SERVICE)?.getCharacteristic(VoxUuids.CHARACTERISTIC)
            if (characteristic == null) {
                addLog("${gatt.device.address} has no Vox service, disconnecting")
                gatt.disconnect()
                return
            }
            gatt.setCharacteristicNotification(characteristic, true)
            val cccd = characteristic.getDescriptor(VoxUuids.CCCD)
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(cccd)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            // Notifications are on; now introduce ourselves.
            val characteristic = descriptor.characteristic
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            characteristic.value = hello
            gatt.writeCharacteristic(characteristic)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleIncoming(gatt.device.address, characteristic.value ?: return)
        }
    }

    // ---------------------------------------------------------------- shared

    private fun handleIncoming(address: String, bytes: ByteArray) {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.startsWith(HELLO_PREFIX)) {
            val name = text.removePrefix(HELLO_PREFIX).take(32)
            upsert(address) { it.copy(name = name, lastSeenMs = System.currentTimeMillis()) }
            addLog("Hello from \"$name\" ($address)")
        }
    }

    private fun upsert(address: String, change: (Peer) -> Peer) {
        _peers.update { map -> map + (address to change(map[address] ?: Peer(address))) }
    }

    private fun markDisconnected(address: String) {
        upsert(address) { it.copy(connected = false) }
        addLog("Lost link to $address")
    }

    private fun addLog(message: String) {
        _log.update { (listOf(message) + it).take(MAX_LOG_LINES) }
    }

    private companion object {
        const val HELLO_PREFIX = "HELLO|"
        const val REQUESTED_MTU = 512
        const val MAX_LOG_LINES = 60
    }
}
