package com.niimbot.printagent.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.PosProductVideo
import com.niimbot.printagent.pos.PosVideoRules
import com.niimbot.printagent.pos.PosVideoUpload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A video tile: one already on the POS, or one prepared on this phone and waiting to upload. */
sealed interface ProductVideoItem {
    val stableKey: String
    val durationMs: Long?

    data class Existing(val video: PosProductVideo) : ProductVideoItem {
        override val stableKey: String get() = "existing:${video.id ?: video.playReference}"
        override val durationMs: Long? get() = video.durationMs
    }

    data class Pending(val localId: Long, val upload: PosVideoUpload, val thumbnail: Bitmap?) : ProductVideoItem {
        override val stableKey: String get() = "pending:$localId"
        override val durationMs: Long get() = upload.durationMs
    }
}

/**
 * Horizontal list of product video tiles. Existing videos load their poster image through
 * [loadThumbnail]; tapping a tile calls [onPlay]. [onRemove] shows a remove button when set.
 */
class ProductVideoAdapter(
    private val scope: CoroutineScope,
    private val loadThumbnail: suspend (String) -> Bitmap?,
    private val onPlay: (ProductVideoItem) -> Unit,
    private val onRemove: ((ProductVideoItem) -> Unit)? = null
) : RecyclerView.Adapter<ProductVideoAdapter.VideoViewHolder>() {
    private var items: List<ProductVideoItem> = emptyList()

    fun submitList(videos: List<ProductVideoItem>) {
        items = videos
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder =
        VideoViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_product_video, parent, false))

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) = holder.bind(items[position], position)

    override fun onViewRecycled(holder: VideoViewHolder) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size

    inner class VideoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.iv_product_video_thumbnail)
        private val duration: TextView = view.findViewById(R.id.tv_product_video_duration)
        private val badge: TextView = view.findViewById(R.id.tv_product_video_badge)
        private val remove: View = view.findViewById(R.id.btn_product_video_remove)
        private var thumbnailJob: Job? = null
        private var boundKey: String? = null

        fun bind(item: ProductVideoItem, position: Int) {
            boundKey = item.stableKey
            itemView.contentDescription = itemView.context.getString(R.string.product_video_item_description, position + 1)
            itemView.setOnClickListener { onPlay(item) }
            badge.visibility = if (item is ProductVideoItem.Pending) View.VISIBLE else View.GONE
            val durationMs = item.durationMs
            if (durationMs != null && durationMs > 0) {
                duration.text = PosVideoRules.formatDuration(durationMs)
                duration.visibility = View.VISIBLE
            } else {
                duration.visibility = View.GONE
            }
            if (onRemove != null) {
                remove.visibility = View.VISIBLE
                remove.setOnClickListener { onRemove.invoke(item) }
            } else {
                remove.visibility = View.GONE
            }
            bindThumbnail(item)
        }

        fun recycle() {
            thumbnailJob?.cancel()
            thumbnailJob = null
            boundKey = null
            showPlaceholder()
        }

        private fun bindThumbnail(item: ProductVideoItem) {
            thumbnailJob?.cancel()
            showPlaceholder()
            when (item) {
                is ProductVideoItem.Pending -> item.thumbnail?.let(::showThumbnail)
                is ProductVideoItem.Existing -> {
                    val reference = item.video.thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return
                    val key = item.stableKey
                    thumbnailJob = scope.launch {
                        val bitmap = loadThumbnail(reference)
                        if (boundKey == key && bitmap != null) showThumbnail(bitmap)
                    }
                }
            }
        }

        private fun showThumbnail(bitmap: Bitmap) {
            thumbnail.setPadding(0, 0, 0, 0)
            thumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
            thumbnail.imageTintList = null
            thumbnail.setImageBitmap(bitmap)
        }

        private fun showPlaceholder() {
            val padding = (32 * itemView.resources.displayMetrics.density).toInt()
            thumbnail.setPadding(padding, padding, padding, padding)
            thumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
            thumbnail.imageTintList = android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(itemView.context, R.color.text_secondary)
            )
            thumbnail.setImageResource(R.drawable.ic_videocam)
        }
    }
}
