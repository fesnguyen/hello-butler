// Exercises microphone eligibility without opening Android audio hardware.
package com.hellobutler.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/** Protects the request supersession gate from quick release, cue and silence regressions. */
class TalkRecorderTest {
    @Test
    fun quickReleaseSilenceAndCueDoNotPassEligibility() {
        assertFalse(hasSpeech(ShortArray(1000) { 1000 }))
        assertFalse(hasSpeech(ShortArray(8000)))
        assertFalse(hasSpeech(ShortArray(8000) { if (it < 4000) fixtureTone(it, 800) else 0 }))
        assertFalse(hasSpeech(ShortArray(8000) { fixtureTone(it, 800) }))
    }

    @Test
    fun voicedFramesWithChangingEnergyPassEligibility() {
        assertTrue(hasSpeech(ShortArray(8000) {
            if (it < 4000) 0 else fixtureTone(it, if (it < 4960) 640 else 1500)
        }))
    }

    /** Produce stable periodic samples so the test can isolate energy changes from noise. */
    private fun fixtureTone(index: Int, level: Int): Short = (sin(index * 0.11) * level).toInt().toShort()
}
