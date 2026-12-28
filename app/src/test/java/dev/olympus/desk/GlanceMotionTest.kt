package dev.olympus.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceMotionTest {
    @Test fun theClockFadesSlowlyAndATouchDoesNot() {
        assertEquals(NIGHT_FADE_MS, nightFadeMs(dark = true, byClock = true, urgent = false))
        assertEquals(NIGHT_FADE_MS, nightFadeMs(dark = false, byClock = true, urgent = false))
        assertEquals(NIGHT_RETURN_MS, nightFadeMs(dark = true, byClock = false, urgent = false))
        assertTrue(nightFadeMs(dark = false, byClock = false, urgent = false) < 1_000)
        assertTrue(nightFadeMs(dark = false, byClock = true, urgent = true) < 1_000)
    }

    @Test fun onlyARealFixIsCelebrated() {
        assertTrue(wasFixed(Verdict.Attention, Verdict.Calm, snoozed = false))
        assertTrue(wasFixed(Verdict.Critical, Verdict.Calm, snoozed = false))
        assertFalse(wasFixed(Verdict.Attention, Verdict.Calm, snoozed = true))
        assertFalse(wasFixed(Verdict.Unknown, Verdict.Calm, snoozed = false))
        assertFalse(wasFixed(null, Verdict.Calm, snoozed = false))
        assertFalse(wasFixed(Verdict.Critical, Verdict.Attention, snoozed = false))
    }

    @Test fun brightnessFadesInStepsThatLookEqual() {
        assertEquals(.5f, fadedBrightness(.5f, .01f, 0f), .0001f)
        assertEquals(.01f, fadedBrightness(.5f, .01f, 1f), .0001f)
        assertEquals(.1f, fadedBrightness(1f, .01f, .5f), .0001f)
    }
}
