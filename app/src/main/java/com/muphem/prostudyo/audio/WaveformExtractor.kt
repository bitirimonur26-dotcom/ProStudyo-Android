package com.muphem.prostudyo.audio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * 1 GB RAM (SM-T113) için düşük bellekli gerçek ses zarfı (waveform) çıkarıcı.
 * Dosyayı belleğe yüklemeden 76 zaman penceresinden örnek alarak gerçek tepe değerlerini hesaplar.
 */
object WaveformExtractor {

    suspend fun extractRealPeaks(
        context: Context,
        uri: Uri,
        barCount: Int = 76
    ): FloatArray? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var durationUs = 0L

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        fmt.getLong(MediaFormat.KEY_DURATION)
                    } else 0L
                    break
                }
            }
            if (audioTrackIndex < 0 || durationUs <= 0L) return@withContext null

            extractor.selectTrack(audioTrackIndex)
            val buffer = ByteBuffer.allocate(8192)
            val peaks = FloatArray(barCount)
            var maxPeak = 1f
            val stepUs = max(1L, durationUs / barCount)

            for (b in 0 until barCount) {
                extractor.seekTo(b * stepUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size > 0) {
                    var sum = 0L
                    var count = 0
                    val limit = size.coerceAtMost(2048)
                    var idx = 0
                    while (idx < limit) {
                        sum += abs(buffer.get(idx).toInt())
                        count++
                        idx += 2
                    }
                    val avg = if (count > 0) sum.toFloat() / count.toFloat() else 0f
                    peaks[b] = avg
                    if (avg > maxPeak) maxPeak = avg
                } else {
                    peaks[b] = 15f
                }
            }

            // Normalize 0.16f .. 1.0f
            for (b in 0 until barCount) {
                peaks[b] = (0.16f + 0.84f * (peaks[b] / maxPeak)).coerceIn(0.16f, 1.0f)
            }
            peaks
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }
}
