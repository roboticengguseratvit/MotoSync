package motosync.security

import com.example.motosync.Protocol

// Compile this harness with Protocol.kt from the applied Android patch.
fun main() {
    check(Protocol.validatedNavigation(1, 200)?.contentEquals(byteArrayOf(1, 200.toByte(), 0)) == true)
    check(Protocol.validatedNavigation(255, 0)?.contentEquals(byteArrayOf(-1, 0, 0)) == true)
    check(Protocol.validatedNavigation(-1, 0) == null)
    check(Protocol.validatedNavigation(256, 0) == null)
    check(Protocol.validatedTestBuzz(3)?.contentEquals(byteArrayOf(3)) == true)
    check(Protocol.validatedTestBuzz(257) == null)
    check(Protocol.encodeStreet("a".repeat(19) + "\u00e9").decodeToString() == "a".repeat(19))
    check(Protocol.encodeTrip(1, 256).contentEquals(byteArrayOf(1, 0, 0, 1, 0, 0)))
    val cache = ReconnectSettings()
    val street = Protocol.encodeStreet("Main, West")
    check(cache.streetForReconnect() == null && cache.strengthForReconnect() == null)
    check(cache.rememberStreet(street) == BlePayloadError.None)
    street[0] = 0
    check(cache.rememberStreet(street) == BlePayloadError.InvalidText)
    check(cache.streetForReconnect()?.decodeToString() == "Main, West")
    cache.streetForReconnect()!![0] = 0
    check(cache.streetForReconnect()?.decodeToString() == "Main, West")
    check(cache.rememberStreet(byteArrayOf()) == BlePayloadError.None && cache.streetForReconnect()?.isEmpty() == true)
    cache.clearStreet()
    check(cache.streetForReconnect() == null)
    check(cache.rememberStrength(byteArrayOf(75)) == BlePayloadError.None)
    check(cache.rememberStrength(byteArrayOf(101)) == BlePayloadError.OutOfRange)
    check(cache.strengthForReconnect()?.single() == 75.toByte())
    println("Applied Android protocol and reconnect-cache JVM checks: 18")
}
