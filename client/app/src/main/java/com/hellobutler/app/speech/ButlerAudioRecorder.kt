package com.hellobutler.app.speech

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Captures Ogg/Opus and checks released recordings for speech without sending audio off-device. */
class ButlerAudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var output: File? = null

    fun start(): File {
        check(recorder == null) { "Recording is already active" }
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Ogg/Opus recording requires Android 10 or newer"
        }
        val file = File(context.cacheDir, "butler-input-${UUID.randomUUID()}.ogg")
        val active = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            active.setAudioSource(MediaRecorder.AudioSource.MIC)
            active.setOutputFormat(MediaRecorder.OutputFormat.OGG)
            active.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            active.setAudioEncodingBitRate(32_000)
            active.setAudioSamplingRate(16_000)
            active.setOutputFile(file.absolutePath)
            active.prepare()
            active.start()
        } catch (error: Exception) {
            active.release()
            file.delete()
            throw error
        }
        recorder = active
        output = file
        return file
    }

    fun stop(): File? {
        val active = recorder ?: return null
        val file = output
        recorder = null
        output = null
        return try {
            active.stop()
            file?.takeIf { it.length() > 0L } ?: run { file?.delete(); null }
        } catch (_: RuntimeException) {
            file?.delete()
            null
        } finally {
            active.release()
        }
    }

    /** Decodes the existing recording to PCM and stops analysis as soon as speech is detected. */
    internal suspend fun containsSpeech(file: File): Boolean = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val format = extractor.getTrackFormat(0)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime != "audio/opus") return@withContext false
            extractor.selectTrack(0)
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            val activity = VoiceActivity()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var phase = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = checkNotNull(codec.getInputBuffer(index))
                        val bytes = extractor.readSampleData(input, 0)
                        inputEnded = bytes < 0
                        codec.queueInputBuffer(
                            index, 0, bytes.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                            if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                        )
                        if (!inputEnded) extractor.advance()
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val pcm = codec.outputFormat
                        if (pcm.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            pcm.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                        ) return@withContext false
                        sampleRate = pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (index >= 0) {
                        val pcm = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.nativeOrder())
                        pcm.position(info.offset)
                        pcm.limit(info.offset + info.size)
                        while (pcm.remaining() >= channels * 2) {
                            var mono = 0
                            repeat(channels) { mono += pcm.short.toInt() }
                            phase += 8_000
                            if (phase >= sampleRate) {
                                phase -= sampleRate
                                if (activity.accept(mono / channels)) return@withContext true
                            }
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return@withContext false
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } finally {
            try {
                decoder?.release()
            } finally {
                extractor.release()
            }
        }
    }

    /** Releases the current microphone and removes its temporary file without uploading. */
    fun cancel() {
        val active = recorder
        recorder = null
        runCatching { active?.stop() }
        active?.release()
        output?.delete()
        output = null
    }
}
