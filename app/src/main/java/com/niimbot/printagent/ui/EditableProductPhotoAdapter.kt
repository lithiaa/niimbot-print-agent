package com.niimbot.printagent.ui

import android.graphics.Bitmap
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.PosPhotoUpload
import com.niimbot.printagent.pos.PosProductPhoto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface EditableProductPhoto {
    val stableKey: String

    data class Existing(val photo: PosProductPhoto) : EditableProductPhoto {
        override val stableKey: String = "existing:${photo.id ?: photo.downloadReference}"
    }

    /** Only photos the POS can address by id (or new uploads) can be chosen as the primary photo. */
    val canBePrimary: Boolean
        get() = this !is Existing || photo.id != null

    data class Pending(
        val localId: Long,
        val upload: PosPhotoUpload,
        val preview: Bitmap,
        /** Id of the stored photo this edited version takes the place of, or null for a new photo. */
        val replacesPhotoId: Long? = null
    ) : EditableProductPhoto {
        override val stableKey: String = "pending:$localId"
    }
}

class EditableProductPhotoAdapter(
    private val scope: CoroutineScope,
    private val loadPhoto: suspend (String) -> Bitmap?,
    private val onRemove: (EditableProductPhoto) -> Unit,
    /** When set, each photo gets a star button that makes it the primary photo. */
    private val onSetPrimary: ((EditableProductPhoto) -> Unit)? = null,
    /** When set, each photo gets a pencil button that opens the photo editor. */
    private val onEdit: ((EditableProductPhoto) -> Unit)? = null
) : RecyclerView.Adapter<EditableProductPhotoAdapter.PhotoViewHolder>() {
    private var photos: List<EditableProductPhoto> = emptyList()
    private var primaryKey: String? = null
    private val cache = object : LruCache<String, Bitmap>(PHOTO_CACHE_SIZE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    init {
        setHasStableIds(true)
    }

    /**
     * Shows [items]. [primaryKey] is the [EditableProductPhoto.stableKey] of the primary photo;
     * when null, an existing photo flagged as primary by the POS is marked instead.
     */
    fun submitList(items: List<EditableProductPhoto>, primaryKey: String? = null) {
        photos = items.toList()
        this.primaryKey = primaryKey
        notifyDataSetChanged()
    }

    private fun isPrimary(item: EditableProductPhoto): Boolean = when {
        primaryKey != null -> item.stableKey == primaryKey
        item is EditableProductPhoto.Existing -> item.photo.isPrimary
        else -> false
    }

    override fun getItemId(position: Int): Long = photos[position].stableKey.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_editable_product_photo, parent, false)
        return PhotoViewHolder(view)
    }

    override fun onBindViewHolder(holder: PhotoViewHolder, position: Int) {
        holder.bind(photos[position], position)
    }

    override fun onViewRecycled(holder: PhotoViewHolder) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = photos.size

    inner class PhotoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val image: ImageView = view.findViewById(R.id.iv_editable_product_photo)
        private val progress: ProgressBar = view.findViewById(R.id.progress_editable_product_photo)
        private val badge: TextView = view.findViewById(R.id.tv_editable_product_photo_badge)
        private val remove: View = view.findViewById(R.id.btn_editable_product_photo_remove)
        private val primaryButton: ImageButton = view.findViewById(R.id.btn_editable_product_photo_primary)
        private val editButton: View = view.findViewById(R.id.btn_editable_product_photo_edit)
        private var loadJob: Job? = null
        private var boundKey: String? = null

        fun bind(item: EditableProductPhoto, position: Int) {
            loadJob?.cancel()
            boundKey = item.stableKey
            showPlaceholder()
            image.contentDescription = itemView.context.getString(
                R.string.product_photo_item_description,
                position + 1
            )
            remove.setOnClickListener {
                val currentPosition = adapterPosition
                if (currentPosition != RecyclerView.NO_POSITION) onRemove(photos[currentPosition])
            }
            val primary = isPrimary(item)
            bindPrimaryButton(item, primary)
            bindEditButton(item)
            when (item) {
                is EditableProductPhoto.Pending -> {
                    // Where photos have a star button, the filled star already marks the primary one.
                    badge.setText(
                        when {
                            item.replacesPhotoId != null -> R.string.product_photo_edited
                            primary && onSetPrimary == null -> R.string.product_photo_primary_pending
                            else -> R.string.product_photo_pending
                        }
                    )
                    badge.visibility = View.VISIBLE
                    showPhoto(item.preview)
                }
                is EditableProductPhoto.Existing -> {
                    badge.setText(R.string.product_photo_primary)
                    badge.visibility = if (primary) View.VISIBLE else View.GONE
                    val reference = item.photo.downloadReference ?: return
                    cache.get(reference)?.let(::showPhoto) ?: loadExisting(item, reference)
                }
            }
        }

        private fun bindPrimaryButton(item: EditableProductPhoto, primary: Boolean) {
            val onSetPrimary = onSetPrimary
            if (onSetPrimary == null || !item.canBePrimary) {
                primaryButton.visibility = View.GONE
                primaryButton.setOnClickListener(null)
                return
            }
            primaryButton.visibility = View.VISIBLE
            primaryButton.setImageResource(if (primary) R.drawable.ic_star else R.drawable.ic_star_outline)
            primaryButton.contentDescription = itemView.context.getString(
                if (primary) R.string.product_photo_is_primary else R.string.product_photo_make_primary
            )
            primaryButton.isEnabled = !primary
            primaryButton.setOnClickListener {
                val currentPosition = adapterPosition
                if (currentPosition != RecyclerView.NO_POSITION) onSetPrimary(photos[currentPosition])
            }
        }

        /** The old single-photo field has no id, so an edited version could not replace it safely. */
        private fun bindEditButton(item: EditableProductPhoto) {
            val onEdit = onEdit
            val editable = onEdit != null && (item !is EditableProductPhoto.Existing || item.photo.id != null)
            editButton.visibility = if (editable) View.VISIBLE else View.GONE
            editButton.setOnClickListener {
                val currentPosition = adapterPosition
                if (currentPosition != RecyclerView.NO_POSITION) onEdit?.invoke(photos[currentPosition])
            }
        }

        fun recycle() {
            loadJob?.cancel()
            loadJob = null
            boundKey = null
            remove.setOnClickListener(null)
            primaryButton.setOnClickListener(null)
            editButton.setOnClickListener(null)
            showPlaceholder()
        }

        private fun loadExisting(item: EditableProductPhoto.Existing, reference: String) {
            progress.visibility = View.VISIBLE
            loadJob = scope.launch {
                val bitmap = loadPhoto(reference)
                if (boundKey != item.stableKey || bitmap == null) {
                    progress.visibility = View.GONE
                    return@launch
                }
                cache.put(reference, bitmap)
                showPhoto(bitmap)
            }
        }

        private fun showPhoto(bitmap: Bitmap) {
            image.setPadding(0, 0, 0, 0)
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.setImageBitmap(bitmap)
            progress.visibility = View.GONE
        }

        private fun showPlaceholder() {
            val padding = (28 * itemView.resources.displayMetrics.density).toInt()
            image.setPadding(padding, padding, padding, padding)
            image.scaleType = ImageView.ScaleType.CENTER_INSIDE
            image.setImageResource(R.drawable.ic_photo_placeholder)
            progress.visibility = View.GONE
        }
    }

    private companion object {
        const val PHOTO_CACHE_SIZE_KB = 12 * 1024
    }
}
