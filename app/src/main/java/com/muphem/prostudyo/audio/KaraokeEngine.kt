package com.muphem.prostudyo.audio

import com.muphem.prostudyo.model.LyricLine
import kotlin.math.max
import kotlin.math.min

/**
 * Senkronize LRC Karaoke motoru + 32-bit ARM dostu Mid-Side Vokal Bastırma DSP çekirdeği.
 */
object KaraokeEngine {

    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\](.*)""")

    /**
     * LRC formatındaki zaman damgalı sözleri ayrıştırır.
     * Zaman damgası olmayan düz metin gelirse parça süresine göre otomatik eşit aralıkla senkronlar.
     */
    fun parseLyrics(rawText: String, trackDurationMs: Long = 180_000L): List<LyricLine> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()

        val timed = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()

        cleaned.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val match = lrcRegex.find(trimmed)
            if (match != null) {
                val minVal = match.groupValues[1].toLongOrNull() ?: 0L
                val secVal = match.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = match.groupValues[3]
                val msVal = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.take(3).toLongOrNull() ?: 0L
                }
                val text = match.groupValues[4].trim()
                if (text.isNotEmpty()) {
                    timed.add(LyricLine(minVal * 60_000L + secVal * 1_000L + msVal, text))
                }
            } else if (!trimmed.startsWith("[")) {
                plainLines.add(trimmed)
            }
        }

        if (timed.isNotEmpty()) {
            return timed.sortedBy { it.timeMs }
        }

        // Düz metin için otomatik eşit zamanlı karaoke dağılımı
        if (plainLines.isEmpty()) return emptyList()
        val safeDuration = max(trackDurationMs, plainLines.size * 3_000L)
        val step = safeDuration / plainLines.size
        return plainLines.mapIndexed { index, text ->
            LyricLine(index * step, text)
        }
    }

    /**
     * 50 ms döngüde sıfır tahsisli ikili arama (binary search) ile aktif satır indeksini döner.
     */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (positionMs < lines.first().timeMs) return 0

        var low = 0
        var high = lines.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /**
     * Stereo 16-bit PCM tamponu üzerinde Mid-Side (L - R) merkez vokal bastırma + alt bas koruma.
     * strength: 0.0f (kapalı) .. 1.0f (tam vokal bastırma)
     */
    fun suppressVocalPcm16(stereoPcm: ShortArray, strength: Float): ShortArray {
        val s = min(1f, max(0f, strength))
        if (s <= 0.01f || stereoPcm.size < 2) return stereoPcm.copyOf()

        val out = ShortArray(stereoPcm.size)
        var lowPassState = 0f
        val alpha = 0.08f // ~180 Hz altı bas/kick koruma filtresi

        var i = 0
        while (i + 1 < stereoPcm.size) {
            val left = stereoPcm[i].toFloat()
            val right = stereoPcm[i + 1].toFloat()

            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f

            // Alt frekans bası koru, orta vokal bandını bastır
            lowPassState += alpha * (mid - lowPassState)
            val preservedMid = lowPassState + (mid - lowPassState) * (1f - s)

            val newLeft = (preservedMid + side).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val newRight = (preservedMid - side).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = newLeft.toShort()
            out[i + 1] = newRight.toShort()
            i += 2
        }
        return out
    }

    fun formatTime(ms: Long): String {
        val totalSec = max(0L, ms / 1000L)
        val minutes = totalSec / 60L
        val seconds = totalSec % 60L
        return String.format("%02d:%02d", minutes, seconds)
    }
}
