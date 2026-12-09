package com.lyne.adas.l1.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPrefsTest {
    @Test
    fun allCountsEveryConstellation() {
        for (type in 0..7) assertTrue(ConstellationFilter.allows(ConstellationPref.ALL, type))
    }

    @Test
    fun gpsAndBeidouKeepsGpsBdsAndSbas() {
        assertTrue(ConstellationFilter.allows(ConstellationPref.GPS_BDS, ConstellationFilter.GPS))
        assertTrue(ConstellationFilter.allows(ConstellationPref.GPS_BDS, ConstellationFilter.BDS))
        assertTrue(ConstellationFilter.allows(ConstellationPref.GPS_BDS, ConstellationFilter.SBAS))
        assertFalse(ConstellationFilter.allows(ConstellationPref.GPS_BDS, ConstellationFilter.GLONASS))
        assertFalse(ConstellationFilter.allows(ConstellationPref.GPS_BDS, ConstellationFilter.GALILEO))
    }

    @Test
    fun beidouOnlyKeepsBeidouAlone() {
        assertTrue(ConstellationFilter.allows(ConstellationPref.BDS_ONLY, ConstellationFilter.BDS))
        assertFalse(ConstellationFilter.allows(ConstellationPref.BDS_ONLY, ConstellationFilter.GPS))
        assertFalse(ConstellationFilter.allows(ConstellationPref.BDS_ONLY, ConstellationFilter.GLONASS))
    }

    @Test
    fun gpsOnlyKeepsGpsAndSbas() {
        assertTrue(ConstellationFilter.allows(ConstellationPref.GPS_ONLY, ConstellationFilter.GPS))
        assertTrue(ConstellationFilter.allows(ConstellationPref.GPS_ONLY, ConstellationFilter.SBAS))
        assertFalse(ConstellationFilter.allows(ConstellationPref.GPS_ONLY, ConstellationFilter.BDS))
    }

    @Test
    fun everyOptionCarriesUserFacingText() {
        LocationSource.entries.forEach { assertTrue(it.label.isNotBlank()); assertTrue(it.blurb.isNotBlank()) }
        ConstellationPref.entries.forEach { assertTrue(it.label.isNotBlank()); assertTrue(it.blurb.isNotBlank()) }
        assertEquals("自动", LocationSource.AUTO.label)
        assertEquals("仅北斗", ConstellationPref.BDS_ONLY.label)
    }
}