package com.muphem.prostudyo

import com.muphem.prostudyo.audio.VocalDspChain
import com.muphem.prostudyo.model.VocalDspState
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VocalDspChainTest {

    @Test
    fun midSideVocalCut_attenuatesCenterVocalAndKeepsStereoSide() {
        val chain = VocalDspChain(44100)
        // 1 kHz saf merkez vokal (L == R)
        val pcm = ShortArray(1024)
        for (f in 0 until 512) {
            val v = (sin(2.0 * PI * 1000.0 * f / 44100.0) * 16000.0).toInt().toShort()
            pcm[f * 2] = v
            pcm[f * 2 + 1] = v
        }
        chain.processStereoInPlace(pcm, pcm.size, vocalCutEnabled = true, dsp = VocalDspState())
        val peakAfter = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Merkez 1kHz vokal ciddi oranda bastırılmalı, kalan=$peakAfter", peakAfter < 4000)
    }

    @Test
    fun deEsser_reducesHighFrequencySibilance() {
        val chain = VocalDspChain(44100)
        // 7.5 kHz sert 's' sibilans sinyali
        val pcm = ShortArray(1024)
        for (f in 0 until 512) {
            val v = (sin(2.0 * PI * 7500.0 * f / 44100.0) * 20000.0).toInt().toShort()
            pcm[f * 2] = v
            pcm[f * 2 + 1] = v
        }
        val dsp = VocalDspState(deEsserEnabled = true, deEsserAmount = 90)
        chain.processStereoInPlace(pcm, pcm.size, vocalCutEnabled = false, dsp = dsp)
        val tailPeak = (300 until 512).maxOf { abs(pcm[it * 2].toInt()) }
        assertTrue("7.5kHz sibilans tepe seviyesi düşmeli, kalan=$tailPeak", tailPeak < 15000)
    }

    @Test
    fun compressorAndEchoAndAutoTune_runCleanlyAndComputeLiveRms() {
        val chain = VocalDspChain(44100)
        val pcm = ShortArray(1024)
        for (f in 0 until 512) {
            val v = (sin(2.0 * PI * 220.0 * f / 44100.0) * 12000.0).toInt().toShort()
            pcm[f * 2] = v
            pcm[f * 2 + 1] = v
        }
        val dsp = VocalDspState(
            autoTuneEnabled = true, autoTuneAmount = 70,
            compressorEnabled = true, compressorAmount = 60,
            deEsserEnabled = true, deEsserAmount = 50,
            reverbEnabled = true, reverbAmount = 45
        )
        chain.processStereoInPlace(pcm, pcm.size, vocalCutEnabled = false, dsp = dsp, musicalKey = "Cm")
        assertTrue("Canlı RMS L > 0 olmalı", chain.lastRmsLeft > 0.05f)
        assertTrue("Canlı RMS R > 0 olmalı", chain.lastRmsRight > 0.05f)
    }
}
