package com.muphem.prostudyo.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import com.muphem.prostudyo.model.Track
import com.muphem.prostudyo.model.VocalDspState
import com.muphem.prostudyo.model.VoiceNoteItem
import java.io.File
import kotlin.math.abs

/**
 * Pro Stüdyo v2.5 Ses Motoru:
 * Gerçek zamanlı PcmAudioPlayer (MediaCodec -> VocalDspChain -> AudioTrack) + 5-Bant Donanım EQ +
 * A-B Loop + Sesli Not Kayıt/Oynatma.
 */
class AudioEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pcmPlayer = PcmAudioPlayer(context)
    private var notePlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var recorder: MediaRecorder? = null

    var isRecordingNote: Boolean = false
        private set
    var playingNotePath: String? = null
        private set

    var loopA: Int? = null
    var loopB: Int? = null
    var vocalSuppressEnabled: Boolean = false
        private set
    var activeEqPreset: String = "Rap"
        private set
    var currentTempo: Float = 1.0f
        private set
    var currentPitchSemitones: Int = 0
        private set

    var onCompletion: (() -> Unit)? = null

    fun playTrack(track: Track, musicalKey: String = "Cm", onPrepared: (durationMs: Int) -> Unit) {
        stopVoiceNotePlayback()
        releaseHardwareFx()

        pcmPlayer.musicalKey = musicalKey
        pcmPlayer.vocalCutEnabled = vocalSuppressEnabled
        pcmPlayer.setTempoAndPitch(currentTempo, currentPitchSemitones)
        pcmPlayer.onPrepared = { durMs, sessionId ->
            mainHandler.post {
                attachAudioEffects(sessionId)
                onPrepared(durMs)
            }
        }
        pcmPlayer.onCompletion = {
            mainHandler.post { onCompletion?.invoke() }
        }
        loopA = null
        loopB = null
        pcmPlayer.playUri(track.uri)
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (sessionId <= 0) return
        runCatching {
            equalizer?.release()
            equalizer = Equalizer(0, sessionId).apply { enabled = true }
            bassBoost?.release()
            bassBoost = BassBoost(0, sessionId).apply { enabled = true }
            applyEqPreset(activeEqPreset)
        }
    }

    fun setMusicalKey(key: String) {
        pcmPlayer.musicalKey = key
    }

    fun getLiveVuLevels(): Pair<Float, Float> {
        return if (pcmPlayer.isPlaying()) {
            Pair(pcmPlayer.dspChain.lastRmsLeft, pcmPlayer.dspChain.lastRmsRight)
        } else {
            Pair(0f, 0f)
        }
    }

    fun cycleTempo(): Float {
        val steps = floatArrayOf(0.75f, 0.85f, 1.0f, 1.1f, 1.25f)
        val idx = steps.indexOfFirst { abs(it - currentTempo) < 0.02f }
        currentTempo = steps[(idx + 1) % steps.size]
        pcmPlayer.setTempoAndPitch(currentTempo, currentPitchSemitones)
        return currentTempo
    }

    fun cyclePitch(): Int {
        val steps = intArrayOf(-4, -2, -1, 0, 1, 2, 4)
        val idx = steps.indexOf(currentPitchSemitones)
        currentPitchSemitones = steps[(idx + 1) % steps.size]
        pcmPlayer.setTempoAndPitch(currentTempo, currentPitchSemitones)
        return currentPitchSemitones
    }

    fun togglePlayPause(): Boolean = pcmPlayer.togglePlayPause()
    fun isPlaying(): Boolean = pcmPlayer.isPlaying()
    fun currentPositionMs(): Int = pcmPlayer.currentPositionMs()
    fun durationMs(): Int = pcmPlayer.durationMs()
    fun seekTo(ms: Int) { pcmPlayer.seekTo(ms) }

    fun checkAbLoop() {
        val a = loopA ?: return
        val b = loopB ?: return
        if (pcmPlayer.isPlaying() && b > a + 500 && pcmPlayer.currentPositionMs() >= b) {
            pcmPlayer.seekTo(a)
        }
    }

    fun cycleAbLoop(): String {
        val pos = currentPositionMs()
        return when {
            loopA == null -> {
                loopA = pos
                "A: ${KaraokeEngine.formatTime(pos.toLong())}"
            }
            loopB == null -> {
                if (pos > (loopA ?: 0) + 500) {
                    loopB = pos
                    "A-B AKTİF"
                } else {
                    loopA = null
                    "A-B LOOP"
                }
            }
            else -> {
                loopA = null
                loopB = null
                "A-B LOOP"
            }
        }
    }

    fun getEqBandCount(): Int = equalizer?.numberOfBands?.toInt() ?: 5
    fun getEqBandRange(): Pair<Short, Short> {
        val range = equalizer?.bandLevelRange ?: return Pair(-1500, 1500)
        return Pair(range[0], range[1])
    }
    fun getEqBandFreqHz(band: Short): Int = (equalizer?.getCenterFreq(band) ?: 1000_000) / 1000
    fun setEqBandLevel(band: Short, levelMb: Short) {
        runCatching { equalizer?.setBandLevel(band, levelMb) }
    }

    fun applyEqPreset(name: String) {
        activeEqPreset = name
        val eq = equalizer ?: return
        val bands = eq.numberOfBands.toInt()
        val (minLvl, maxLvl) = getEqBandRange()
        val mid = ((minLvl + maxLvl) / 2).toInt()
        val span = (maxLvl - minLvl) / 2

        val curve = when (name) {
            "Rap" -> floatArrayOf(0.55f, 0.25f, -0.10f, 0.20f, 0.45f)
            "Vokal" -> floatArrayOf(-0.20f, 0.15f, 0.55f, 0.45f, 0.10f)
            "Karaoke" -> floatArrayOf(0.45f, 0.10f, -0.65f, -0.50f, 0.25f)
            else -> floatArrayOf(0f, 0f, 0f, 0f, 0f)
        }
        for (i in 0 until bands) {
            val factor = curve.getOrElse(i) { 0f }
            val target = (mid + span * factor).toInt().coerceIn(minLvl.toInt(), maxLvl.toInt())
            runCatching { eq.setBandLevel(i.toShort(), target.toShort()) }
        }
        runCatching { bassBoost?.setStrength(if (name == "Rap" || name == "Karaoke") 600 else 150) }
    }

    /**
     * Gerçek Mid-Side (L - R) PCM Faz İptalini canlı ses akışında açar/kapatır.
     */
    fun applyKaraokeVocalCut(enabled: Boolean) {
        vocalSuppressEnabled = enabled
        pcmPlayer.vocalCutEnabled = enabled
    }

    /**
     * Oto-Tune, Kompresör, De-Esser ve Eko/Reverb kaydırıcılarını canlı PCM zincirine bağlar.
     */
    fun applyVocalDsp(state: VocalDspState) {
        pcmPlayer.dspState = state
    }

    fun loadSafeAlbumArt(uri: Uri): Bitmap? {
        return runCatching {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture
            retriever.release()
            if (bytes == null) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 300 || bounds.outHeight / sample > 300) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }

    fun getNotesDirectory(): File {
        return context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
    }

    fun listVoiceNotes(): List<VoiceNoteItem> {
        val dir = getNotesDirectory()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("ProStudyo_Not_") && f.name.endsWith(".m4a") }
            ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.map { f ->
            VoiceNoteItem(f, f.name.removeSuffix(".m4a"), (f.length() / 1024L).coerceAtLeast(1L))
        }
    }

    fun toggleVoiceNotePlayback(file: File, onFinished: () -> Unit): Boolean {
        if (playingNotePath == file.absolutePath) {
            stopVoiceNotePlayback()
            return false
        }
        stopVoiceNotePlayback()
        return runCatching {
            val np = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    playingNotePath = null
                    onFinished()
                }
                prepare()
                start()
            }
            notePlayer = np
            playingNotePath = file.absolutePath
            true
        }.getOrDefault(false)
    }

    fun stopVoiceNotePlayback() {
        runCatching { notePlayer?.stop() }
        runCatching { notePlayer?.release() }
        notePlayer = null
        playingNotePath = null
    }

    fun toggleVoiceNoteRecording(): Pair<Boolean, String> {
        return if (!isRecordingNote) {
            runCatching {
                val outFile = File(getNotesDirectory(), "ProStudyo_Not_${System.currentTimeMillis()}.m4a")
                @Suppress("DEPRECATION")
                val rec = MediaRecorder().apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(96_000)
                    setAudioSamplingRate(44_100)
                    setOutputFile(outFile.absolutePath)
                    prepare()
                    start()
                }
                recorder = rec
                isRecordingNote = true
                Pair(true, outFile.name)
            }.getOrElse { Pair(false, it.message ?: "Kayıt başlatılamadı") }
        } else {
            runCatching {
                recorder?.stop()
                recorder?.release()
            }
            recorder = null
            isRecordingNote = false
            Pair(false, "Sesli not kaydedildi")
        }
    }

    private fun releaseHardwareFx() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
    }

    fun releaseAll() {
        if (isRecordingNote) toggleVoiceNoteRecording()
        stopVoiceNotePlayback()
        releaseHardwareFx()
        pcmPlayer.stop()
    }
}
