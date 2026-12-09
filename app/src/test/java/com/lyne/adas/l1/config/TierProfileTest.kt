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
    fun beastModeRemovesPacingAndDeepensTheQueue() {
        val s = TierProfile.forTier(DeviceTier.S)
        assertEquals("no pacing at all", 0, s.targetFps)
        assertTrue("three frames in flight", s.inferenceQueueDepth >= 3)
        assertTrue("every other tier still paces itself", DeviceTier.entries.filter { it != DeviceTier.S }.all { TierProfile.forTier(it).targetFps > 0 })
        assertEquals("the beast mode also relaxes the thermal guard", ThermalGuard.LENIENT, s.thermalGuard)
        assertEquals("and asks the camera for 60 fps", 60, s.cameraTargetFps)
        assertTrue(
            "no other tier overrides the camera rate",
            DeviceTier.entries.filter { it != DeviceTier.S }.all { TierProfile.forTier(it).cameraTargetFps == 0 },
        )
        assertTrue(
            "normal tiers keep the standard guard",
            DeviceTier.entries.filter { it != DeviceTier.S }.all { TierProfile.forTier(it).thermalGuard == ThermalGuard.STANDARD },
        )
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