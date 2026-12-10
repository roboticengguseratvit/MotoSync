package com.example.motosync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    // Turns "01 C8 00" into bytes
    private fun hex(s: String): ByteArray =
        s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    // ----- Phone to cluster -----

    @Test
    fun navigation_left_200m() =
        assertArrayEquals(hex("01 C8 00"), Protocol.encodeNavigation(Protocol.DIR_LEFT, 200))

    @Test
    fun navigation_right_1000m() =
        assertArrayEquals(hex("02 E8 03"), Protocol.encodeNavigation(Protocol.DIR_RIGHT, 1000))

    @Test
    fun navigation_arrived() =
        assertArrayEquals(hex("04 00 00"), Protocol.encodeNavigation(Protocol.DIR_ARRIVED, 0))

    @Test
    fun navigation_off() =
        assertArrayEquals(hex("FF 00 00"), Protocol.encodeNavigation(Protocol.DIR_OFF, 0))

    @Test
    fun navigation_distance_is_capped() =
        assertArrayEquals(hex("01 FF FF"), Protocol.encodeNavigation(Protocol.DIR_LEFT, 999999))

    @Test
    fun street_mg_road() =
        assertArrayEquals(hex("4D 47 20 52 6F 61 64"), Protocol.encodeStreet("MG Road"))

    @Test
    fun street_is_cut_to_20_bytes() =
        assertEquals(20, Protocol.encodeStreet("A very long road name that will not fit").size)

    @Test
    fun buzz_strength_50() =
        assertArrayEquals(hex("32"), Protocol.encodeBuzzStrength(50))

    @Test
    fun buzz_strength_is_capped_at_100() =
        assertArrayEquals(hex("64"), Protocol.encodeBuzzStrength(150))

    @Test
    fun test_buzz_right() =
        assertArrayEquals(hex("02"), Protocol.encodeTestBuzz(Protocol.BUZZ_RIGHT))

    @Test
    fun trip_12_min_5200_m() =
        assertArrayEquals(hex("0C 00 50 14 00 00"), Protocol.encodeTrip(12, 5200))

    // ----- Cluster to phone -----

    @Test
    fun fuel_65_percent_195_km() {
        val f = Protocol.decodeFuel(hex("41 C3 00"))
        assertNotNull(f)
        assertEquals(65, f!!.percent)
        assertEquals(195, f.rangeKm)
    }

    @Test
    fun fuel_sensor_fault() {
        val f = Protocol.decodeFuel(hex("FF 00 00"))
        assertNotNull(f)
        assertTrue(f!!.sensorFault)
    }

    @Test
    fun fuel_too_short_is_rejected() =
        assertNull(Protocol.decodeFuel(hex("41 C3")))

    @Test
    fun battery_12_6_volts() =
        assertEquals(12.6f, Protocol.decodeBattery(hex("7E 00"))!!, 0.001f)

    @Test
    fun battery_too_short_is_rejected() =
        assertNull(Protocol.decodeBattery(hex("7E")))

    @Test
    fun hex_text() =
        assertEquals("01 C8 00", Protocol.toHex(hex("01 C8 00")))
}
