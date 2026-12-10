package com.muphem.prostudyo.model

import android.net.Uri
import java.io.File

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val uri: Uri,
    val filePath: String? = null,
    val bpm: Int = 92,
    val musicalKey: String = "Cm"
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class TrackPin(
    val timeMs: Long,
    val label: String
)

data class TrackMetadata(
    val bpm: Int = 92,
    val musicalKey: String = "Cm",
    val lyricsRaw: String = "",
    val pins: List<TrackPin> = emptyList()
)

data class VoiceNoteItem(
    val file: File,
    val displayName: String,
    val sizeKb: Long
)

data class VocalDspState(
    val autoTuneEnabled: Boolean = false,
    val autoTuneAmount: Int = 65,
    val compressorEnabled: Boolean = false,
    val compressorAmount: Int = 50,
    val deEsserEnabled: Boolean = false,
    val deEsserAmount: Int = 40,
    val reverbEnabled: Boolean = false,
    val reverbAmount: Int = 35
)
