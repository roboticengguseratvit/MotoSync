package com.example.motosync

import java.util.UUID

// Everything here follows the MotoSync Bluetooth Message List.
object Protocol {
    const val DEVICE_NAME = "MotoSync"

    val SERVICE: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000001")
    val NAVIGATION: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000002")
    val STREET: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000003")
    val BUZZ_STRENGTH: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000004")
    val TEST_BUZZ: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000005")
    val FUEL: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000006")
    val BATTERY: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000007")
    val ALERT: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000008")
    val TRIP: UUID = UUID.fromString("4d6f746f-5379-6e63-0000-000000000009")

    // Direction codes
    const val DIR_STRAIGHT = 0
    const val DIR_LEFT = 1
    const val DIR_RIGHT = 2
    const val DIR_UTURN = 3
    const val DIR_ARRIVED = 4
    const val DIR_WRONG_WAY = 5
    const val DIR_OFF = 255

    // Test buzz codes
    const val BUZZ_LEFT = 1
    const val BUZZ_RIGHT = 2
    const val BUZZ_UTURN = 3

    // ---------- Phone -> Cluster ----------

    // 3 bytes: direction, distance in metres (low byte first, then high byte)
    fun encodeNavigation(direction: Int, distanceM: Int): ByteArray {
        val d = distanceM.coerceIn(0, 65535)
        return byteArrayOf(
            direction.toByte(),
            (d and 0xFF).toByte(),
            ((d shr 8) and 0xFF).toByte()
        )
    }

    // Plain text, cut to 20 bytes
    fun encodeStreet(name: String): ByteArray {
        val bytes = name.toByteArray(Charsets.UTF_8)
        return if (bytes.size > 20) bytes.copyOf(20) else bytes
    }

    // 1 byte: 0 to 100 percent
    fun encodeBuzzStrength(percent: Int): ByteArray =
        byteArrayOf(percent.coerceIn(0, 100).toByte())

    // 1 byte: 1 = left, 2 = right, 3 = U-turn
    fun encodeTestBuzz(which: Int): ByteArray = byteArrayOf(which.toByte())

    // 6 bytes: ETA in minutes (2 bytes), distance left in metres (4 bytes), low byte first
    fun encodeTrip(etaMin: Int, remainingM: Int): ByteArray {
        val eta = etaMin.coerceIn(0, 65535)
        val rem = remainingM.coerceAtLeast(0)
        return byteArrayOf(
            (eta and 0xFF).toByte(),
            ((eta shr 8) and 0xFF).toByte(),
            (rem and 0xFF).toByte(),
            ((rem shr 8) and 0xFF).toByte(),
            ((rem shr 16) and 0xFF).toByte(),
            ((rem shr 24) and 0xFF).toByte()
        )
    }

    // ---------- Cluster -> Phone ----------

    data class FuelReading(val percent: Int, val rangeKm: Int) {
        val sensorFault: Boolean get() = percent == 255
    }

    // 3 bytes: fuel percent (255 = sensor problem), range in km (low byte first)
    fun decodeFuel(bytes: ByteArray): FuelReading? {
        if (bytes.size < 3) return null
        val percent = bytes[0].toInt() and 0xFF
        val range = (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
        return FuelReading(percent, range)
    }

    // 2 bytes: voltage x 10 (low byte first)
    fun decodeBattery(bytes: ByteArray): Float? {
        if (bytes.size < 2) return null
        val raw = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        return raw / 10f
    }

    // Shows bytes like "01 C8 00" (handy for the on-screen log)
    fun toHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }
}