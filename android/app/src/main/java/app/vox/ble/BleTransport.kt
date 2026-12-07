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
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.os.SystemClock
import app.vox.core.LinkTransport
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bluetooth LE links. Every phone is both:
 *  - peripheral: advertises the Vox service and runs a GATT server (links named "p:<address>"), and
 *  - central: scans for the Vox service and connects out (links named "c:<address>").
 * Each link has a send queue, because BLE accepts only one operation at a time.
 * All state changes happen on one handler thread; callbacks to [listener] go through [core].
 */
@SuppressLint("MissingPermission") // The UI requests permissions before calling start().
class BleTransport(context: Context, private val core: Executor) : LinkTransport {

    override var listener: LinkTransport.Listener? = null

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val thread = HandlerThread("vox-ble").apply { start() }
    private val h = Handler(thread.looper)

    private class Link(val id: String, val central: Boolean) {
        var gatt: BluetoothGatt? = null
        var characteristic: BluetoothGattCharacteristic? = null
        var device: BluetoothDevice? = null
        val queue = java.util.ArrayDeque<ByteArray>()
        var busy = false
        var busySince = 0L
    }

    private val linkMap = ConcurrentHashMap<String, Link>()
    private val clientGatts = HashMap<String, BluetoothGatt>() // by scan address, while connecting or connected
    private val blocked = HashMap<String, Long>()               // addresses we must not reconnect to for a while

    private var gattServer: BluetoothGattServer? = null
    private var serverCharacteristic: BluetoothGattCharacteristic? = null

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _status = MutableStateFlow("Stopped")
    val status: StateFlow<String> = _status.asStateFlow()

    private fun setStatus(text: String) {
        _status.value = text
    }

    // ------------------------------------------------------------------ LinkTransport

    override fun links(): Collection<String> = linkMap.keys.toList()

    override fun isCentral(linkId: String): Boolean = linkMap[linkId]?.central == true

    override fun send(linkId: String, data: ByteArray) {
        h.post {
            val link = linkMap[linkId] ?: return@post
            val isVoice = data.size > 1 && data[1].toInt() == 9
            if (isVoice && link.queue.size > 40) return@post // stale audio is worthless
            if (link.queue.size < 4000) link.queue.addLast(data)
            pump(link)
        }
    }

    override fun disconnect(linkId: String) {
        h.post {
            val link = linkMap[linkId] ?: return@post
            if (!link.central) return@post
            val gatt = link.gatt ?: return@post
            blocked[gatt.device.address] = SystemClock.uptimeMillis() + 5 * 60_000
            gatt.disconnect()
        }
    }

    // ------------------------------------------------------------------ lifecycle

    fun start(): Boolean {
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            setStatus("Bluetooth is off. Turn it on.")
            return false
        }
        if (_running.value) return true
        _running.value = true
        setStatus("Starting")
        h.post {
            startGattServer()
            startAdvertising()
            startScanning()
            h.postDelayed(watchdog, 500)
        }
        return true
    }

    fun stop() {
        if (!_running.value) return
        _running.value = false
        h.post {
            h.removeCallbacks(watchdog)
            manager.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
            manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
            for (g in clientGatts.values) runCatching { g.disconnect(); g.close() }
            clientGatts.clear()
            runCatching { gattServer?.close() }
            gattServer = null
            serverCharacteristic = null
            val ids = linkMap.keys.toList()
            linkMap.clear()
            for (id in ids) core.execute { listener?.onLinkDown(id) }
            setStatus("Stopped")
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            for (link in linkMap.values) pump(link)
            if (_running.value) h.postDelayed(this, 500)
        }
    }

    // ------------------------------------------------------------------ sending

    @Suppress("DEPRECATION") // Pre-API-33 overloads still work on every version.
    private fun pump(link: Link) {
        val now = SystemClock.uptimeMillis()
        if (link.busy && now - link.busySince > 800) link.busy = false
        if (link.busy) return
        val data = link.queue.peekFirst() ?: return
        val ok: Boolean = if (link.central) {
            val ch = link.characteristic
            val gatt = link.gatt
            if (ch == null || gatt == null) false else {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                ch.value = data
                gatt.writeCharacteristic(ch)
            }
        } else {
            val ch = serverCharacteristic
            val dev = link.device
            val server = gattServer
            if (ch == null || dev == null || server == null) false else {
                ch.value = data
                server.notifyCharacteristicChanged(dev, ch, false)
            }
        }
        if (ok) {
            link.queue.removeFirst()
            link.busy = true
            link.busySince = now
        } else if (linkMap.containsKey(link.id)) {
            h.postDelayed({ pump(link) }, 25)
        }
    }

    private fun linkReady(link: Link) {
        linkMap[link.id] = link
        core.execute { listener?.onLinkUp(link.id) }
        setStatus("Connected links: ${linkMap.size}")
    }

    private fun linkGone(id: String) {
        if (linkMap.remove(id) != null) core.execute { listener?.onLinkDown(id) }
        setStatus("Connected links: ${linkMap.size}")
    }

    private fun deliver(id: String, data: ByteArray) {
        core.execute { listener?.onData(id, data) }
    }

    // ------------------------------------------------------------------ peripheral side

    private fun startGattServer() {
        val server = manager.openGattServer(appContext, serverCallback)
        val characteristic = BluetoothGattCharacteristic(
            VoxUuids.CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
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
            setStatus("This phone cannot advertise over BLE")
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
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = setStatus("Advertising and scanning")
        override fun onStartFailure(errorCode: Int) = setStatus("Advertising failed (code $errorCode)")
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_CONNECTED) h.post { linkGone("p:" + device.address) }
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
            if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
            if (descriptor.uuid != VoxUuids.CCCD) return
            val id = "p:" + device.address
            if (value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                h.post {
                    if (!linkMap.containsKey(id)) {
                        val link = Link(id, false)
                        link.device = device
                        linkReady(link)
                    }
                }
            } else {
                h.post { linkGone(id) }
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
            if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
            deliver("p:" + device.address, value.copyOf())
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            h.post {
                val link = linkMap["p:" + device.address] ?: return@post
                link.busy = false
                pump(link)
            }
        }
    }

    // ------------------------------------------------------------------ central side

    private fun startScanning() {
        val scanner = manager.adapter.bluetoothLeScanner
        if (scanner == null) {
            setStatus("Bluetooth scanner unavailable")
            return
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(VoxUuids.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, scanCallback)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            h.post {
                val address = device.address
                val until = blocked[address]
                if (until != null && SystemClock.uptimeMillis() < until) return@post
                if (clientGatts.containsKey(address) || clientGatts.size >= 6) return@post
                clientGatts[address] = device.connectGatt(appContext, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
            }
        }

        override fun onScanFailed(errorCode: Int) = setStatus("Scan failed (code $errorCode)")
    }

    @Suppress("DEPRECATION") // Pre-API-33 overloads still work on every version.
    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(512)
            } else {
                h.post {
                    clientGatts.remove(address)
                    runCatching { gatt.close() }
                    linkGone("c:$address")
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val ch = gatt.getService(VoxUuids.SERVICE)?.getCharacteristic(VoxUuids.CHARACTERISTIC)
            val cccd = ch?.getDescriptor(VoxUuids.CCCD)
            if (ch == null || cccd == null) {
                gatt.disconnect()
                return
            }
            gatt.setCharacteristicNotification(ch, true)
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(cccd)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            val address = gatt.device.address
            h.post {
                val id = "c:$address"
                if (!linkMap.containsKey(id)) {
                    val link = Link(id, true)
                    link.gatt = gatt
                    link.characteristic = descriptor.characteristic
                    linkReady(link)
                }
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            h.post {
                val link = linkMap["c:" + gatt.device.address] ?: return@post
                link.busy = false
                pump(link)
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val value = characteristic.value ?: return
            deliver("c:" + gatt.device.address, value.copyOf())
        }
    }
}
