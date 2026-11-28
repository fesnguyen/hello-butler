package com.hellobutler.app.speech

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceActivityTest {
    @Test fun rejectsTapsButAllowsShortUtterances() {
        assertTrue(shouldDiscardVoiceCapture(0))
        assertTrue(shouldDiscardVoiceCapture(299))
        assertFalse(shouldDiscardVoiceCapture(300))
        assertFalse(shouldDiscardVoiceCapture(450))
    }

    @Test fun rejectsSilenceAndTheRecordedListeningCue() {
        assertFalse(detects(8_000) { 0 })
        assertFalse(detects(8_000) { if (it < 640) tone(it, 440.0, 4_000.0) else 0 })
    }

    @Test fun rejectsSteadyHumAndBroadbandNoise() {
        assertFalse(detects(8_000) { tone(it, 180.0, 2_000.0) })
        val random = Random(17)
        assertFalse(detects(8_000) { random.nextInt(-3_000, 3_000) })
    }

    @Test fun acceptsShortVoicedUtteranceWithChangingEnvelope() {
        assertTrue(detects(3_600) { index ->
            if (index < 950 || index >= 3_300) 0
            else {
                val envelope = 300.0 + 2_200.0 * sin(PI * (index - 950) / 2_350)
                tone(index, 155.0, envelope) + tone(index, 310.0, envelope / 3)
            }
        })
    }

    @Test fun acceptsBriefVowelAfterAnUnvoicedConsonant() {
        val random = Random(23)
        assertTrue(detects(3_200) { index ->
            when (index) {
                in 1_120 until 1_920 -> random.nextInt(-1_000, 1_000)
                in 1_920 until 2_560 -> tone(index, 160.0, 500.0 + (index - 1_920) * 3)
                else -> 0
            }
        })
    }

    private fun detects(samples: Int, signal: (Int) -> Int): Boolean {
        val detector = VoiceActivity()
        return (0 until samples).any { detector.accept(signal(it)) }
    }

    private fun tone(index: Int, hz: Double, amplitude: Double): Int =
        (amplitude * sin(2 * PI * hz * index / 8_000)).toInt()
}
