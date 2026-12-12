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
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.util.UUID
import motosync.security.BleDiagnostics
import motosync.security.BlePayloadError
import motosync.security.BlePayloadKind
import motosync.security.BlePayloadValidation
import motosync.security.ReconnectSettings
import motosync.security.BleFreshness
import motosync.security.BleFreshnessDeadlines
import motosync.security.FreshnessOutcome
import motosync.security.FreshnessStatus
import motosync.security.TimedSignal
import motosync.security.DiagnosticDirection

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
    private val diagnostics = BleDiagnostics()

    // ---------- Internal state ----------
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = manager.adapter

    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private var errorMessage: String? = null
    private val chars = HashMap<UUID, BluetoothGattCharacteristic>()

    private val fuelDeadlineMs = BuildConfig.MOTOSYNC_FUEL_FRESHNESS_MS
    private val batteryDeadlineMs = BuildConfig.MOTOSYNC_BATTERY_FRESHNESS_MS
    // Navigation on Android is outbound. This tracker receives telemetry only.
    private val freshness = BleFreshness(BleFreshnessDeadlines(Long.MAX_VALUE, fuelDeadlineMs, batteryDeadlineMs))
    private var telemetryConnection: Long? = null
    private val telemetryExpiry = Runnable { refreshTelemetry() }

    // Bluetooth allows only one operation at a time, so we queue them
    private val queue = ArrayDeque<() -> Boolean>()
    private var busy = false
    private var opId = 0

    // Remembered so a reconnect starts with up-to-date settings
    private val reconnectSettings = ReconnectSettings()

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
        clearTelemetry()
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
                    if (g === gatt && active) {
                        statusText = "Connected, setting up..."
                        g.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    handleDisconnected(g)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g === gatt && active) {
                    if (status == BluetoothGatt.GATT_SUCCESS) setupServices(g) else g.disconnect()
                }
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int
        ) {
            main.post { if (g === gatt && connected) { busy = false; pump() } }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post { if (g === gatt && connected) { busy = false; pump() } }
        }

        // Android 13 and newer
        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray
        ) {
            val id = c.uuid
            main.post { handleNotification(g, id, value) }
        }

        // Android 12 and older
        @Deprecated("Used on Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val id = c.uuid
            val value = c.value?.copyOf() ?: return
            main.post { handleNotification(g, id, value) }
        }
    }

    private fun handleDisconnected(g: BluetoothGatt) {
        g.close()
        if (g !== gatt) return
        gatt = null
        connected = false
        clearTelemetry()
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
        if (g !== gatt || !active || connected) return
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

        telemetryConnection = freshness.connect()
        connected = true
        statusText = "Connected"

        enableNotifications(g, Protocol.FUEL)
        enableNotifications(g, Protocol.BATTERY)

        // Send the latest settings again so a new connection starts up to date
        reconnectSettings.strengthForReconnect()?.let {
            write(Protocol.BUZZ_STRENGTH, it, BlePayloadKind.VibrationStrength)
        }
        reconnectSettings.streetForReconnect()?.let {
            write(Protocol.STREET, it, BlePayloadKind.Street)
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

    private fun write(id: UUID, bytes: ByteArray?, kind: BlePayloadKind) {
        if (!connected) return
        val c = chars[id] ?: return      // the cluster doesn't offer this one, skip
        val g = gatt ?: return
        if (bytes == null) {
            record(kind, DiagnosticDirection.Outbound, 0, BlePayloadError.InvalidEnum)
            return
        }
        val rejection = BlePayloadValidation.validate(kind, bytes)
        record(kind, DiagnosticDirection.Outbound, bytes.size, rejection)
        if (rejection != BlePayloadError.None) return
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

    private fun handleNotification(g: BluetoothGatt, id: UUID, value: ByteArray) {
        if (g !== gatt || !connected) return
        val kind = when (id) {
            Protocol.FUEL -> BlePayloadKind.Fuel
            Protocol.BATTERY -> BlePayloadKind.Battery
            else -> BlePayloadKind.Unsupported
        }
        val connection = telemetryConnection
        if (connection == null) {
            record(kind, DiagnosticDirection.Inbound, value.size, BlePayloadError.InvalidConfiguration)
            return
        }

        val result = freshness.receive(connection, kind, value, SystemClock.elapsedRealtime())
        val rejection = when (result.outcome) {
            FreshnessOutcome.Applied -> BlePayloadError.None
            FreshnessOutcome.RejectedPayload -> result.validationError
            else -> BlePayloadError.InvalidConfiguration
        }
        record(kind, DiagnosticDirection.Inbound, value.size, rejection)
        if (result.outcome != FreshnessOutcome.RejectedPayload) refreshTelemetry()
    }

    fun refreshTelemetry() {
        main.removeCallbacks(telemetryExpiry)
        if (telemetryConnection == null) return
        val now = SystemClock.elapsedRealtime()
        freshness.poll(now)
        publishTelemetry()
        val delay = listOfNotNull(
            remaining(freshness.fuel, fuelDeadlineMs, now),
            remaining(freshness.batteryDecivolts, batteryDeadlineMs, now)
        ).minOrNull()
        if (delay != null) main.postDelayed(telemetryExpiry, delay.coerceAtMost(Int.MAX_VALUE.toLong()))
    }

    private fun remaining(signal: TimedSignal<*>, deadline: Long, now: Long): Long? =
        when (signal.status) {
            FreshnessStatus.Valid, FreshnessStatus.Fault -> deadline - (now - signal.timestampMs)
            else -> null
        }

    private fun clearTelemetry() {
        main.removeCallbacks(telemetryExpiry)
        telemetryConnection?.let { freshness.disconnect(it) }
        telemetryConnection = null
        publishTelemetry()
    }

    private fun publishTelemetry() {
        val fuel = freshness.fuel
        val battery = freshness.batteryDecivolts
        fuelKnown = fuel.status == FreshnessStatus.Valid || fuel.status == FreshnessStatus.Fault
        fuelPercent = if (fuelKnown) fuel.value?.percent ?: 0 else 0
        rangeKm = if (fuel.status == FreshnessStatus.Valid) fuel.value?.rangeKm ?: 0 else 0
        batteryKnown = battery.status == FreshnessStatus.Valid
        batteryVolts = if (batteryKnown) (battery.value ?: 0) / 10f else 0f
    }

    private fun record(
        kind: BlePayloadKind,
        direction: DiagnosticDirection,
        length: Int,
        rejection: BlePayloadError = BlePayloadError.None
    ) {
        diagnostics.record(kind, direction, length, rejection)
        log = diagnostics.summary()
    }

    // ---------- Messages the app sends ----------

    override fun sendNavigation(direction: Int, distanceM: Int) {
        if (direction == Protocol.DIR_OFF) reconnectSettings.clearStreet()
        write(Protocol.NAVIGATION, Protocol.validatedNavigation(direction, distanceM), BlePayloadKind.Navigation)
    }

    override fun sendStreet(name: String) {
        val bytes = Protocol.encodeStreet(name)
        val error = reconnectSettings.rememberStreet(bytes)
        if (error == BlePayloadError.None) write(Protocol.STREET, bytes, BlePayloadKind.Street)
        else record(BlePayloadKind.Street, DiagnosticDirection.Outbound, bytes.size, error)
    }

    override fun sendTrip(etaMin: Int, remainingM: Int) =
        write(Protocol.TRIP, Protocol.encodeTrip(etaMin, remainingM), BlePayloadKind.Trip)

    override fun sendBuzzStrength(percent: Int) {
        if (percent !in 0..100) {
            record(BlePayloadKind.VibrationStrength, DiagnosticDirection.Outbound, 0, BlePayloadError.OutOfRange)
            return
        }
        val bytes = Protocol.encodeBuzzStrength(percent)
        if (reconnectSettings.rememberStrength(bytes) == BlePayloadError.None) {
            write(Protocol.BUZZ_STRENGTH, bytes, BlePayloadKind.VibrationStrength)
        }
    }

    override fun sendTestBuzz(which: Int) =
        write(Protocol.TEST_BUZZ, Protocol.validatedTestBuzz(which), BlePayloadKind.TestBuzz)
}