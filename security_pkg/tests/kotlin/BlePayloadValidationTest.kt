package motosync.security

import java.io.File

private fun optionsFor(policy: String) = when (policy) {
    "default" -> BleValidationOptions()
    "exact-telemetry" -> BleValidationOptions(fuelMaxBytes = 3, batteryMaxBytes = 2)
    "bad-caps" -> BleValidationOptions(fuelMaxBytes = 2, batteryMaxBytes = 1)
    "allow-controls" -> BleValidationOptions(rejectAsciiControls = false)
    else -> error("Unknown fixture policy")
}

private fun checkFixtures(fixtures: File, trace: Appendable) {
    var count = 0
    fixtures.forEachLine { line ->
        if (line.isNotEmpty() && !line.startsWith('#')) {
            count++
            val fields = line.split('\t')
            check(fields.size == 4) { "Invalid BLE fixture at case $count" }
            val (kind, hex, policy, expected) = fields
            val bytes = if (hex == "-") byteArrayOf() else hex.hexToByteArray()
            val actual = BlePayloadValidation.validate(BlePayloadKind.valueOf(kind), bytes, optionsFor(policy))
            trace.append("fixture $count ${actual.name}\n")
            check(actual.name == expected) { "BLE fixture failed at case $count" }
        }
    }
    check(count > 0)
    println("BLE shared fixtures: $count")
}

private fun checkGenerated(trace: Appendable) {
    var seed = 0x828845a1u
    fun next(): Int {
        seed = seed * 1664525u + 1013904223u
        return (seed shr 24).toInt()
    }

    var rejected = 0
    repeat(2048) { i ->
        val kind = BlePayloadKind.entries[next() % BlePayloadKind.entries.size]
        val size = next() % 25
        val options = optionsFor(if (next() % 2 == 0) "default" else "exact-telemetry")
        val bytes = ByteArray(size) { next().toByte() }
        val error = BlePayloadValidation.validate(kind, bytes, options)
        trace.append("generated $i ${error.name}\n")
        if (error != BlePayloadError.None) rejected++
    }
    println("BLE generated cases: 2048 ($rejected rejected)")
    check(rejected in 1..2047)
}

private fun checkStateAndCounters() {
    val counters = BleRejectionCounters()
    var dispatches = 0
    var distance = 0
    fun receive(bytes: ByteArray) {
        if (BlePayloadValidation.validate(BlePayloadKind.Navigation, bytes, counters = counters) ==
            BlePayloadError.None
        ) {
            dispatches++
            distance = (bytes[1].toInt() and 255) or ((bytes[2].toInt() and 255) shl 8)
        }
    }
    val accepted = byteArrayOf(1, 200.toByte(), 0)
    val rejected = byteArrayOf(6, -1, -1)
    receive(accepted)
    receive(rejected)
    check(dispatches == 1 && distance == 200)
    check(counters.count(BlePayloadError.InvalidEnum) == 1 && counters.count(BlePayloadError.None) == 0)
    check(BlePayloadValidation.validate(BlePayloadKind.Street, ByteArray(21), counters = counters) ==
        BlePayloadError.InvalidLength)
    check(BlePayloadValidation.validate(BlePayloadKind.Unsupported, byteArrayOf(), counters = counters) ==
        BlePayloadError.UnsupportedKind)
    repeat(BleRejectionCounters.MAXIMUM + 1) { receive(rejected) }
    check(dispatches == 1 && distance == 200)
    check(counters.count(BlePayloadError.InvalidEnum) == BleRejectionCounters.MAXIMUM)
    check(counters.count(BlePayloadError.InvalidLength) == 1 &&
        counters.count(BlePayloadError.UnsupportedKind) == 1)
}

fun main(args: Array<String>) {
    require(args.size == 2)
    File(args[1]).bufferedWriter().use { trace ->
        checkFixtures(File(args[0]), trace)
        checkGenerated(trace)
    }
    checkStateAndCounters()
    val streetCases = listOf(
        "Main Street" to "Main Street",
        "a".repeat(21) to "a".repeat(20),
        ("a".repeat(18) + "\u00e9b") to ("a".repeat(18) + "\u00e9"),
        ("a".repeat(19) + "\u00e9b") to "a".repeat(19),
        ("a".repeat(16) + "\uD83D\uDEA6b") to ("a".repeat(16) + "\uD83D\uDEA6"),
        ("a".repeat(17) + "\uD83D\uDEA6b") to "a".repeat(17),
        ("a".repeat(19) + "\uD83D") to ("a".repeat(19) + "?"),
    )
    for ((input, expected) in streetCases) {
        val encoded = BlePayloadValidation.encodeLegacyStreet(input)
        check(encoded.decodeToString() == expected)
        check(BlePayloadValidation.validate(BlePayloadKind.Street, encoded) == BlePayloadError.None)
    }
    check(BlePayloadValidation.isNavigationDirection(255))
    check(!BlePayloadValidation.isNavigationDirection(-1))
    check(!BlePayloadValidation.isNavigationDirection(256))
    check(BlePayloadValidation.isTestBuzzCode(3))
    check(!BlePayloadValidation.isTestBuzzCode(257))
    println("Android legacy encoder checks: ${streetCases.size + 5}")
}
