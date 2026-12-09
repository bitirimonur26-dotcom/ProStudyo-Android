package com.muphem.prostudyo.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.muphem.prostudyo.R
import com.muphem.prostudyo.audio.KaraokeEngine
import com.muphem.prostudyo.databinding.ItemLyricLineBinding
import com.muphem.prostudyo.databinding.ItemTrackBinding
import com.muphem.prostudyo.model.LyricLine
import com.muphem.prostudyo.model.Track

class TrackAdapter(
    private val onClick: (Track) -> Unit
) : RecyclerView.Adapter<TrackAdapter.VH>() {

    private val items = mutableListOf<Track>()

    fun submitList(newItems: List<Track>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.tvItemTitle.text = item.title
        holder.binding.tvItemArtist.text = item.artist
        holder.binding.tvItemDuration.text = KaraokeEngine.formatTime(item.durationMs)
        holder.itemView.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemTrackBinding) : RecyclerView.ViewHolder(binding.root)
}

class LyricAdapter(
    private val onLineClick: (LyricLine) -> Unit
) : RecyclerView.Adapter<LyricAdapter.VH>() {

    private val items = mutableListOf<LyricLine>()
    private var activeIndex = -1

    fun submitList(newItems: List<LyricLine>) {
        items.clear()
        items.addAll(newItems)
        activeIndex = -1
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        if (index == activeIndex) return
        val prev = activeIndex
        activeIndex = index
        if (prev in items.indices) notifyItemChanged(prev)
        if (activeIndex in items.indices) notifyItemChanged(activeIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemLyricLineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val line = items[position]
        val isActive = position == activeIndex
        val ctx = holder.itemView.context
        holder.binding.tvLyricTime.text = KaraokeEngine.formatTime(line.timeMs)
        holder.binding.tvLyricText.text = line.text
        holder.binding.tvLyricText.setTextColor(
            ContextCompat.getColor(ctx, if (isActive) R.color.text_primary else R.color.text_secondary)
        )
        holder.binding.tvLyricText.textSize = if (isActive) 14f else 13f
        holder.itemView.setBackgroundColor(
            ContextCompat.getColor(ctx, if (isActive) R.color.bg_elevated else android.R.color.transparent)
        )
        holder.itemView.setOnClickListener { onLineClick(line) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemLyricLineBinding) : RecyclerView.ViewHolder(binding.root)
}
