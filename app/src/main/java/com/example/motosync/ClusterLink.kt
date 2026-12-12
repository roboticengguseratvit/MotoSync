package com.example.motosync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import motosync.security.BleDiagnostics
import motosync.security.BlePayloadKind
import motosync.security.BlePayloadError
import motosync.security.BlePayloadValidation
import motosync.security.DiagnosticDirection

// The app talks to the cluster ONLY through this.
interface ClusterLink {
    val connected: Boolean
    val active: Boolean          // true while connected or trying to connect
    val statusText: String
    val fuelKnown: Boolean       // false until the cluster has sent a fuel value
    val batteryKnown: Boolean
    val fuelPercent: Int         // 255 = sensor problem
    val rangeKm: Int
    val batteryVolts: Float
    val log: String

    fun connect()
    fun disconnect()
    fun sendNavigation(direction: Int, distanceM: Int)
    fun sendStreet(name: String)
    fun sendTrip(etaMin: Int, remainingM: Int)
    fun sendBuzzStrength(percent: Int)
    fun sendTestBuzz(which: Int)
}

class FakeClusterLink : ClusterLink {
    override var connected by mutableStateOf(false)
    override val active: Boolean get() = connected
    override val statusText: String get() = if (connected) "Connected (demo)" else "Not connected"
    override val fuelKnown = true
    override val batteryKnown = true
    override var fuelPercent by mutableStateOf(65)
    override var rangeKm by mutableStateOf(195)
    override var batteryVolts by mutableStateOf(12.6f)
    override var log by mutableStateOf("Nothing sent yet")

    private val diagnostics = BleDiagnostics()

    private fun record(kind: BlePayloadKind, payload: ByteArray?) {
        val reason = if (payload == null) BlePayloadError.InvalidEnum else BlePayloadValidation.validate(kind, payload)
        diagnostics.record(kind, DiagnosticDirection.Outbound, payload?.size ?: 0, reason)
        log = diagnostics.summary()
    }

    override fun connect() { connected = true }
    override fun disconnect() { connected = false }

    override fun sendNavigation(direction: Int, distanceM: Int) =
        record(BlePayloadKind.Navigation, Protocol.validatedNavigation(direction, distanceM))

    override fun sendStreet(name: String) =
        record(BlePayloadKind.Street, Protocol.encodeStreet(name))

    override fun sendTrip(etaMin: Int, remainingM: Int) =
        record(BlePayloadKind.Trip, Protocol.encodeTrip(etaMin, remainingM))

    override fun sendBuzzStrength(percent: Int) =
        record(BlePayloadKind.VibrationStrength, Protocol.encodeBuzzStrength(percent))

    override fun sendTestBuzz(which: Int) =
        record(BlePayloadKind.TestBuzz, Protocol.validatedTestBuzz(which))

    // Pretend the cluster sent these (builds real bytes, then decodes them)
    fun simulateFuel(percent: Int, rangeKm: Int) {
        val bytes = byteArrayOf(
            percent.toByte(),
            (rangeKm and 0xFF).toByte(),
            ((rangeKm shr 8) and 0xFF).toByte()
        )
        Protocol.decodeFuel(bytes)?.let {
            fuelPercent = it.percent
            this.rangeKm = it.rangeKm
        }
    }

    fun simulateBattery(volts: Float) {
        val raw = (volts * 10).roundToInt()
        val bytes = byteArrayOf((raw and 0xFF).toByte(), ((raw shr 8) and 0xFF).toByte())
        Protocol.decodeBattery(bytes)?.let { batteryVolts = it }
    }
}