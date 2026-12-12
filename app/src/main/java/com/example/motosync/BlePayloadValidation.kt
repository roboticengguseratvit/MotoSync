package motosync.security

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

enum class BlePayloadKind {
    Navigation, Street, VibrationStrength, TestBuzz, Trip, Fuel, Battery, Unsupported
}

enum class BlePayloadError {
    None, InvalidLength, InvalidEnum, OutOfRange, InvalidText, UnsupportedKind, InvalidConfiguration
}

data class BleValidationOptions(
    val fuelMaxBytes: Int = Int.MAX_VALUE,
    val batteryMaxBytes: Int = Int.MAX_VALUE,
    val rejectAsciiControls: Boolean = true,
)

/** One saturating counter per input rejection reason. Stores no payload data. */
class BleRejectionCounters {
    private val counts = IntArray(BlePayloadError.entries.size)

    fun count(reason: BlePayloadError): Int = counts[reason.ordinal]

    internal fun record(reason: BlePayloadError) {
        if (reason != BlePayloadError.None && reason != BlePayloadError.InvalidConfiguration &&
            counts[reason.ordinal] < MAXIMUM
        ) {
            counts[reason.ordinal]++
        }
    }

    companion object {
        const val MAXIMUM = 65535
    }
}

object BlePayloadValidation {
    private const val STREET_MAX_BYTES = 20

    fun isNavigationDirection(direction: Int): Boolean = direction in 0..5 || direction == 255

    fun isTestBuzzCode(code: Int): Boolean = code in 1..3

    /** Encode the existing street field without splitting a UTF-8 code point. */
    fun encodeLegacyStreet(text: String): ByteArray {
        var end = 0
        var size = 0
        while (end < text.length) {
            val point = text.codePointAt(end)
            val width = when (point) {
                in 0..0x7f, in 0xd800..0xdfff -> 1 // UTF-8 encoder replaces an unpaired surrogate.
                in 0x80..0x7ff -> 2
                in 0x800..0xffff -> 3
                else -> 4
            }
            if (size + width > STREET_MAX_BYTES) break
            size += width
            end += Character.charCount(point)
        }
        return text.substring(0, end).toByteArray(Charsets.UTF_8)
    }

    /** Dispatch or update accepted state only on None. Fuel byte 255 means a sensor fault. */
    fun validate(
        kind: BlePayloadKind,
        bytes: ByteArray,
        options: BleValidationOptions = BleValidationOptions(),
        counters: BleRejectionCounters? = null,
    ): BlePayloadError {
        val result = checkPayload(kind, bytes, options)
        counters?.record(result)
        return result
    }

    private fun checkPayload(
        kind: BlePayloadKind,
        bytes: ByteArray,
        options: BleValidationOptions,
    ): BlePayloadError {
        val minSize = when (kind) {
            BlePayloadKind.Navigation, BlePayloadKind.Fuel -> 3
            BlePayloadKind.Street -> 0
            BlePayloadKind.VibrationStrength, BlePayloadKind.TestBuzz -> 1
            BlePayloadKind.Trip -> 6
            BlePayloadKind.Battery -> 2
            BlePayloadKind.Unsupported -> return BlePayloadError.UnsupportedKind
        }
        val maxSize = when (kind) {
            BlePayloadKind.Street -> STREET_MAX_BYTES
            BlePayloadKind.Fuel -> options.fuelMaxBytes
            BlePayloadKind.Battery -> options.batteryMaxBytes
            else -> minSize
        }
        if (maxSize < minSize) return BlePayloadError.InvalidConfiguration
        if (bytes.size < minSize || bytes.size > maxSize) return BlePayloadError.InvalidLength

        return when (kind) {
            BlePayloadKind.Navigation ->
                if (isNavigationDirection(unsigned(bytes[0]))) BlePayloadError.None
                else BlePayloadError.InvalidEnum
            BlePayloadKind.Street ->
                if (validStreet(bytes, options.rejectAsciiControls)) BlePayloadError.None
                else BlePayloadError.InvalidText
            BlePayloadKind.VibrationStrength ->
                if (unsigned(bytes[0]) <= 100) BlePayloadError.None else BlePayloadError.OutOfRange
            BlePayloadKind.TestBuzz ->
                if (isTestBuzzCode(unsigned(bytes[0]))) BlePayloadError.None else BlePayloadError.InvalidEnum
            BlePayloadKind.Trip ->
                if (bytes[5] >= 0) BlePayloadError.None else BlePayloadError.OutOfRange
            BlePayloadKind.Fuel ->
                if (unsigned(bytes[0]) <= 100 || unsigned(bytes[0]) == 255) BlePayloadError.None
                else BlePayloadError.OutOfRange
            BlePayloadKind.Battery -> BlePayloadError.None
            BlePayloadKind.Unsupported -> BlePayloadError.UnsupportedKind
        }
    }

    private fun unsigned(byte: Byte): Int = byte.toInt() and 0xff

    private fun validStreet(bytes: ByteArray, rejectAsciiControls: Boolean): Boolean {
        if (rejectAsciiControls && bytes.any { unsigned(it) < 0x20 || it == 0x7f.toByte() }) return false
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }
}
