package com.muphem.prostudyo

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.muphem.prostudyo.ai.StudioAiEngine
import com.muphem.prostudyo.audio.AudioEngine
import com.muphem.prostudyo.audio.AudioPlaybackService
import com.muphem.prostudyo.audio.KaraokeEngine
import com.muphem.prostudyo.audio.WaveformExtractor
import com.muphem.prostudyo.data.TrackStore
import com.muphem.prostudyo.databinding.ActivityMainBinding
import com.muphem.prostudyo.model.LyricLine
import com.muphem.prostudyo.model.Track
import com.muphem.prostudyo.model.TrackMetadata
import com.muphem.prostudyo.model.TrackPin
import com.muphem.prostudyo.model.VocalDspState
import com.muphem.prostudyo.ui.LyricAdapter
import com.muphem.prostudyo.ui.TrackAdapter
import com.muphem.prostudyo.ui.VoiceNoteAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var audioEngine: AudioEngine
    private lateinit var trackAdapter: TrackAdapter
    private lateinit var lyricAdapter: LyricAdapter
    private lateinit var noteAdapter: VoiceNoteAdapter

    private val uiScope = CoroutineScope(Dispatchers.Main + Job())
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("pro_studyo_v2_prefs", Context.MODE_PRIVATE) }

    private val allTracks = mutableListOf<Track>()
    private var currentTrackIndex = -1
    private var currentLyrics: List<LyricLine> = emptyList()
    private var currentLyricsRaw: String = ""
    private val currentPins = mutableListOf<TrackPin>()
    private var currentBpm = 92
    private var currentKey = "Cm"

    private val tapTimestamps = mutableListOf<Long>()
    private var isKaraokeExpanded = false
    private var dspState = VocalDspState()
    private var activeTabIndex = 1

    private val progressRunnable = object : Runnable {
        override fun run() {
            updatePlaybackTick()
            mainHandler.postDelayed(this, 50L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioEngine = AudioEngine(this).apply {
            onCompletion = { playNextTrack() }
        }

        setupAdapters()
        setupTabs()
        setupPlayerControls()
        setupKaraokeDynamicToggle()
        setupStudioAiPanel()
        setupVocalDspPanel()
        setupEqPanel()
        setupLyricsPanel()
        setupNotesPanel()

        loadSavedSettings()
        refreshVoiceNotes()
        requestNeededPermissionsAndScan()
        mainHandler.post(progressRunnable)
    }

    private fun setupAdapters() {
        trackAdapter = TrackAdapter { track ->
            val idx = allTracks.indexOfFirst { it.id == track.id }
            if (idx >= 0) startTrackAt(idx)
        }
        binding.rvTracks.layoutManager = LinearLayoutManager(this)
        binding.rvTracks.adapter = trackAdapter

        lyricAdapter = LyricAdapter { line ->
            audioEngine.seekTo(line.timeMs.toInt())
        }
        binding.rvLyrics.layoutManager = LinearLayoutManager(this)
        binding.rvLyrics.adapter = lyricAdapter

        noteAdapter = VoiceNoteAdapter(
            onPlayToggle = { item ->
                audioEngine.toggleVoiceNotePlayback(item.file) {
                    mainHandler.post { refreshVoiceNotes() }
                }
                refreshVoiceNotes()
            },
            onDelete = { item ->
                AlertDialog.Builder(this)
                    .setTitle("Sesli Notu Sil")
                    .setMessage("${item.displayName} silinsin mi?")
                    .setPositiveButton("Sil") { _, _ ->
                        if (audioEngine.playingNotePath == item.file.absolutePath) {
                            audioEngine.stopVoiceNotePlayback()
                        }
                        item.file.delete()
                        refreshVoiceNotes()
                    }
                    .setNegativeButton("Vazgeç", null)
                    .show()
            }
        )
        binding.rvNotes.layoutManager = LinearLayoutManager(this)
        binding.rvNotes.adapter = noteAdapter
    }

    private fun selectTab(index: Int) {
        activeTabIndex = index
        val tabs = listOf(
            Triple(binding.tabLibrary, binding.indLibrary, binding.panelLibrary),
            Triple(binding.tabStudio, binding.indStudio, binding.panelStudio),
            Triple(binding.tabEq, binding.indEq, binding.panelEq),
            Triple(binding.tabLyrics, binding.indLyrics, binding.panelLyrics),
            Triple(binding.tabNotes, binding.indNotes, binding.panelNotes)
        )
        for (i in tabs.indices) {
            val (tv, ind, panel) = tabs[i]
            val active = i == index
            panel.visibility = if (active) View.VISIBLE else View.GONE
            ind.visibility = if (active) View.VISIBLE else View.INVISIBLE
            tv.setTextColor(
                ContextCompat.getColor(this, if (active) R.color.text_primary else R.color.text_secondary)
            )
        }
    }

    private fun setupTabs() {
        binding.tabLibrary.setOnClickListener { selectTab(0) }
        binding.tabStudio.setOnClickListener { selectTab(1) }
        binding.tabEq.setOnClickListener { selectTab(2) }
        binding.tabLyrics.setOnClickListener { selectTab(3) }
        binding.tabNotes.setOnClickListener {
            refreshVoiceNotes()
            selectTab(4)
        }
        binding.pillEq.setOnClickListener { selectTab(2) }
        binding.tvPinBadge.setOnClickListener { selectTab(3) }
        selectTab(1)
    }

    private fun setupPlayerControls() {
        binding.btnPlayPause.setOnClickListener {
            if (currentTrackIndex < 0 && allTracks.isNotEmpty()) {
                startTrackAt(0)
            } else {
                val playing = audioEngine.togglePlayPause()
                binding.btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            }
        }
        binding.btnPrev.setOnClickListener { playPrevTrack() }
        binding.btnNext.setOnClickListener { playNextTrack() }

        // Tap Tempo on BPM pill
        binding.pillBpm.setOnClickListener {
            val now = System.currentTimeMillis()
            if (tapTimestamps.isNotEmpty() && now - tapTimestamps.last() > 2000L) {
                tapTimestamps.clear()
            }
            tapTimestamps.add(now)
            if (tapTimestamps.size > 6) tapTimestamps.removeAt(0)
            val measured = KaraokeEngine.calculateTapTempo(tapTimestamps)
            if (measured != null) {
                currentBpm = measured
                binding.pillBpm.text = "$currentBpm BPM"
                persistCurrentTrackMetadata()
            } else {
                Toast.makeText(this, "Tap Tempo: Ritimle 2-3 kez dokun", Toast.LENGTH_SHORT).show()
            }
        }

        // Musical Key picker on Key pill
        binding.pillKey.setOnClickListener {
            val keys = arrayOf("Am", "Bm", "Cm", "Dm", "Em", "Fm", "Gm", "C", "D", "E", "F", "G")
            AlertDialog.Builder(this)
                .setTitle("Parça Tonunu Seç")
                .setItems(keys) { _, which ->
                    currentKey = keys[which]
                    binding.pillKey.text = "$currentKey Ton"
                    audioEngine.setMusicalKey(currentKey)
                    persistCurrentTrackMetadata()
                }
                .show()
        }

        binding.btnAbLoop.setOnClickListener {
            binding.btnAbLoop.text = audioEngine.cycleAbLoop()
            val dur = audioEngine.durationMs().coerceAtLeast(1).toFloat()
            binding.waveformView.setAbLoop(
                audioEngine.loopA?.div(dur),
                audioEngine.loopB?.div(dur)
            )
        }

        binding.waveformView.onSeekListener = { frac ->
            val target = (audioEngine.durationMs() * frac).toInt()
            audioEngine.seekTo(target)
        }

        binding.pillVoiceNote.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 102)
                return@setOnClickListener
            }
            val (recording, info) = audioEngine.toggleVoiceNoteRecording()
            binding.pillVoiceNote.text = if (recording) "■ Kayıt" else getString(R.string.btn_note)
            Toast.makeText(this, info, Toast.LENGTH_SHORT).show()
            if (!recording) refreshVoiceNotes()
        }

        binding.btnScanLibrary.setOnClickListener { scanDeviceAudio() }
        binding.etLibrarySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                val filtered = if (q.isEmpty()) allTracks else allTracks.filter {
                    it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
                }
                trackAdapter.submitList(filtered)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun setupKaraokeDynamicToggle() {
        val toggleAction = View.OnClickListener {
            isKaraokeExpanded = !isKaraokeExpanded
            animateKaraokeAndWaveform(isKaraokeExpanded)
        }
        binding.btnToggleKaraoke.setOnClickListener(toggleAction)
        binding.tvKaraokeStatus.setOnClickListener(toggleAction)

        binding.btnPitch.setOnClickListener {
            val st = audioEngine.cyclePitch()
            binding.btnPitch.text = if (st > 0) "+$st st" else "$st st"
            Toast.makeText(this, "Karaoke Ton: ${binding.btnPitch.text}", Toast.LENGTH_SHORT).show()
        }

        binding.btnTempo.setOnClickListener {
            val spd = audioEngine.cycleTempo()
            binding.btnTempo.text = String.format("%.2gx", spd)
            Toast.makeText(this, "Karaoke Hız: ${binding.btnTempo.text}", Toast.LENGTH_SHORT).show()
        }

        binding.btnVocalSuppress.setOnClickListener {
            val next = !audioEngine.vocalSuppressEnabled
            audioEngine.applyKaraokeVocalCut(next)
            binding.btnVocalSuppress.setBackgroundResource(
                if (next) R.drawable.bg_pill_red else R.drawable.bg_pill
            )
            binding.btnVocalSuppress.setTextColor(
                ContextCompat.getColor(this, if (next) R.color.white else R.color.text_secondary)
            )
            binding.pillEq.text = "EQ: ${audioEngine.activeEqPreset}"
        }

        binding.waveformView.setExpandedMode(true)
    }

    private fun animateKaraokeAndWaveform(expandKaraoke: Boolean) {
        val kStart = binding.karaokeContainer.layoutParams.height
        val kEnd = dpToPx(if (expandKaraoke) 84 else 36)
        val wStart = binding.waveformView.layoutParams.height
        val wEnd = dpToPx(if (expandKaraoke) 34 else 82)

        binding.tvKaraokeStatus.text = getString(
            if (expandKaraoke) R.string.karaoke_open else R.string.karaoke_closed
        )
        binding.btnToggleKaraoke.text = getString(
            if (expandKaraoke) R.string.btn_close else R.string.btn_open
        )
        binding.btnVocalSuppress.visibility = if (expandKaraoke) View.VISIBLE else View.GONE
        binding.tvKaraokeActiveLine.visibility = if (expandKaraoke) View.VISIBLE else View.GONE
        binding.tvKaraokeNextLine.visibility = if (expandKaraoke) View.VISIBLE else View.GONE
        binding.waveformView.setExpandedMode(!expandKaraoke)

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                binding.karaokeContainer.layoutParams = binding.karaokeContainer.layoutParams.apply {
                    height = (kStart + (kEnd - kStart) * f).toInt()
                }
                binding.waveformView.layoutParams = binding.waveformView.layoutParams.apply {
                    height = (wStart + (wEnd - wStart) * f).toInt()
                }
                binding.karaokeContainer.requestLayout()
                binding.waveformView.requestLayout()
            }
            start()
        }
    }

    private fun setupStudioAiPanel() {
        binding.btnRunCloudAi.setOnClickListener {
            val apiKey = binding.etApiKey.text.toString().trim()
            val prompt = binding.etAiPrompt.text.toString().trim()
            prefs.edit().putString("gemini_api_key", apiKey).apply()

            if (prompt.isEmpty()) {
                Toast.makeText(this, "Lütfen bir istek yaz.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.tvAiOutput.text = "Bulut AI çalışıyor..."
            uiScope.launch {
                val res = StudioAiEngine.askCloudAi(apiKey, prompt)
                res.onSuccess { (usedModel, reply) ->
                    binding.tvAiModelBadge.text = usedModel
                    binding.tvAiOutput.text = reply
                }.onFailure { err ->
                    binding.tvAiOutput.text = "Hata: ${err.message}"
                }
            }
        }

        fun triggerLocal(mode: String) {
            val track = allTracks.getOrNull(currentTrackIndex)
            val result = StudioAiEngine.runLocalAi(
                mode,
                track?.title ?: "Zifiri Karanlık",
                currentBpm,
                currentKey
            )
            binding.tvAiOutput.text = result
            if (mode == "SOZ_20" || mode == "SOZ_TAM") {
                applyLyricsText(result, persist = true)
            }
        }

        binding.chipSoz20.setOnClickListener { triggerLocal("SOZ_20") }
        binding.chipSozTam.setOnClickListener { triggerLocal("SOZ_TAM") }
        binding.chipStilPrompt.setOnClickListener { triggerLocal("STIL") }
        binding.chipDuygusal.setOnClickListener { triggerLocal("DUYGUSAL") }
    }

    private fun setupVocalDspPanel() {
        fun refreshDsp() {
            dspState = VocalDspState(
                autoTuneEnabled = binding.cbDspAutotune.isChecked,
                autoTuneAmount = binding.sbDspAutotune.progress,
                compressorEnabled = binding.cbDspCompressor.isChecked,
                compressorAmount = binding.sbDspCompressor.progress,
                deEsserEnabled = binding.cbDspDeesser.isChecked,
                deEsserAmount = binding.sbDspDeesser.progress,
                reverbEnabled = binding.cbDspReverb.isChecked,
                reverbAmount = binding.sbDspReverb.progress
            )
            audioEngine.applyVocalDsp(dspState)
        }

        listOf(
            binding.cbDspAutotune,
            binding.cbDspCompressor,
            binding.cbDspDeesser,
            binding.cbDspReverb
        ).forEach { it.setOnCheckedChangeListener { _, _ -> refreshDsp() } }

        val sbListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) refreshDsp()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
        listOf(
            binding.sbDspAutotune,
            binding.sbDspCompressor,
            binding.sbDspDeesser,
            binding.sbDspReverb
        ).forEach { it.setOnSeekBarChangeListener(sbListener) }
    }

    private fun setupEqPanel() {
        val presets = listOf(
            binding.btnEqRap to "Rap",
            binding.btnEqFlat to "Flat",
            binding.btnEqVocal to "Vokal",
            binding.btnEqKaraoke to "Karaoke"
        )
        for ((view, name) in presets) {
            view.setOnClickListener {
                audioEngine.applyEqPreset(name)
                binding.pillEq.text = "EQ: $name"
                Toast.makeText(this, "EQ profili: $name", Toast.LENGTH_SHORT).show()
            }
        }
        buildEqBandSliders()
    }

    private fun buildEqBandSliders() {
        binding.eqBandsContainer.removeAllViews()
        val bands = audioEngine.getEqBandCount()
        val (minLvl, maxLvl) = audioEngine.getEqBandRange()
        val totalRange = (maxLvl - minLvl).coerceAtLeast(100)

        for (i in 0 until bands) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dpToPx(40)
                )
            }
            val label = TextView(this).apply {
                text = "${audioEngine.getEqBandFreqHz(i.toShort())} Hz"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(dpToPx(72), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val seek = SeekBar(this).apply {
                max = totalRange
                progress = totalRange / 2
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) audioEngine.setEqBandLevel(i.toShort(), (minLvl + p).toShort())
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }
            row.addView(label)
            row.addView(seek)
            binding.eqBandsContainer.addView(row)
        }
    }

    private fun setupLyricsPanel() {
        binding.btnAddPin.setOnClickListener {
            val pos = audioEngine.currentPositionMs().toLong()
            currentPins.add(TrackPin(pos, "İğne ${currentPins.size + 1}"))
            persistCurrentTrackMetadata()
            updatePinsUi()
        }

        binding.btnEditLyrics.setOnClickListener {
            val input = EditText(this).apply {
                setText(currentLyricsRaw)
                hint = "[00:05.00] Şarkı sözünü buraya yapıştır..."
                minLines = 5
            }
            AlertDialog.Builder(this)
                .setTitle("Karaoke Sözlerini Yapıştır")
                .setView(input)
                .setPositiveButton("Kaydet") { _, _ ->
                    applyLyricsText(input.text.toString(), persist = true)
                }
                .setNegativeButton("İptal", null)
                .show()
        }

        applyLyricsText(StudioAiEngine.runLocalAi("SOZ_20", "Demo Kayıt", 92, "Cm"), persist = false)
    }

    private fun setupNotesPanel() {
        binding.btnRefreshNotes.setOnClickListener { refreshVoiceNotes() }
    }

    private fun refreshVoiceNotes() {
        val notes = audioEngine.listVoiceNotes()
        noteAdapter.submitList(notes, audioEngine.playingNotePath)
        binding.tvNotesEmpty.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
        binding.tabNotes.text = "Notlar (${notes.size})"
    }

    private fun applyLyricsText(raw: String, persist: Boolean) {
        currentLyricsRaw = raw
        val dur = audioEngine.durationMs().toLong().coerceAtLeast(30_000L)
        currentLyrics = KaraokeEngine.parseLyrics(raw, dur)
        lyricAdapter.submitList(currentLyrics)
        if (currentLyrics.isNotEmpty()) {
            binding.tvKaraokeActiveLine.text = currentLyrics.first().text
            binding.tvKaraokeNextLine.text = currentLyrics.getOrNull(1)?.text.orEmpty()
        }
        if (persist) persistCurrentTrackMetadata()
    }

    private fun persistCurrentTrackMetadata() {
        val track = allTracks.getOrNull(currentTrackIndex) ?: return
        TrackStore.saveMetadata(
            prefs,
            track.id,
            TrackMetadata(currentBpm, currentKey, currentLyricsRaw, currentPins.toList())
        )
    }

    private fun updatePinsUi() {
        binding.tvPinBadge.text = "${currentPins.size} İğne"
        binding.pinsChipContainer.removeAllViews()

        val dur = audioEngine.durationMs().coerceAtLeast(1).toFloat()
        val fracs = FloatArray(currentPins.size) { i -> (currentPins[i].timeMs / dur).coerceIn(0f, 1f) }
        binding.waveformView.setPinFractions(fracs)

        if (currentPins.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "İğne eklemek için '+ İğne' düğmesine bas (uzun basınca silinir)"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 11f
            }
            binding.pinsChipContainer.addView(emptyTv)
            return
        }

        for (i in currentPins.indices) {
            val pin = currentPins[i]
            val chip = TextView(this).apply {
                text = "${pin.label} (${KaraokeEngine.formatTime(pin.timeMs)})"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_amber))
                textSize = 11f
                setBackgroundResource(R.drawable.bg_pill_amber)
                setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpToPx(6) }
                setOnClickListener { audioEngine.seekTo(pin.timeMs.toInt()) }
                setOnLongClickListener {
                    currentPins.removeAt(i)
                    persistCurrentTrackMetadata()
                    updatePinsUi()
                    Toast.makeText(this@MainActivity, "İğne silindi", Toast.LENGTH_SHORT).show()
                    true
                }
            }
            binding.pinsChipContainer.addView(chip)
        }
    }

    private fun startTrackAt(index: Int) {
        val track = allTracks.getOrNull(index) ?: return
        currentTrackIndex = index
        binding.tvTrackTitle.text = track.title
        binding.tvTrackArtist.text = track.artist

        // Parça bazlı kayıtlı metadata + kardeş .lrc dosyasını yükle
        val saved = TrackStore.loadMetadata(prefs, track.id)
        currentBpm = saved.bpm
        currentKey = saved.musicalKey
        currentPins.clear()
        currentPins.addAll(saved.pins)
        binding.pillBpm.text = "$currentBpm BPM"
        binding.pillKey.text = "$currentKey Ton"

        val autoLrc = if (saved.lyricsRaw.isNotBlank()) saved.lyricsRaw
        else TrackStore.tryReadSiblingLrc(track.filePath).orEmpty()
        if (autoLrc.isNotBlank()) {
            applyLyricsText(autoLrc, persist = false)
        }

        // Gerçek ses dalgası (önbellek varsa anında, yoksa arka planda MediaExtractor ile çıkar)
        val cachedWave = TrackStore.loadCachedWaveform(prefs, track.id)
        if (cachedWave != null) {
            binding.waveformView.setRealWaveform(cachedWave)
        } else {
            binding.waveformView.generateSeededWaveform(track.id)
            uiScope.launch {
                val realPeaks = WaveformExtractor.extractRealPeaks(this@MainActivity, track.uri)
                if (realPeaks != null) {
                    TrackStore.saveCachedWaveform(prefs, track.id, realPeaks)
                    if (allTracks.getOrNull(currentTrackIndex)?.id == track.id) {
                        binding.waveformView.setRealWaveform(realPeaks)
                    }
                }
            }
        }

        val art = audioEngine.loadSafeAlbumArt(track.uri)
        if (art != null) binding.ivAlbumArt.setImageBitmap(art)
        else binding.ivAlbumArt.setImageDrawable(null)

        audioEngine.playTrack(track, currentKey) { durMs ->
            binding.tvTimeTotal.text = KaraokeEngine.formatTime(durMs.toLong())
            binding.btnPlayPause.setImageResource(R.drawable.ic_pause)
            buildEqBandSliders()
            updatePinsUi()
        }

        val svc = Intent(this, AudioPlaybackService::class.java).apply {
            putExtra(AudioPlaybackService.EXTRA_TITLE, track.title)
            putExtra(AudioPlaybackService.EXTRA_ARTIST, track.artist)
        }
        ContextCompat.startForegroundService(this, svc)
    }

    private fun playNextTrack() {
        if (allTracks.isEmpty()) return
        startTrackAt((currentTrackIndex + 1) % allTracks.size)
    }

    private fun playPrevTrack() {
        if (allTracks.isEmpty()) return
        val prev = if (currentTrackIndex <= 0) allTracks.lastIndex else currentTrackIndex - 1
        startTrackAt(prev)
    }

    private fun updatePlaybackTick() {
        val dur = audioEngine.durationMs()
        val pos = audioEngine.currentPositionMs()
        if (dur > 0) {
            audioEngine.checkAbLoop()
            binding.tvTimeCurrent.text = KaraokeEngine.formatTime(pos.toLong())
            binding.tvTimeTotal.text = KaraokeEngine.formatTime(dur.toLong())
            binding.waveformView.setProgress(pos.toFloat() / dur.toFloat())

            val (rmsL, rmsR) = audioEngine.getLiveVuLevels()
            binding.vuMeterView.updateLevels(rmsL, rmsR)

            val activeIdx = KaraokeEngine.findActiveLineIndex(currentLyrics, pos.toLong())
            if (activeIdx in currentLyrics.indices) {
                lyricAdapter.setActiveIndex(activeIdx)
                binding.tvKaraokeActiveLine.text = currentLyrics[activeIdx].text
                binding.tvKaraokeNextLine.text = currentLyrics.getOrNull(activeIdx + 1)?.text.orEmpty()
            }
        } else {
            binding.vuMeterView.updateLevels(0f, 0f)
        }
    }

    private fun requestNeededPermissionsAndScan() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            scanDeviceAudio()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(perm), 101)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            scanDeviceAudio()
        }
    }

    @Suppress("DEPRECATION")
    private fun scanDeviceAudio() {
        allTracks.clear()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        runCatching {
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Bilinmeyen Parça"
                    val artist = cursor.getString(artistCol) ?: "Bilinmeyen Sanatçı"
                    val dur = cursor.getLong(durCol)
                    val path = if (dataCol >= 0) cursor.getString(dataCol) else null
                    if (dur >= 5_000L) {
                        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        allTracks.add(Track(id, title, artist, dur, uri, path))
                    }
                }
            }
        }
        trackAdapter.submitList(allTracks)
        binding.tvLibraryStatus.text = "${allTracks.size} parça bulundu (dahili + microSD)"
    }

    private fun loadSavedSettings() {
        binding.etApiKey.setText(prefs.getString("gemini_api_key", ""))
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(progressRunnable)
        audioEngine.releaseAll()
        stopService(Intent(this, AudioPlaybackService::class.java))
    }
}
