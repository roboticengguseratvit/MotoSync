package motosync.security

enum class FreshnessStatus { Unavailable, Valid, Stale, Fault }

data class TimedSignal<T>(
    val value: T? = null,
    val timestampMs: Long = 0,
    val status: FreshnessStatus = FreshnessStatus.Unavailable,
) {
    internal fun expire(nowMs: Long, deadlineMs: Long): TimedSignal<T> =
        if ((status == FreshnessStatus.Valid || status == FreshnessStatus.Fault) &&
            nowMs - timestampMs >= deadlineMs
        ) copy(status = FreshnessStatus.Stale) else this
}

data class NavigationReading(val direction: Int, val distanceM: Int)
data class FuelReading(val percent: Int, val rangeKm: Int)

data class BleFreshnessDeadlines(val navigationMs: Long, val fuelMs: Long, val batteryMs: Long)

enum class FreshnessOutcome {
    Applied, WrongConnection, RejectedPayload, InvalidTime, ClockRegression, InvalidConfiguration
}

data class BleFreshnessResult(
    val outcome: FreshnessOutcome,
    // Deliver to the local haptic layer before dispatching new accepted work.
    val cancelRemoteHaptics: Boolean = false,
    val validationError: BlePayloadError = BlePayloadError.None,
)

/** Own this tracker, its callbacks and poll on a serialized adapter. */
class BleFreshness(
    private val deadlines: BleFreshnessDeadlines,
    private val validation: BleValidationOptions = BleValidationOptions(),
) {
    private val configured = deadlines.navigationMs > 0 && deadlines.fuelMs > 0 &&
        deadlines.batteryMs > 0 && validation.fuelMaxBytes >= 3 && validation.batteryMaxBytes >= 2
    private var lastConnection = 0L
    private var currentConnection: Long? = null
    private var lastMs = 0L
    private var remoteHapticsPending = false

    var navigation = TimedSignal<NavigationReading>()
        private set
    var fuel = TimedSignal<FuelReading>()
        private set
    // The existing battery wire integer represents tenths of a volt.
    var batteryDecivolts = TimedSignal<Int>()
        private set

    /** Capture the returned local ID with this connection's callbacks. */
    fun connect(): Long? {
        if (!configured || currentConnection != null || lastConnection == Long.MAX_VALUE) return null
        lastConnection++
        currentConnection = lastConnection
        return currentConnection
    }

    fun disconnect(connection: Long): BleFreshnessResult {
        if (currentConnection != connection) return BleFreshnessResult(FreshnessOutcome.WrongConnection)
        currentConnection = null
        return BleFreshnessResult(FreshnessOutcome.Applied, invalidateBle())
    }

    fun poll(nowMs: Long): BleFreshnessResult {
        if (!configured) return BleFreshnessResult(FreshnessOutcome.InvalidConfiguration)
        if (nowMs < 0) return BleFreshnessResult(FreshnessOutcome.InvalidTime, invalidateBle())
        if (nowMs < lastMs) return BleFreshnessResult(FreshnessOutcome.ClockRegression, invalidateBle())
        lastMs = nowMs

        fuel = fuel.expire(nowMs, deadlines.fuelMs)
        batteryDecivolts = batteryDecivolts.expire(nowMs, deadlines.batteryMs)
        val navigationWasValid = navigation.status == FreshnessStatus.Valid
        navigation = navigation.expire(nowMs, deadlines.navigationMs)
        val navigationExpired = navigationWasValid && navigation.status == FreshnessStatus.Stale
        return BleFreshnessResult(FreshnessOutcome.Applied, navigationExpired && clearRemoteHaptics())
    }

    fun receive(connection: Long, kind: BlePayloadKind, data: ByteArray, nowMs: Long): BleFreshnessResult {
        if (currentConnection != connection) return BleFreshnessResult(FreshnessOutcome.WrongConnection)
        val error = BlePayloadValidation.validate(kind, data, validation)
        if (error != BlePayloadError.None) {
            return BleFreshnessResult(FreshnessOutcome.RejectedPayload, validationError = error)
        }

        val result = poll(nowMs)
        if (result.outcome != FreshnessOutcome.Applied) return result
        when (kind) {
            BlePayloadKind.Navigation -> {
                val direction = unsigned(data[0])
                if (direction == 255) {
                    navigation = TimedSignal()
                    return if (clearRemoteHaptics()) result.copy(cancelRemoteHaptics = true) else result
                }
                navigation = TimedSignal(NavigationReading(direction, readU16(data, 1)), nowMs, FreshnessStatus.Valid)
                remoteHapticsPending = true
            }
            BlePayloadKind.Fuel -> {
                val percent = unsigned(data[0])
                val status = if (percent == 255) FreshnessStatus.Fault else FreshnessStatus.Valid
                fuel = TimedSignal(FuelReading(percent, readU16(data, 1)), nowMs, status)
            }
            BlePayloadKind.Battery ->
                batteryDecivolts = TimedSignal(readU16(data, 0), nowMs, FreshnessStatus.Valid)
            BlePayloadKind.TestBuzz -> remoteHapticsPending = true
            else -> Unit
        }
        return result
    }

    private fun clearRemoteHaptics(): Boolean {
        val pending = remoteHapticsPending
        remoteHapticsPending = false
        return pending
    }

    private fun invalidateBle(): Boolean {
        navigation = TimedSignal()
        fuel = TimedSignal()
        batteryDecivolts = TimedSignal()
        return clearRemoteHaptics()
    }

    private fun unsigned(byte: Byte): Int = byte.toInt() and 0xff

    private fun readU16(data: ByteArray, offset: Int): Int =
        unsigned(data[offset]) or (unsigned(data[offset + 1]) shl 8)
}
