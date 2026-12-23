package com.monochrome.launcher.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.monochrome.launcher.R
import com.monochrome.launcher.icons.MonochromeIconEngine
import com.monochrome.launcher.model.AppEntry

class HiddenAppsAdapter(
    private val iconEngine: MonochromeIconEngine,
    private val onOpenClick: (AppEntry, View) -> Unit,
    private val onUnhideClick: (AppEntry) -> Unit
) : ListAdapter<AppEntry, HiddenAppsAdapter.HiddenViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HiddenViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_hidden_app, parent, false)
        return HiddenViewHolder(view)
    }

    override fun onBindViewHolder(holder: HiddenViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class HiddenViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivHiddenIcon)
        private val tvName: TextView = itemView.findViewById(R.id.tvHiddenName)
        private val btnUnhide: TextView = itemView.findViewById(R.id.btnUnhide)

        fun bind(entry: AppEntry) {
            tvName.text = entry.label
            val key = entry.cacheKey
            ivIcon.tag = key

            val cached = iconEngine.getCached(entry)
            if (cached != null) {
                ivIcon.setImageBitmap(cached)
            } else {
                ivIcon.setImageBitmap(iconEngine.placeholderBitmap)
                iconEngine.loadAsync(entry) { bitmap ->
                    if (ivIcon.tag == key) ivIcon.setImageBitmap(bitmap)
                }
            }

            itemView.setOnClickListener { onOpenClick(entry, it) }
            btnUnhide.setOnClickListener { onUnhideClick(entry) }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AppEntry>() {
            override fun areItemsTheSame(oldItem: AppEntry, newItem: AppEntry): Boolean =
                oldItem.componentKey == newItem.componentKey && oldItem.userHandle == newItem.userHandle

            override fun areContentsTheSame(oldItem: AppEntry, newItem: AppEntry): Boolean =
                oldItem == newItem
        }
    }
}
