package com.hellobutler.app.speech

/** Detects short voiced phrases in decoded PCM while rejecting clicks and steady noise. */
internal class VoiceActivity {
    private val frame = IntArray(160) // 20 ms at 8 kHz.
    private var offset = 0
    private var samples = 0
    private var voicedFrames = 0
    private var gap = 0
    private var quietest = Double.MAX_VALUE
    private var loudest = 0.0

    /** Collects evidence across adjacent frames and ignores the recorded listening cue. */
    fun accept(sample: Int): Boolean {
        if (samples++ < 800) return false
        frame[offset++] = sample
        if (offset < frame.size) return false
        offset = 0
        val mean = frame.average()
        var energy = 0.0
        var crossings = 0
        for (index in frame.indices) {
            val centered = frame[index] - mean
            energy += centered * centered
            if (index > 0 && (centered < 0) != (frame[index - 1] < mean)) crossings++
        }
        val power = energy / frame.size
        if (power < 65.0 * 65.0 || crossings !in 2..55 || !hasVoicePeriod(mean)) {
            if (++gap > 5) {
                voicedFrames = 0
                quietest = Double.MAX_VALUE
                loudest = 0.0
            }
            return false
        }

        gap = 0
        voicedFrames++
        quietest = minOf(quietest, power)
        loudest = maxOf(loudest, power)
        // Voiced frames need both pitch structure and a changing speech envelope.
        return voicedFrames >= 4 && loudest >= quietest * 2.0
    }

    /** Checks for pitch-period repetition across the normal human voice range. */
    private fun hasVoicePeriod(mean: Double): Boolean {
        for (lag in 16..100) {
            var shared = 0.0
            var total = 0.0
            for (index in lag until frame.size) {
                val current = frame[index] - mean
                val earlier = frame[index - lag] - mean
                shared += current * earlier
                total += current * current + earlier * earlier
            }
            if (total > 0 && 2 * shared >= total * 0.72) return true
        }
        return false
    }
}

internal const val MINIMUM_VOICE_CAPTURE_MILLIS = 300L

/** Rejects taps before opening an audio decoder. */
internal fun shouldDiscardVoiceCapture(elapsedMillis: Long): Boolean =
    elapsedMillis < MINIMUM_VOICE_CAPTURE_MILLIS
