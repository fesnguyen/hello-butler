// Captures private foreground microphone audio and rejects quick or silent recordings.
package com.hellobutler.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

private const val sampleRate = 16000
private const val maxSamples = sampleRate * 120

/** Owns one microphone capture for both Talk gestures. */
internal class TalkRecorder(private val scope: CoroutineScope) {
    private var capture: Capture? = null

    private class Capture(
        val recorder: AudioRecord,
        val samples: kotlinx.coroutines.Deferred<ShortArray?>,
    )

    /** Start listening only after Android confirms recording has actually begun. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (capture != null) return false
        val buffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (buffer <= 0) return false
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer * 2,
            )
        }.getOrNull() ?: return false
        val started = runCatching {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)
        if (!started) {
            recorder.release()
            return false
        }
        val result = scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) {
                    val samples = ShortArray(maxSamples)
                    var size = 0
                    while (size < samples.size &&
                        recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        val read = recorder.read(samples, size, minOf(1024, samples.size - size))
                        if (read <= 0) break
                        size += read
                    }
                    samples.copyOf(size).takeIf(::hasSpeech)
                }
            } finally {
                recorder.release()
            }
        }
        capture = Capture(recorder, result)
        return true
    }

    /** Stop capture and encode eligible speech for the account request to persist. */
    suspend fun finish(): ByteArray? {
        val recording = stop() ?: return null
        val samples = recording.samples.await() ?: return null
        return withContext(Dispatchers.Default) {
            val pcmLength = samples.size * 2
            val wav = ByteBuffer.allocate(44 + pcmLength).order(ByteOrder.LITTLE_ENDIAN)
            wav.put("RIFF".toByteArray()).putInt(36 + pcmLength).put("WAVEfmt ".toByteArray())
            wav.putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
            wav.putShort(2).putShort(16).put("data".toByteArray()).putInt(pcmLength)
            samples.forEach { wav.putShort(it) }
            wav.array()
        }
    }

    /** Discard this capture when the gesture, permission or screen lifetime ends. */
    fun cancel() {
        stop()?.samples?.cancel()
    }

    /** Detach capture before stopping so all release and cancel paths are idempotent. */
    private fun stop(): Capture? {
        val current = capture ?: return null
        capture = null
        runCatching { current.recorder.stop() }
        return current
    }
}

/** Ignore the listening cue and require variable, voiced energy in consecutive frames. */
internal fun hasSpeech(samples: ShortArray): Boolean {
    if (samples.size < 4800) return false
    var loud = 0
    var consecutiveFrames = 0
    var lowestEnergy = Long.MAX_VALUE
    var highestEnergy = 0L
    for (start in 4000..samples.size - 320 step 320) {
        var energy = 0L
        var crossings = 0
        for (index in start until start + 320) {
            val sample = samples[index].toInt()
            energy += sample.toLong() * sample
            if (abs(sample) >= 300) loud++
            if (index > start && (samples[index - 1] < 0) != (sample < 0)) crossings++
        }
        if (energy / 320 >= 90_000 && crossings in 2..110) {
            consecutiveFrames++
            lowestEnergy = minOf(lowestEnergy, energy)
            highestEnergy = maxOf(highestEnergy, energy)
            if (consecutiveFrames >= 5 && loud >= 800 && highestEnergy >= lowestEnergy * 2) {
                return true
            }
        } else {
            consecutiveFrames = 0
            lowestEnergy = Long.MAX_VALUE
            highestEnergy = 0
        }
    }
    return false
}
