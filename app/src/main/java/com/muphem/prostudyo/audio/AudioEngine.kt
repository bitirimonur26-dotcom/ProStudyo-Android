package com.muphem.prostudyo.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.os.Environment
import com.muphem.prostudyo.model.Track
import com.muphem.prostudyo.model.VocalDspState
import java.io.File

/**
 * SM-T113 (1 GB RAM / API 27) için optimize edilmiş yerel ses, 5-bant EQ,
 * Karaoke vokal bandı bastırma, A-B döngü ve tek dokunuşla sesli not kayıt motoru.
 */
class AudioEngine(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var presetReverb: PresetReverb? = null
    private var recorder: MediaRecorder? = null

    var isRecordingNote: Boolean = false
        private set

    var loopA: Int? = null
    var loopB: Int? = null
    var vocalSuppressEnabled: Boolean = false
        private set
    var activeEqPreset: String = "Rap"
        private set

    var onCompletion: (() -> Unit)? = null

    fun playTrack(track: Track, onPrepared: (durationMs: Int) -> Unit) {
        releasePlayerOnly()
        val player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setDataSource(context, track.uri)
            setOnPreparedListener { mp ->
                attachAudioEffects(mp.audioSessionId)
                mp.start()
                onPrepared(mp.duration)
            }
            setOnCompletionListener {
                onCompletion?.invoke()
            }
            prepareAsync()
        }
        mediaPlayer = player
        loopA = null
        loopB = null
    }

    private fun attachAudioEffects(sessionId: Int) {
        runCatching {
            equalizer?.release()
            equalizer = Equalizer(0, sessionId).apply { enabled = true }
            bassBoost?.release()
            bassBoost = BassBoost(0, sessionId).apply { enabled = true }
            presetReverb?.release()
            presetReverb = PresetReverb(0, sessionId).apply { enabled = false }
            applyEqPreset(activeEqPreset)
            if (vocalSuppressEnabled) {
                applyKaraokeVocalCut(true)
            }
        }
    }

    fun togglePlayPause(): Boolean {
        val mp = mediaPlayer ?: return false
        return if (mp.isPlaying) {
            mp.pause()
            false
        } else {
            mp.start()
            true
        }
    }

    fun isPlaying(): Boolean = mediaPlayer?.isPlaying == true

    fun currentPositionMs(): Int = mediaPlayer?.currentPosition ?: 0

    fun durationMs(): Int = mediaPlayer?.duration ?: 0

    fun seekTo(ms: Int) {
        mediaPlayer?.seekTo(ms.coerceAtLeast(0))
    }

    /**
     * 50 ms döngüde A-B Loop sınırını denetler.
     */
    fun checkAbLoop() {
        val a = loopA ?: return
        val b = loopB ?: return
        val mp = mediaPlayer ?: return
        if (mp.isPlaying && b > a + 500 && mp.currentPosition >= b) {
            mp.seekTo(a)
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
            "Karaoke" -> floatArrayOf(0.45f, 0.10f, -0.85f, -0.70f, 0.25f)
            else -> floatArrayOf(0f, 0f, 0f, 0f, 0f)
        }

        for (i in 0 until bands) {
            val factor = curve.getOrElse(i) { 0f }
            val target = (mid + span * factor).toInt().coerceIn(minLvl.toInt(), maxLvl.toInt())
            runCatching { eq.setBandLevel(i.toShort(), target.toShort()) }
        }

        runCatching {
            bassBoost?.setStrength(if (name == "Rap" || name == "Karaoke") 600 else 150)
        }
    }

    fun applyKaraokeVocalCut(enabled: Boolean) {
        vocalSuppressEnabled = enabled
        if (enabled) {
            applyEqPreset("Karaoke")
        } else {
            applyEqPreset(if (activeEqPreset == "Karaoke") "Rap" else activeEqPreset)
        }
    }

    fun applyVocalDsp(state: VocalDspState) {
        runCatching {
            presetReverb?.enabled = state.reverbEnabled
            if (state.reverbEnabled) {
                presetReverb?.preset = when {
                    state.reverbAmount > 66 -> PresetReverb.PRESET_LARGEHALL
                    state.reverbAmount > 33 -> PresetReverb.PRESET_MEDIUMROOM
                    else -> PresetReverb.PRESET_SMALLROOM
                }
            }
            if (state.compressorEnabled) {
                bassBoost?.setStrength((state.compressorAmount * 8).coerceIn(0, 900).toShort())
            }
        }
    }

    /**
     * 1 GB RAM güvenliği için kapağı en fazla 300x300 RGB_565 olarak çözümler (~180 KB).
     */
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

    fun toggleVoiceNoteRecording(): Pair<Boolean, String> {
        return if (!isRecordingNote) {
            runCatching {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
                val outFile = File(dir, "ProStudyo_Not_${System.currentTimeMillis()}.m4a")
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

    private fun releasePlayerOnly() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { presetReverb?.release() }
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        equalizer = null
        bassBoost = null
        presetReverb = null
        mediaPlayer = null
    }

    fun releaseAll() {
        if (isRecordingNote) toggleVoiceNoteRecording()
        releasePlayerOnly()
    }
}
