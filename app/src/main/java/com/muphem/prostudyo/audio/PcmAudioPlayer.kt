package com.muphem.prostudyo.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.muphem.prostudyo.model.VocalDspState
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Gerçek zamanlı MediaExtractor -> MediaCodec -> VocalDspChain (PCM16) -> AudioTrack oynatıcı.
 * Tüm Karaoke Faz İptali, Oto-Tune, De-Esser, Kompresör ve Eko işlemleri gerçek PCM örnekleri
 * üzerinde anlık çalışır; donanım EQ ve PlaybackParams (Tempo/Pitch) ile tam uyumludur.
 */
class PcmAudioPlayer(private val context: Context) {

    val dspChain = VocalDspChain()

    @Volatile var vocalCutEnabled: Boolean = false
    @Volatile var dspState: VocalDspState = VocalDspState()
    @Volatile var musicalKey: String = "Cm"
    @Volatile var tempo: Float = 1.0f
        private set
    @Volatile var pitchSemitones: Int = 0
        private set

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val pendingSeekMs = AtomicLong(-1L)
    private val currentPosMs = AtomicLong(0L)
    private val totalDurationMs = AtomicLong(0L)
    private val audioSessionIdRef = AtomicInteger(0)

    private var playbackThread: Thread? = null
    @Volatile private var activeTrack: AudioTrack? = null

    var onPrepared: ((durationMs: Int, audioSessionId: Int) -> Unit)? = null
    var onCompletion: (() -> Unit)? = null

    fun playUri(uri: Uri) {
        stop()
        isRunning.set(true)
        isPaused.set(false)
        pendingSeekMs.set(-1L)
        currentPosMs.set(0L)

        playbackThread = Thread({
            runDecodeLoop(uri)
        }, "ProStudyo-PCM-Thread").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun runDecodeLoop(uri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var audioTrack: AudioTrack? = null

        try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = fmt
                    break
                }
            }
            if (trackIndex < 0 || format == null) return

            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            totalDurationMs.set(durationUs / 1000L)

            dspChain.configureSampleRate(sampleRate)

            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = max(minBuf * 2, 16384)

            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            activeTrack = audioTrack
            audioSessionIdRef.set(audioTrack.audioSessionId)
            applySpeedPitch(audioTrack)
            audioTrack.play()

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            onPrepared?.invoke(totalDurationMs.get().toInt(), audioTrack.audioSessionId)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false
            var stereoShortBuf = ShortArray(8192)

            while (isRunning.get() && !outputEos) {
                if (isPaused.get()) {
                    try { Thread.sleep(25L) } catch (_: InterruptedException) { break }
                    continue
                }

                // İleri/geri sarma isteği
                val seekTarget = pendingSeekMs.getAndSet(-1L)
                if (seekTarget >= 0L) {
                    extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    audioTrack.flush()
                    dspChain.reset()
                    inputEos = false
                    currentPosMs.set(seekTarget)
                }

                // Giriş tamponunu besle
                if (!inputEos) {
                    val inIndex = codec.dequeueInputBuffer(5000L)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                // Çözülmüş PCM çıkışını al, DSP zincirinden geçir ve AudioTrack'e yaz
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 5000L)
                if (outIndex >= 0) {
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputEos = true
                    }
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val rawSamples = shortBuf.remaining()

                        val stereoCount = if (channelCount == 1) rawSamples * 2 else rawSamples
                        if (stereoShortBuf.size < stereoCount) {
                            stereoShortBuf = ShortArray(stereoCount)
                        }

                        if (channelCount == 1) {
                            for (s in 0 until rawSamples) {
                                val v = shortBuf.get()
                                stereoShortBuf[s * 2] = v
                                stereoShortBuf[s * 2 + 1] = v
                            }
                        } else {
                            shortBuf.get(stereoShortBuf, 0, rawSamples)
                        }

                        // GERÇEK ZAMANLI PCM DSP ZİNCİRİ (Karaoke + Oto-Tune + De-Esser + Kompresör + Eko)
                        dspChain.processStereoInPlace(
                            pcm = stereoShortBuf,
                            sampleCount = stereoCount,
                            vocalCutEnabled = vocalCutEnabled,
                            dsp = dspState,
                            musicalKey = musicalKey
                        )

                        audioTrack.write(stereoShortBuf, 0, stereoCount)
                        if (bufferInfo.presentationTimeUs >= 0L) {
                            currentPosMs.set(bufferInfo.presentationTimeUs / 1000L)
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                }
            }

            if (outputEos && isRunning.get()) {
                onCompletion?.invoke()
            }
        } catch (_: Exception) {
            // Güvenli çıkış
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
            activeTrack = null
            isRunning.set(false)
        }
    }

    private fun applySpeedPitch(track: AudioTrack) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = track.playbackParams
                params.speed = tempo
                params.pitch = KaraokeEngine.semitonesToPitchFactor(pitchSemitones)
                track.playbackParams = params
            }
        }
    }

    fun setTempoAndPitch(newTempo: Float, newPitchSemitones: Int) {
        tempo = newTempo
        pitchSemitones = newPitchSemitones
        activeTrack?.let { applySpeedPitch(it) }
    }

    fun togglePlayPause(): Boolean {
        val track = activeTrack ?: return false
        return if (isPaused.get()) {
            isPaused.set(false)
            runCatching { track.play() }
            true
        } else {
            isPaused.set(true)
            runCatching { track.pause() }
            false
        }
    }

    fun isPlaying(): Boolean = isRunning.get() && !isPaused.get()
    fun currentPositionMs(): Int = currentPosMs.get().toInt()
    fun durationMs(): Int = totalDurationMs.get().toInt()
    fun audioSessionId(): Int = audioSessionIdRef.get()
    fun seekTo(ms: Int) { pendingSeekMs.set(ms.coerceAtLeast(0).toLong()) }

    fun stop() {
        isRunning.set(false)
        isPaused.set(false)
        runCatching { activeTrack?.pause() }
        runCatching { activeTrack?.flush() }
        runCatching { playbackThread?.join(350L) }
        playbackThread = null
    }
}
