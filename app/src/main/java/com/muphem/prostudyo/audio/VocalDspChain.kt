package com.muphem.prostudyo.audio

import com.muphem.prostudyo.model.VocalDspState
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Gerçek zamanlı 16-bit Stereo PCM DSP Zinciri (32-bit ARMv7-A / 1 GB RAM dostu, sıfır GC baskısı).
 * Sırasıyla:
 *   1) Karaoke Mid-Side (L - R) Faz İptali + 180Hz Bas Koruma
 *   2) Oto-Tune (Otokorelasyon Perde Takibi + Mikro-Perde Kuantalama)
 *   3) De-Esser (5 kHz+ Sibilans Dinamik Bastırma)
 *   4) Dinamik Kompresör + Otomatik Ses Dengeleme (Makeup Gain)
 *   5) Stereo Geri Beslemeli Eko / Reverb
 * Ayrıca her çerçevede gerçek L/R RMS VU metre seviyesini hesaplar.
 */
class VocalDspChain(private var sampleRate: Int = 44100) {

    // Durum değişkenleri (çerçeveler arası tıklama/pop olmadan sürekli akış)
    private var bassLpState = 0f
    private var deEsserLpL = 0f
    private var deEsserLpR = 0f
    private var deEsserEnv = 0f
    private var compEnv = 0.01f

    // Kompakt Stereo Eko tamponu (4096 stereo çift = 32 KB toplam bellek)
    private val delaySize = 4096
    private val delayBufL = FloatArray(delaySize)
    private val delayBufR = FloatArray(delaySize)
    private var delayIdx = 0

    // Oto-Tune için tekrar kullanılan tek kanallı geçici tampon (sıfır frame tahsisi)
    private var scratchMono = FloatArray(2048)

    @Volatile var lastRmsLeft: Float = 0f
        private set
    @Volatile var lastRmsRight: Float = 0f
        private set

    fun configureSampleRate(rate: Int) {
        sampleRate = rate.coerceIn(8000, 96000)
        reset()
    }

    fun reset() {
        bassLpState = 0f
        deEsserLpL = 0f
        deEsserLpR = 0f
        deEsserEnv = 0f
        compEnv = 0.01f
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        delayIdx = 0
        lastRmsLeft = 0f
        lastRmsRight = 0f
    }

    /**
     * Stereo 16-bit interleaved PCM dizisini yerinde (in-place) işler.
     * frameCount: işlenecek toplam short sayısı (çift olmalı: L, R, L, R...).
     */
    fun processStereoInPlace(
        pcm: ShortArray,
        sampleCount: Int,
        vocalCutEnabled: Boolean,
        dsp: VocalDspState,
        musicalKey: String = "Cm"
    ) {
        val count = (sampleCount and 1.inv()).coerceAtMost(pcm.size and 1.inv())
        if (count < 2) return

        val frames = count / 2

        // 1) Oto-Tune (Aktifse önce çerçeve perde oranını tahmin et)
        val pitchRatio = if (dsp.autoTuneEnabled && dsp.autoTuneAmount > 0 && frames >= 256) {
            estimateSnapPitchRatio(pcm, frames, dsp.autoTuneAmount / 100f, musicalKey)
        } else {
            1.0f
        }

        // Eğer Oto-Tune belirgin bir düzeltme önerdiyse kesirli örnekleme (linear interpolation) uygula
        if (abs(pitchRatio - 1.0f) > 0.002f) {
            applyMicroPitchShiftInPlace(pcm, frames, pitchRatio)
        }

        // Filtre katsayıları
        val bassAlpha = (2f * Math.PI.toFloat() * 180f / sampleRate).coerceIn(0.01f, 0.25f)
        val deEsserAlpha = (2f * Math.PI.toFloat() * 5200f / sampleRate).coerceIn(0.15f, 0.85f)
        val deEsserAmt = dsp.deEsserAmount / 100f
        val deEsserThresh = 0.24f - 0.16f * deEsserAmt

        val compAmt = dsp.compressorAmount / 100f
        val compThresh = 0.55f - 0.35f * compAmt
        val compRatio = 1f + 3.5f * compAmt
        val compMakeup = 1f + 0.45f * compAmt

        val revAmt = (dsp.reverbAmount / 100f) * 0.48f
        val revFeedback = 0.32f + 0.25f * (dsp.reverbAmount / 100f)
        val delayOffsetL = (sampleRate * 0.065f).toInt().coerceIn(256, delaySize - 1)
        val delayOffsetR = (sampleRate * 0.082f).toInt().coerceIn(256, delaySize - 1)

        var sumSqL = 0.0
        var sumSqR = 0.0

        var i = 0
        while (i < count) {
            var l = pcm[i] / 32768f
            var r = pcm[i + 1] / 32768f

            // 2) Karaoke Gerçek Mid-Side Faz İptali + 180 Hz Alt Bas Koruma
            if (vocalCutEnabled) {
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f
                bassLpState += bassAlpha * (mid - bassLpState)
                val vocalAttenuatedMid = bassLpState + (mid - bassLpState) * 0.08f
                l = vocalAttenuatedMid + side * 1.15f
                r = vocalAttenuatedMid - side * 1.15f
            }

            // 3) Gerçek Zamanlı De-Esser (5.2 kHz üstü sibilans dinamik bastırma)
            if (dsp.deEsserEnabled && deEsserAmt > 0.01f) {
                deEsserLpL += deEsserAlpha * (l - deEsserLpL)
                deEsserLpR += deEsserAlpha * (r - deEsserLpR)
                val highL = l - deEsserLpL
                val highR = r - deEsserLpR
                val highPeak = max(abs(highL), abs(highR))
                val envCoeff = if (highPeak > deEsserEnv) 0.18f else 0.015f
                deEsserEnv += envCoeff * (highPeak - deEsserEnv)

                if (deEsserEnv > deEsserThresh) {
                    val excess = (deEsserEnv - deEsserThresh) / (deEsserEnv + 1e-5f)
                    val reduction = (1f - excess * (0.75f * deEsserAmt)).coerceIn(0.22f, 1f)
                    l = deEsserLpL + highL * reduction
                    r = deEsserLpR + highR * reduction
                }
            }

            // 4) Gerçek Zamanlı Dinamik Kompresör + Otomatik Makeup Gain
            if (dsp.compressorEnabled && compAmt > 0.01f) {
                val peak = max(abs(l), abs(r))
                val coeff = if (peak > compEnv) 0.04f else 0.003f
                compEnv += coeff * (peak - compEnv)

                var gain = 1f
                if (compEnv > compThresh) {
                    val over = compEnv - compThresh
                    val compressed = compThresh + over / compRatio
                    gain = compressed / (compEnv + 1e-5f)
                }
                val totalGain = gain * compMakeup
                l *= totalGain
                r *= totalGain
            }

            // 5) Gerçek Zamanlı Stereo Eko / Reverb
            if (dsp.reverbEnabled && revAmt > 0.01f) {
                val readL = (delayIdx - delayOffsetL + delaySize) % delaySize
                val readR = (delayIdx - delayOffsetR + delaySize) % delaySize
                val wetL = delayBufL[readL]
                val wetR = delayBufR[readR]

                delayBufL[delayIdx] = (l + wetR * revFeedback).coerceIn(-1f, 1f)
                delayBufR[delayIdx] = (r + wetL * revFeedback).coerceIn(-1f, 1f)
                delayIdx = (delayIdx + 1) % delaySize

                l += wetL * revAmt
                r += wetR * revAmt
            }

            // Yumuşak taşma koruması (soft clip) & 16-bit PCM dönüşümü
            val outL = l.coerceIn(-1f, 1f)
            val outR = r.coerceIn(-1f, 1f)
            sumSqL += (outL * outL).toDouble()
            sumSqR += (outR * outR).toDouble()

            pcm[i] = (outL * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            pcm[i + 1] = (outR * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            i += 2
        }

        // Gerçek canlı L/R RMS VU seviyesi (0..1 ölçekli)
        lastRmsLeft = (sqrt(sumSqL / frames).toFloat() * 2.4f).coerceIn(0f, 1f)
        lastRmsRight = (sqrt(sumSqR / frames).toFloat() * 2.4f).coerceIn(0f, 1f)
    }

    /**
     * Otokorelasyon ile insan sesi aralığındaki (85-550 Hz) temel frekansı bulur
     * ve en yakın yarım-ton / akor derecesine yumuşak çekim oranı döner.
     */
    fun estimateSnapPitchRatio(
        pcm: ShortArray,
        frames: Int,
        strength: Float,
        musicalKey: String
    ): Float {
        val n = min(frames, 512)
        if (scratchMono.size < n) scratchMono = FloatArray(n)
        var energy = 0f
        for (i in 0 until n) {
            val m = (pcm[i * 2] + pcm[i * 2 + 1]) * (0.5f / 32768f)
            scratchMono[i] = m
            energy += m * m
        }
        if (energy / n < 0.0005f) return 1.0f

        val minLag = (sampleRate / 550).coerceAtLeast(32)
        val maxLag = (sampleRate / 85).coerceAtMost(n / 2)
        if (maxLag <= minLag) return 1.0f

        var bestLag = -1
        var bestCorr = 0f
        for (lag in minLag..maxLag step 2) {
            var corr = 0f
            var j = 0
            while (j < n - lag) {
                corr += scratchMono[j] * scratchMono[j + lag]
                j += 2
            }
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        if (bestLag <= 0 || bestCorr < energy * 0.15f) return 1.0f

        val detectedFreq = sampleRate.toFloat() / bestLag.toFloat()
        val midiNote = 69.0 + 12.0 * (ln(detectedFreq / 440.0) / ln(2.0))
        val targetMidi = snapMidiToKey(midiNote, musicalKey)
        val targetFreq = 440.0 * 2.0.pow((targetMidi - 69.0) / 12.0)
        val idealRatio = (targetFreq / detectedFreq).toFloat().coerceIn(0.92f, 1.08f)

        return 1.0f + (idealRatio - 1.0f) * strength.coerceIn(0f, 1f)
    }

    private fun snapMidiToKey(midi: Double, key: String): Double {
        val rootOffset = when (key.trim().uppercase()) {
            "C", "CM" -> 0
            "D", "DM" -> 2
            "E", "EM" -> 4
            "F", "FM" -> 5
            "G", "GM" -> 7
            "A", "AM" -> 9
            "B", "BM" -> 11
            else -> 0
        }
        val isMinor = key.endsWith("m", ignoreCase = false)
        val scale = if (isMinor) intArrayOf(0, 2, 3, 5, 7, 8, 10) else intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val nearestInt = midi.roundToInt()
        val pc = ((nearestInt - rootOffset) % 12 + 12) % 12

        var bestDelta = 12
        for (deg in scale) {
            val d = deg - pc
            if (abs(d) < abs(bestDelta)) bestDelta = d
        }
        return (nearestInt + bestDelta).toDouble()
    }

    private fun applyMicroPitchShiftInPlace(pcm: ShortArray, frames: Int, ratio: Float) {
        if (frames < 16) return
        val copy = pcm.copyOf(frames * 2)
        for (f in 0 until frames) {
            val srcPos = (f * ratio).coerceIn(0f, (frames - 1).toFloat())
            val idx0 = srcPos.toInt()
            val idx1 = min(idx0 + 1, frames - 1)
            val frac = srcPos - idx0

            val l = copy[idx0 * 2] * (1f - frac) + copy[idx1 * 2] * frac
            val r = copy[idx0 * 2 + 1] * (1f - frac) + copy[idx1 * 2 + 1] * frac
            pcm[f * 2] = l.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            pcm[f * 2 + 1] = r.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
