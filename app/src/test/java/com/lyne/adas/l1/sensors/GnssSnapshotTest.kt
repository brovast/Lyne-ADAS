package com.lyne.adas.l1.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssSnapshotTest {
    @Test
    fun healthDistinguishesNoSourceSearchingAndFix() {
        assertEquals(GnssHealth.NO_SOURCE, GnssQuality.health(hasSource = false, satsUsed = 0, fixAgeMs = Long.MAX_VALUE))
        assertEquals(GnssHealth.SEARCHING, GnssQuality.health(hasSource = true, satsUsed = 0, fixAgeMs = Long.MAX_VALUE))
        assertEquals(GnssHealth.SEARCHING, GnssQuality.health(hasSource = true, satsUsed = 4, fixAgeMs = 9_000L))
        assertEquals(GnssHealth.FIX, GnssQuality.health(hasSource = true, satsUsed = 4, fixAgeMs = 500L))
    }

    @Test
    fun labelSeparatesSearchingFromTracking() {
        assertEquals("GNSS 无源", GnssSnapshot().label)
        assertEquals("GNSS 搜星中", GnssSnapshot(source = "系统 GNSS").label)
        assertEquals("GNSS 3/12", GnssSnapshot(source = "系统 GNSS", satsInView = 12, satsUsed = 3).label)
    }

    @Test
    fun healthLabelIsPlainLanguage() {
        assertEquals("无定位来源", GnssSnapshot().healthLabel)
        assertEquals("搜星中", GnssSnapshot(source = "系统 GNSS").healthLabel)
        assertEquals(
            "有星未定位",
            GnssSnapshot(source = "系统 GNSS", satsInView = 5, health = GnssHealth.SEARCHING).healthLabel,
        )
        assertEquals("已定位", GnssSnapshot(source = "系统 GNSS", health = GnssHealth.FIX).healthLabel)
    }

    @Test
    fun constellationNamesCoverTheReceiverConstants() {
        assertEquals("GPS", GnssQuality.constellationName(1))
        assertEquals("GLONASS", GnssQuality.constellationName(3))
        assertEquals("北斗", GnssQuality.constellationName(5))
        assertEquals("伽利略", GnssQuality.constellationName(6))
        assertEquals("其他", GnssQuality.constellationName(0))
    }

    @Test
    fun formattingStaysHonestWhenUnknown() {
        assertEquals("--", GnssQuality.cn0(Float.NaN))
        assertEquals("42", GnssQuality.cn0(41.6f))
        assertEquals("无", GnssQuality.fixAge(Long.MAX_VALUE))
        assertEquals("0.5s", GnssQuality.fixAge(500L))
        assertEquals("7s", GnssQuality.fixAge(7_400L))
    }

    @Test
    fun hasSourceFollowsTheSourceLabel() {
        assertFalse(GnssSnapshot().hasSource)
        assertTrue(GnssSnapshot(source = "Play 融合").hasSource)
    }
}