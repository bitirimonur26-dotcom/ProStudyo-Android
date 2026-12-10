package com.muphem.prostudyo.data

import android.content.SharedPreferences
import com.muphem.prostudyo.model.TrackMetadata
import com.muphem.prostudyo.model.TrackPin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Parça bazlı kalıcı JSON depolama (BPM, Ton, Sözler, İğneler, Gerçek Dalga Önbelleği)
 * ve müzik dosyasının yanındaki .lrc dosyasını otomatik okuma.
 */
object TrackStore {

    fun loadMetadata(prefs: SharedPreferences, trackId: Long): TrackMetadata {
        val raw = prefs.getString("meta_$trackId", null) ?: return TrackMetadata()
        return parseMetadataJson(raw)
    }

    fun saveMetadata(prefs: SharedPreferences, trackId: Long, meta: TrackMetadata) {
        prefs.edit().putString("meta_$trackId", serializeMetadataJson(meta)).apply()
    }

    fun serializeMetadataJson(meta: TrackMetadata): String {
        val pinsArr = JSONArray()
        for (pin in meta.pins) {
            pinsArr.put(JSONObject().put("t", pin.timeMs).put("l", pin.label))
        }
        return JSONObject()
            .put("bpm", meta.bpm)
            .put("key", meta.musicalKey)
            .put("lyrics", meta.lyricsRaw)
            .put("pins", pinsArr)
            .toString()
    }

    fun parseMetadataJson(raw: String): TrackMetadata {
        return runCatching {
            val obj = JSONObject(raw)
            val pinsArr = obj.optJSONArray("pins")
            val pins = mutableListOf<TrackPin>()
            if (pinsArr != null) {
                for (i in 0 until pinsArr.length()) {
                    val item = pinsArr.getJSONObject(i)
                    pins.add(TrackPin(item.optLong("t", 0L), item.optString("l", "İğne")))
                }
            }
            TrackMetadata(
                bpm = obj.optInt("bpm", 92),
                musicalKey = obj.optString("key", "Cm"),
                lyricsRaw = obj.optString("lyrics", ""),
                pins = pins
            )
        }.getOrDefault(TrackMetadata())
    }

    fun loadCachedWaveform(prefs: SharedPreferences, trackId: Long): FloatArray? {
        val csv = prefs.getString("wave_$trackId", null) ?: return null
        val parts = csv.split(",")
        if (parts.size < 16) return null
        return FloatArray(parts.size) { idx -> parts[idx].toFloatOrNull()?.coerceIn(0.12f, 1f) ?: 0.25f }
    }

    fun saveCachedWaveform(prefs: SharedPreferences, trackId: Long, bars: FloatArray) {
        val csv = bars.joinToString(",") { String.format("%.3f", it) }
        prefs.edit().putString("wave_$trackId", csv).apply()
    }

    /**
     * Müzik dosyasının yanında aynı isimde .lrc dosyası varsa otomatik okur.
     */
    fun tryReadSiblingLrc(audioPath: String?): String? {
        if (audioPath.isNullOrBlank()) return null
        return runCatching {
            val audioFile = File(audioPath)
            val baseName = audioFile.nameWithoutExtension
            val lrcFile = File(audioFile.parentFile, "$baseName.lrc")
            if (lrcFile.exists() && lrcFile.canRead() && lrcFile.length() < 256_000L) {
                lrcFile.readText(Charsets.UTF_8)
            } else {
                null
            }
        }.getOrNull()
    }
}
