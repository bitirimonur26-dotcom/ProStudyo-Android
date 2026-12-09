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
    fun parsePlainText_autoGeneratesSyncedTimeline() {
        val lines = KaraokeEngine.parseLyrics("Satır 1\nSatır 2\nSatır 3", 30_000L)
        assertEquals(3, lines.size)
        assertEquals(0L, lines[0].timeMs)
        assertEquals(10_000L, lines[1].timeMs)
        assertEquals(20_000L, lines[2].timeMs)
    }

    @Test
    fun suppressVocalPcm16_reducesCenterChannelVocals() {
        // Saf merkez kanal (L == R) yüksek enerjili vokal simülasyonu
        val input = ShortArray(200) { 10000 }
        val output = KaraokeEngine.suppressVocalPcm16(input, 1.0f)
        assertEquals(input.size, output.size)
        // İlk örneklerde orta-yüksek merkez enerji belirgin biçimde bastırılmalı
        assertTrue(abs(output[0].toInt()) < 2000)
    }
}
