package motosync.security

enum class DiagnosticDirection { Outbound, Inbound }

data class BleDiagnosticEvent(
    val category: BlePayloadKind,
    val direction: DiagnosticDirection,
    val length: Int,
    val rejection: BlePayloadError,
) {
    val accepted: Boolean get() = rejection == BlePayloadError.None

    fun summary(): String {
        val result = if (accepted) "accepted" else "rejected (${rejection.name})"
        return "${category.name} ${direction.name} | $length B | $result"
    }
}

/** Record only on the serialized link owner. The API accepts metadata only. */
class BleDiagnostics {
    private val events = ArrayDeque<BleDiagnosticEvent>(MAX_EVENTS)

    var acceptedCount: Int = 0
        private set
    var rejectedCount: Int = 0
        private set

    fun record(
        category: BlePayloadKind,
        direction: DiagnosticDirection,
        length: Int,
        rejection: BlePayloadError = BlePayloadError.None,
    ) {
        require(length >= 0)
        if (events.size == MAX_EVENTS) events.removeLast()
        events.addFirst(BleDiagnosticEvent(category, direction, length, rejection))
        if (rejection == BlePayloadError.None) {
            if (acceptedCount < MAX_COUNT) acceptedCount++
        } else if (rejectedCount < MAX_COUNT) {
            rejectedCount++
        }
    }

    fun summary(): String = events.joinToString("\n") { it.summary() }

    companion object {
        const val MAX_EVENTS = 8
        const val MAX_COUNT = 65_535
    }
}
