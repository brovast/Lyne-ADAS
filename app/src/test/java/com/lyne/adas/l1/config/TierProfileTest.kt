package com.lyne.adas.l1.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TierProfileTest {
    @Test
    fun beastProfileIsNeverBelowTheFlagshipProfile() {
        val s = TierProfile.forTier(DeviceTier.S)
        val a = TierProfile.forTier(DeviceTier.A)
        assertTrue("larger analysis frame", s.inputResolution >= a.inputResolution)
        assertTrue("at least as many threads", s.inferenceThreads >= a.inferenceThreads)
        assertTrue("deeper queue", s.inferenceQueueDepth >= a.inferenceQueueDepth)
        assertTrue("no nano models", !s.useNanoModels)
        assertTrue("seg model on", s.useSegModel)
        assertTrue("dashcam allowed", s.allowDashcam)
        assertTrue("every detector on every frame", s.objectCadence == 1 && s.laneCadence == 1 && s.signCadence == 1)
        assertEquals(FeatureFlags.ALL, s.features)
        assertEquals(DeviceTier.S, s.tier)
    }

    @Test
    fun everyTierResolvesToItsOwnProfile() {
        DeviceTier.entries.forEach { t -> assertEquals(t, TierProfile.forTier(t).tier) }
    }

    @Test
    fun tierParsingAndLabels() {
        assertEquals(DeviceTier.S, DeviceTier.fromName("S"))
        assertEquals("S 狂暴", DeviceTier.S.label)
        assertFalse(DeviceTier.S.label.isBlank())
        DeviceTier.entries.forEach { assertTrue(it.label.isNotBlank()) }
    }
}