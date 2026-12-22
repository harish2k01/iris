package dev.olympus.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenBrightnessTest {
    private fun level(lux: Float? = 0f, verdict: Verdict = Verdict.Calm, night: Boolean = false, glance: Boolean = true, preference: Int = 0) =
        brightnessFor(BrightnessInput(lux, verdict, night, glance, preference))

    @Test fun brighterRoomsAlwaysMeanABrighterScreen() {
        val levels = listOf(0f, 3f, 10f, 40f, 50f, 200f, 300f, 900f, 2_000f, 3_000f, 50_000f).map(::roomBrightness)
        assertEquals(levels.sorted(), levels)
        assertEquals(.1f, levels.first(), .001f)
        assertEquals(.35f, roomBrightness(50f), .001f)
        assertEquals(1f, levels.last(), .001f)
    }

    @Test fun onlyTheGlanceGoesDarkAtNight() {
        assertEquals(NIGHT_BRIGHTNESS, level(night = true))
        assertEquals(NIGHT_BRIGHTNESS, level(night = true, verdict = Verdict.Attention))
        assertEquals(.3f, level(night = true, glance = false), .001f)
    }

    @Test fun whatNeedsYouStandsOut() {
        assertEquals(.1f, level(), .001f)
        assertEquals(.2f, level(verdict = Verdict.Attention), .001f)
        assertEquals(.6f, level(verdict = Verdict.Critical), .001f)
        assertEquals(1f, level(50_000f, Verdict.Critical), .001f)
    }

    @Test fun preferenceShiftsTheRoomButNotTheFloors() {
        assertTrue(level(50f, preference = -1) < level(50f) && level(50f) < level(50f, preference = 1))
        assertEquals(.6f, level(verdict = Verdict.Critical, preference = -1), .001f)
    }

    @Test fun withoutASensorThePhoneDecidesUnlessItIsCritical() {
        assertEquals(PHONE_BRIGHTNESS, level(null))
        assertEquals(.6f, level(null, Verdict.Critical), .001f)
        assertEquals(NIGHT_BRIGHTNESS, level(null, night = true))
    }

    @Test fun smallDriftsAreIgnored() {
        assertEquals(.35f, settledBrightness(.35f, .37f))
        assertEquals(.45f, settledBrightness(.35f, .45f))
        assertEquals(NIGHT_BRIGHTNESS, settledBrightness(.03f, NIGHT_BRIGHTNESS))
        assertEquals(.03f, settledBrightness(NIGHT_BRIGHTNESS, .03f))
    }
}
