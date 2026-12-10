package com.muphem.prostudyo.audio

import com.muphem.prostudyo.model.LyricLine
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Senkronize LRC Karaoke motoru, Tap Tempo, Yarım-Ton Pitch hesaplayıcı ve
 * 32-bit ARM dostu Mid-Side Vokal Bastırma DSP çekirdeği.
 */
object KaraokeEngine {

    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\](.*)""")

    fun parseLyrics(rawText: String, trackDurationMs: Long = 180_000L): List<LyricLine> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()

        val timed = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()

        for (line in cleaned.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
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

        if (plainLines.isEmpty()) return emptyList()
        val safeDuration = max(trackDurationMs, plainLines.size * 3_000L)
        val step = safeDuration / plainLines.size
        return plainLines.mapIndexed { index, text ->
            LyricLine(index * step, text)
        }
    }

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
     * Yarım ton (-4..+4) değerini MediaPlayer.playbackParams pitch çarpanına dönüştürür.
     */
    fun semitonesToPitchFactor(semitones: Int): Float {
        val clamped = semitones.coerceIn(-6, 6)
        return 2.0.pow(clamped / 12.0).toFloat()
    }

    /**
     * Dokunma zaman damgalarından (ms) ortalama Tap Tempo BPM hesaplar.
     */
    fun calculateTapTempo(timestampsMs: List<Long>): Int? {
        if (timestampsMs.size < 2) return null
        val intervals = mutableListOf<Long>()
        for (i in 1 until timestampsMs.size) {
            val diff = timestampsMs[i] - timestampsMs[i - 1]
            if (diff in 250L..1500L) intervals.add(diff)
        }
        if (intervals.isEmpty()) return null
        val avgMs = intervals.average()
        return (60_000.0 / avgMs).roundToInt().coerceIn(50, 220)
    }

    fun suppressVocalPcm16(stereoPcm: ShortArray, strength: Float): ShortArray {
        val s = min(1f, max(0f, strength))
        if (s <= 0.01f || stereoPcm.size < 2) return stereoPcm.copyOf()

        val out = ShortArray(stereoPcm.size)
        var lowPassState = 0f
        val alpha = 0.08f

        var i = 0
        while (i + 1 < stereoPcm.size) {
            val left = stereoPcm[i].toFloat()
            val right = stereoPcm[i + 1].toFloat()

            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f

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
