package com.example.motosync

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.util.UUID

// Permissions needed for Bluetooth on this phone's Android version
fun blePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BleClusterLink(private val context: Context) : ClusterLink {

    // ---------- What the screen reads ----------
    override var connected by mutableStateOf(false)
    override var active by mutableStateOf(false)
    override var statusText by mutableStateOf("Not connected")
    override var fuelKnown by mutableStateOf(false)
    override var batteryKnown by mutableStateOf(false)
    override var fuelPercent by mutableStateOf(0)
    override var rangeKm by mutableStateOf(0)
    override var batteryVolts by mutableStateOf(0f)
    override var log by mutableStateOf("Nothing sent yet")

    // ---------- Internal state ----------
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = manager.adapter

    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private var errorMessage: String? = null
    private val chars = HashMap<UUID, BluetoothGattCharacteristic>()

    // Bluetooth allows only one operation at a time, so we queue them
    private val queue = ArrayDeque<() -> Boolean>()
    private var busy = false
    private var opId = 0

    // Remembered so a reconnect starts with up-to-date settings
    private var lastStreet = ""
    private var lastBuzz = -1

    private val cccdUuid: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun hasPermissions(): Boolean = blePermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    // ---------- Connect / disconnect ----------

    override fun connect() {
        if (active) return
        if (!hasPermissions()) {
            statusText = "Bluetooth permission needed"
            return
        }
        if (adapter == null || !adapter.isEnabled) {
            statusText = "Turn Bluetooth on"
            return
        }
        errorMessage = null
        active = true
        startScan()
    }

    override fun disconnect() {
        active = false
        main.removeCallbacks(retryRunnable)
        stopScan()
        connected = false
        val g = gatt
        if (g != null) {
            statusText = "Disconnecting..."
            g.disconnect()
            // In case Android never reports the disconnect, clean up anyway
            main.postDelayed({ if (gatt === g) handleDisconnected(g) }, 1500)
        } else {
            statusText = errorMessage ?: "Not connected"
        }
    }

    // ---------- Scanning ----------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            val hasService = result.scanRecord?.serviceUuids?.any { it.uuid == Protocol.SERVICE } == true
            if (name == Protocol.DEVICE_NAME || hasService) {
                main.post {
                    if (scanning) {
                        stopScan()
                        connectTo(result.device)
                    }
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post {
                scanning = false
                statusText = "Scan failed (code $errorCode), retrying..."
                scheduleRetry()
            }
        }
    }

    private val scanTimeout = Runnable {
        if (scanning) {
            stopScan()
            statusText = "${Protocol.DEVICE_NAME} not found, retrying..."
            scheduleRetry()
        }
    }

    private val retryRunnable = Runnable {
        if (active && gatt == null && !scanning) startScan()
    }

    private fun scheduleRetry() {
        main.removeCallbacks(retryRunnable)
        if (active) main.postDelayed(retryRunnable, 3000)
    }

    private fun startScan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            statusText = "Turn Bluetooth on"
            scheduleRetry()
            return
        }
        scanning = true
        statusText = "Searching for ${Protocol.DEVICE_NAME}..."
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        main.postDelayed(scanTimeout, 15000)
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        if (scanning) {
            scanning = false
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        }
    }

    private fun connectTo(device: BluetoothDevice) {
        statusText = "Connecting..."
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    // ---------- Connection events ----------

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (g === gatt) {
                        statusText = "Connected, setting up..."
                        g.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    handleDisconnected(g)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post { setupServices(g) }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int
        ) {
            main.post { busy = false; pump() }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post { busy = false; pump() }
        }

        // Android 13 and newer
        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray
        ) {
            main.post { handleNotification(c.uuid, value) }
        }

        // Android 12 and older
        @Deprecated("Used on Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value ?: return
            main.post { handleNotification(c.uuid, v) }
        }
    }

    private fun handleDisconnected(g: BluetoothGatt) {
        g.close()
        if (g !== gatt) return
        gatt = null
        connected = false
        chars.clear()
        queue.clear()
        busy = false
        if (active) {
            statusText = "Connection lost, reconnecting..."
            scheduleRetry()
        } else {
            statusText = errorMessage ?: "Not connected"
        }
    }

    private fun setupServices(g: BluetoothGatt) {
        if (g !== gatt) return
        val service = g.getService(Protocol.SERVICE)
        if (service == null) {
            errorMessage = "Device found, but it has no MotoSync service"
            statusText = errorMessage!!
            active = false
            g.disconnect()
            return
        }

        chars.clear()
        listOf(
            Protocol.NAVIGATION, Protocol.STREET, Protocol.BUZZ_STRENGTH, Protocol.TEST_BUZZ,
            Protocol.FUEL, Protocol.BATTERY, Protocol.ALERT, Protocol.TRIP
        ).forEach { id -> service.getCharacteristic(id)?.let { chars[id] = it } }

        connected = true
        statusText = "Connected"

        enableNotifications(g, Protocol.FUEL)
        enableNotifications(g, Protocol.BATTERY)

        // Send the latest settings again so a new connection starts up to date
        if (lastBuzz >= 0) {
            write(Protocol.BUZZ_STRENGTH, Protocol.encodeBuzzStrength(lastBuzz), "BUZZ STRENGTH")
        }
        if (lastStreet.isNotEmpty()) {
            write(Protocol.STREET, Protocol.encodeStreet(lastStreet), "STREET")
        }
    }

    // ---------- Operation queue ----------

    private fun enqueue(op: () -> Boolean) {
        if (queue.size >= 30) queue.removeFirst()   // drop the oldest if we fall behind
        queue.addLast(op)
        pump()
    }

    private fun pump() {
        if (busy) return
        val op = queue.removeFirstOrNull() ?: return
        busy = true
        val mine = ++opId
        // Safety net: never get stuck waiting for a reply that doesn't come
        main.postDelayed({
            if (busy && opId == mine) {
                busy = false
                pump()
            }
        }, 2000)
        if (!op()) {
            busy = false
            pump()
        }
    }

    private fun enableNotifications(g: BluetoothGatt, id: UUID) {
        val c = chars[id] ?: return
        g.setCharacteristicNotification(c, true)
        val cccd = c.getDescriptor(cccdUuid) ?: return
        enqueue {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        BluetoothStatusCodes.SUCCESS
            } else {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
        }
    }

    private fun write(id: UUID, bytes: ByteArray, label: String) {
        if (!connected) return
        val c = chars[id] ?: return      // the cluster doesn't offer this one, skip
        val g = gatt ?: return
        record(label, bytes)
        enqueue {
            val type = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType = type
                c.value = bytes
                g.writeCharacteristic(c)
            }
        }
    }

    // ---------- Data coming from the cluster ----------

    private fun handleNotification(id: UUID, value: ByteArray) {
        when (id) {
            Protocol.FUEL -> {
                Protocol.decodeFuel(value)?.let {
                    fuelPercent = it.percent
                    rangeKm = it.rangeKm
                    fuelKnown = true
                }
                record("FUEL (received)", value)
            }
            Protocol.BATTERY -> {
                Protocol.decodeBattery(value)?.let {
                    batteryVolts = it
                    batteryKnown = true
                }
                record("BATTERY (received)", value)
            }
        }
    }

    private fun record(label: String, bytes: ByteArray) {
        val line = "$label: ${Protocol.toHex(bytes)}"
        log = (line + "\n" + log).lines().take(8).joinToString("\n")
    }

    // ---------- Messages the app sends ----------

    override fun sendNavigation(direction: Int, distanceM: Int) =
        write(Protocol.NAVIGATION, Protocol.encodeNavigation(direction, distanceM), "NAV")

    override fun sendStreet(name: String) {
        lastStreet = name
        write(Protocol.STREET, Protocol.encodeStreet(name), "STREET")
    }

    override fun sendTrip(etaMin: Int, remainingM: Int) =
        write(Protocol.TRIP, Protocol.encodeTrip(etaMin, remainingM), "TRIP")

    override fun sendBuzzStrength(percent: Int) {
        lastBuzz = percent
        write(Protocol.BUZZ_STRENGTH, Protocol.encodeBuzzStrength(percent), "BUZZ STRENGTH")
    }

    override fun sendTestBuzz(which: Int) =
        write(Protocol.TEST_BUZZ, Protocol.encodeTestBuzz(which), "TEST BUZZ")
}