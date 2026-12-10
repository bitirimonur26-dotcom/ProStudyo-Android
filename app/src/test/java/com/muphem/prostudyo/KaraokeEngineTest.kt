package com.muphem.prostudyo

import com.muphem.prostudyo.audio.KaraokeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class KaraokeEngineTest {

    @Test
    fun parseLrcAndFindActiveLine_worksAccurately() {
        val sample = """
            [00:05.00] İlk satır
            [00:10.50] İkinci satır
            [00:18.250] Üçüncü satır
        """.trimIndent()
        val lines = KaraokeEngine.parseLyrics(sample)
        assertEquals(3, lines.size)
        assertEquals(5000L, lines[0].timeMs)
        assertEquals(10500L, lines[1].timeMs)
        assertEquals(18250L, lines[2].timeMs)
        assertEquals(0, KaraokeEngine.findActiveLineIndex(lines, 5200L))
        assertEquals(1, KaraokeEngine.findActiveLineIndex(lines, 14000L))
        assertEquals(2, KaraokeEngine.findActiveLineIndex(lines, 25000L))
    }

    @Test
    fun semitonesToPitchFactor_matchesEqualTemperament() {
        assertEquals(1.0f, KaraokeEngine.semitonesToPitchFactor(0), 0.001f)
        assertEquals(1.1224f, KaraokeEngine.semitonesToPitchFactor(2), 0.01f)
        assertEquals(0.8908f, KaraokeEngine.semitonesToPitchFactor(-2), 0.01f)
    }

    @Test
    fun calculateTapTempo_returnsExpectedBpm() {
        val taps = listOf(0L, 652L, 1304L, 1956L) // ~92 BPM
        assertEquals(92, KaraokeEngine.calculateTapTempo(taps))
    }

    @Test
    fun suppressVocalPcm16_reducesCenterChannelVocals() {
        val input = ShortArray(200) { 10000 }
        val output = KaraokeEngine.suppressVocalPcm16(input, 1.0f)
        assertEquals(input.size, output.size)
        assertTrue(abs(output[0].toInt()) < 2000)
    }
}
