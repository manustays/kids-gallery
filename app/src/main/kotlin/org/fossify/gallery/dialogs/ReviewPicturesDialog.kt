package org.fossify.gallery.dialogs

import android.app.Activity
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogReviewPicturesBinding
import org.fossify.gallery.databinding.ItemReviewPictureBinding
import org.fossify.gallery.helpers.OnlinePicture
import org.fossify.gallery.helpers.ReviewBatch

/**
 * The parent's look at pictures from the internet before a child sees them. All start ticked, so
 * Save stays off until every one of them has been on screen.
 */
class ReviewPicturesDialog(
    private val activity: Activity,
    private val batch: ReviewBatch,
    private val onOther: () -> Unit,
    private val onSave: (List<OnlinePicture>) -> Unit
) {
    private companion object {
        const val UNTICKED_ALPHA = 0.25f
        const val DISABLED_ALPHA = 0.4f
    }

    private val binding = DialogReviewPicturesBinding.inflate(activity.layoutInflater)
    private val ticked = batch.pictures.indices.toMutableSet()
    private val seen = mutableSetOf<Int>()

    val dialog: AlertDialog = activity.getAlertDialogBuilder()
        .setTitle(R.string.kids_review_title)
        .setView(binding.root)
        .setPositiveButton(R.string.kids_save) { _, _ ->
            onSave(ticked.sorted().map { batch.pictures[it].first })
        }
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .setNeutralButton(R.string.kids_other_pictures) { _, _ -> onOther() }
        .create()

    init {
        binding.reviewHint.setTextColor(activity.getProperTextColor())
        binding.reviewGrid.adapter = PictureAdapter()
        binding.reviewGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            // also called after the first layout
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateSave()
        })
        dialog.setOnShowListener { updateSave() }
        dialog.show()
    }

    private fun updateSave() {
        val isAllSeen = seen.size == batch.pictures.size && !binding.reviewGrid.canScrollVertically(1)
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        // once on, scrolling back up doesn't turn it off
        if (isAllSeen) save.tag = true
        save.isEnabled = save.tag == true && ticked.isNotEmpty()
        // the theme gives buttons one color, on or off
        save.alpha = if (save.isEnabled) 1f else DISABLED_ALPHA
    }

    private class PictureHolder(val binding: ItemReviewPictureBinding) : RecyclerView.ViewHolder(binding.root)

    private inner class PictureAdapter : RecyclerView.Adapter<PictureHolder>() {
        override fun getItemCount() = batch.pictures.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PictureHolder {
            val item = ItemReviewPictureBinding.inflate(activity.layoutInflater, parent, false)
            item.reviewCheck.background.applyColorFilter(activity.getProperPrimaryColor())
            return PictureHolder(item)
        }

        override fun onBindViewHolder(holder: PictureHolder, position: Int) {
            Glide.with(activity).load(batch.pictures[position].second).centerCrop().into(holder.binding.reviewPicture)
            holder.binding.root.contentDescription = activity.getString(R.string.kids_review_picture, position + 1)
            holder.binding.root.setOnClickListener {
                if (!ticked.remove(position)) ticked += position
                showTick(holder, position)
                updateSave()
            }
            showTick(holder, position)
        }

        override fun onViewAttachedToWindow(holder: PictureHolder) {
            seen += holder.bindingAdapterPosition
        }

        private fun showTick(holder: PictureHolder, position: Int) = with(holder.binding) {
            val isTicked = position in ticked
            reviewCheck.isVisible = isTicked
            reviewPicture.alpha = if (isTicked) 1f else UNTICKED_ALPHA
            val state = if (isTicked) R.string.kids_review_ticked else R.string.kids_review_unticked
            ViewCompat.setStateDescription(root, activity.getString(state))
        }
    }
}
