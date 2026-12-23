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

class AppGridAdapter(
    private val iconEngine: MonochromeIconEngine,
    private var showLabels: Boolean,
    private var compactIconSize: Boolean,
    private val onAppClick: (AppEntry, View) -> Unit,
    private val onAppLongClick: (AppEntry) -> Unit
) : ListAdapter<AppEntry, AppGridAdapter.AppViewHolder>(DIFF_CALLBACK) {

    fun updateStyle(showLabels: Boolean, compactIconSize: Boolean) {
        if (this.showLabels == showLabels && this.compactIconSize == compactIconSize) return
        this.showLabels = showLabels
        this.compactIconSize = compactIconSize
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_tile, parent, false)
        return AppViewHolder(view)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivAppIcon)
        private val tvLabel: TextView = itemView.findViewById(R.id.tvAppLabel)

        fun bind(entry: AppEntry) {
            val density = itemView.resources.displayMetrics.density
            val targetPx = ((if (compactIconSize) 48f else 54f) * density).toInt()
            if (ivIcon.layoutParams.width != targetPx) {
                ivIcon.layoutParams = ivIcon.layoutParams.apply {
                    width = targetPx
                    height = targetPx
                }
            }

            tvLabel.visibility = if (showLabels) View.VISIBLE else View.GONE
            if (showLabels) tvLabel.text = entry.label
            itemView.contentDescription = entry.label

            val bindKey = entry.cacheKey
            ivIcon.tag = bindKey

            val cached = iconEngine.getCached(entry)
            if (cached != null) {
                ivIcon.setImageBitmap(cached)
            } else {
                ivIcon.setImageBitmap(iconEngine.placeholderBitmap)
                iconEngine.loadAsync(entry) { bitmap ->
                    if (ivIcon.tag == bindKey) {
                        ivIcon.setImageBitmap(bitmap)
                    }
                }
            }

            itemView.setOnClickListener { onAppClick(entry, it) }
            itemView.setOnLongClickListener {
                onAppLongClick(entry)
                true
            }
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
