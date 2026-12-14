package motosync.security

import java.io.File

// Synthetic deadlines used only for boundary tests.
private val hostDeadlines = BleFreshnessDeadlines(5, 6, 7)

private class FakeClock(var nowMs: Long = 0)

private class FakeHapticSink {
    var queued = false
    var cancellations = 0

    fun apply(result: BleFreshnessResult) {
        if (result.cancelRemoteHaptics) {
            queued = false
            cancellations++
        }
    }
}

private fun <T> TimedSignal<T>.snapshot(render: (T) -> String): String =
    if (status == FreshnessStatus.Unavailable && timestampMs == 0L) "-"
    else "${status.name}:$timestampMs:${render(checkNotNull(value))}"

private class BleScenario {
    private val tracker = BleFreshness(hostDeadlines)
    private val haptics = FakeHapticSink()
    private val clock = FakeClock()
    private val connections = LongArray(3)

    fun run(line: String): List<String> {
        val fields = line.split('\t')
        check(fields.size == 13)
        val (operation, id, time, kindName, hex) = fields
        val slot = if (id == "-") -1 else id.single() - 'A'
        if (time != "-") clock.nowMs = time.toLong()
        var connectionOutcome: String? = null
        var queueWork = false
        val result = when (operation) {
            "connect" -> {
                val connection = tracker.connect()
                if (connection == null) connectionOutcome = "ConnectRejected"
                else connections[slot] = connection
                BleFreshnessResult(FreshnessOutcome.Applied)
            }
            "disconnect" -> tracker.disconnect(connections[slot])
            "poll" -> tracker.poll(clock.nowMs)
            "rx" -> {
                val kind = BlePayloadKind.valueOf(kindName)
                val bytes = if (hex == "-") byteArrayOf() else hex.hexToByteArray()
                val received = tracker.receive(connections[slot], kind, bytes, clock.nowMs)
                queueWork = received.outcome == FreshnessOutcome.Applied &&
                    ((kind == BlePayloadKind.Navigation && bytes[0] != 255.toByte()) ||
                        kind == BlePayloadKind.TestBuzz)
                received
            }
            else -> error("Unknown operation")
        }
        haptics.apply(result)
        if (queueWork) haptics.queued = true
        return listOf(
            connectionOutcome ?: result.outcome.name,
            result.validationError.name,
            if (result.cancelRemoteHaptics) "1" else "0",
            tracker.navigation.snapshot { "${it.direction},${it.distanceM}" },
            tracker.fuel.snapshot { "${it.percent},${it.rangeKm}" },
            tracker.batteryDecivolts.snapshot { it.toString() },
            if (haptics.queued) "1" else "0",
            haptics.cancellations.toString(),
        ).also { check(it == fields.drop(5)) }
    }
}

private fun checkConfiguration() {
    val noNavigation = BleFreshness(BleFreshnessDeadlines(0, 6, 7))
    check(noNavigation.connect() == null && noNavigation.poll(0).outcome == FreshnessOutcome.InvalidConfiguration)
    check(BleFreshness(BleFreshnessDeadlines(5, 6, -1)).connect() == null)
    check(BleFreshness(hostDeadlines, BleValidationOptions(fuelMaxBytes = 2)).connect() == null)
    val fullDeadlines = BleFreshness(BleFreshnessDeadlines(Long.MAX_VALUE, 6, 7))
    val connection = checkNotNull(fullDeadlines.connect())
    check(fullDeadlines.receive(connection, BlePayloadKind.Navigation, byteArrayOf(1, 0, 0), 0).outcome ==
        FreshnessOutcome.Applied)
    check(fullDeadlines.poll(Long.MAX_VALUE).cancelRemoteHaptics &&
        fullDeadlines.navigation.status == FreshnessStatus.Stale)
}

fun main(args: Array<String>) {
    require(args.size == 2)
    val scenario = BleScenario()
    var cases = 0
    File(args[1]).bufferedWriter().use { trace ->
        File(args[0]).forEachLine { line ->
            if (line.isNotEmpty() && !line.startsWith('#')) {
                cases++
                val actual = try {
                    scenario.run(line)
                } catch (e: IllegalStateException) {
                    throw IllegalStateException("BLE freshness fixture failed at event $cases", e)
                }
                trace.append(actual.joinToString("\t")).append('\n')
            }
        }
    }
    check(cases > 0)
    checkConfiguration()
    println("BLE freshness shared events: $cases")
}
