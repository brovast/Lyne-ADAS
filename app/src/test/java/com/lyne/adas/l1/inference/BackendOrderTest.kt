package com.lyne.adas.l1.inference

import com.lyne.adas.l1.config.BackendPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendOrderTest {
    private val all = listOf(Backend.NNAPI, Backend.GPU, Backend.XNNPACK_CPU)

    @Test
    fun aForcedBackendIsTriedFirst() {
        assertEquals(Backend.GPU, LiteRtEngine.orderBackends(all, known = null, forced = Backend.GPU).first())
    }

    @Test
    fun aForcedBackendBeatsTheRememberedWinner() {
        val order = LiteRtEngine.orderBackends(all, known = Backend.XNNPACK_CPU, forced = Backend.NNAPI)
        assertEquals(Backend.NNAPI, order.first())
        assertTrue("the remembered winner stays as a fallback", order.contains(Backend.XNNPACK_CPU))
        assertEquals(all.toSet(), order.toSet())
    }

    @Test
    fun withoutAnOverrideTheRememberedWinnerLeads() {
        assertEquals(
            listOf(Backend.XNNPACK_CPU, Backend.NNAPI, Backend.GPU),
            LiteRtEngine.orderBackends(all, known = Backend.XNNPACK_CPU, forced = null),
        )
    }

    @Test
    fun theEntryTierNeverListsAGpuCandidate() {
        val backends = LiteRtEngine.candidates(BackendPreference.XNNPACK_ONLY, threads = 2).map { it.backend }
        assertTrue(backends.isNotEmpty())
        assertTrue(backends.all { it == Backend.XNNPACK_CPU })
    }

    @Test
    fun theFlagshipTierOffersAllThree() {
        val backends = LiteRtEngine.candidates(BackendPreference.NNAPI_THEN_GPU, threads = 4).map { it.backend }.toSet()
        assertTrue(backends.containsAll(listOf(Backend.NNAPI, Backend.GPU, Backend.XNNPACK_CPU)))
    }
}