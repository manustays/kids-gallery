package org.fossify.gallery.activities

import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ActivityParentSettingsBinding
import org.fossify.gallery.databinding.ItemParentSettingBinding
import org.fossify.gallery.databinding.ItemParentSettingSectionBinding
import org.fossify.gallery.databinding.ItemParentSettingSwitchBinding
import org.fossify.gallery.dialogs.ReviewPicturesDialog
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.isWhitelisted
import org.fossify.gallery.extensions.pickNumber
import org.fossify.gallery.extensions.pickText
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.gallery.helpers.OnlinePicture
import org.fossify.gallery.helpers.OnlineTopics
import org.fossify.gallery.helpers.PixabayException
import org.fossify.gallery.helpers.ScreenTime
import org.fossify.gallery.helpers.TopicStore
import java.io.File
import java.util.Date

/**
 * Everything a parent can change. launchSettings() opens it after the phone's unlock; it closes
 * itself when left, so a child can never come back to it.
 */
class ParentSettingsActivity : SimpleActivity() {
    companion object {
        private const val MAX_SESSION_MINUTES = 180
        private const val MAX_GAP_HOURS = 23
        private const val MAX_COLUMNS = 10

        /** Set by a successful unlock. Lives only in this process, so a restored task stays closed. */
        var isUnlocked = false
    }

    override val isScreenTimed = false

    // Not here: the parent may be about to turn it off. It pins on the way back to the gallery.
    override val isPinnable = false

    private val binding by viewBinding(ActivityParentSettingsBinding::inflate)

    /** Bring one row up to date with the config; all run after every change. */
    private val rowUpdaters = mutableListOf<() -> Unit>()

    private val topics by lazy { OnlineTopics(this) }

    /** A dialog that may still be open when the parent leaves. */
    private var openDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isUnlocked) {
            finish()
            return
        }

        setContentView(binding.root)
        setupEdgeToEdge(
            padTopSystem = listOf(binding.parentSettingsAppbar),
            padBottomSystem = listOf(binding.parentSettingsScrollview)
        )
        setupMaterialScrollListener(binding.parentSettingsScrollview, binding.parentSettingsAppbar)
        addScreenTimeRows()
        addFolderRows()
        addTopicRows()
        addGridRows()
        addViewingRows()
        updateTextColors(binding.parentSettingsHolder)
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.parentSettingsAppbar, NavigationIcon.Arrow)
        updateRows()
    }

    override fun onPause() {
        super.onPause()
        // On the way out, not at the switch: Android may lock the phone when an app is unpinned.
        if (isFinishing && !config.isKioskEnabled) unpin()
    }

    override fun onStop() {
        super.onStop()
        openDialog?.dismiss()
        if (!isChangingConfigurations) {
            isUnlocked = false
            finish()
        }
    }

    private fun addScreenTimeRows() {
        addSection(R.string.kids_screen_time)
        addSwitch(
            title = R.string.kids_limit_enabled,
            get = { config.isTimeLimitEnabled },
            set = { config.isTimeLimitEnabled = it }
        )
        addRow(
            title = R.string.kids_time_left,
            value = ::timeLeftText,
            isShown = { config.isTimeLimitEnabled }
        ) {
            pickNumber(
                title = R.string.kids_time_left,
                values = (0..config.sessionMinutes).toList(),
                current = config.sessionMinutes,
                label = { getString(R.string.kids_minutes, it) }
            ) {
                config.refreshScreenTime()
                config.screenTimeState =
                    ScreenTime.setRemaining(config.screenTimeState, config.screenTimeLimits, it)
                updateRows()
            }
        }
        addNumber(
            title = R.string.kids_session_minutes,
            values = 1..MAX_SESSION_MINUTES,
            label = { getString(R.string.kids_minutes, it) },
            isShown = { config.isTimeLimitEnabled },
            get = { config.sessionMinutes },
            set = { config.sessionMinutes = it }
        )
        addSwitch(
            title = R.string.kids_two_sessions,
            isShown = { config.isTimeLimitEnabled },
            get = { config.hasTwoSessions },
            set = { config.hasTwoSessions = it }
        )
        addNumber(
            title = R.string.kids_gap_hours,
            values = 1..MAX_GAP_HOURS,
            isShown = { config.isTimeLimitEnabled && config.hasTwoSessions },
            get = { config.sessionGapHours },
            set = { config.sessionGapHours = it }
        )
    }

    private fun addFolderRows() {
        addSection(R.string.kids_folders)
        addRow(
            title = R.string.kids_choose_folders,
            value = {
                config.whitelistedFolders.map { File(it).name }.sorted().joinToString()
                    .ifEmpty { getString(R.string.kids_no_folders) }
            },
            onClick = ::chooseFolders
        )
    }

    private fun addTopicRows() {
        addSection(R.string.kids_topics)
        addRow(
            title = R.string.kids_topic_add,
            value = { getString(R.string.kids_topic_add_summary) },
            onClick = ::addTopic
        )
        addRow(
            title = R.string.kids_topic_list,
            value = {
                topics.topics().joinToString { it.name }.ifEmpty { getString(R.string.kids_topic_none) }
            },
            onClick = ::chooseTopic
        )
        addRow(
            title = R.string.kids_key,
            value = { getString(if (topics.key.isEmpty()) R.string.kids_key_hint else R.string.kids_key_set) },
            onClick = { askKey {} }
        )
    }

    private fun addGridRows() {
        addSection(R.string.kids_grid)
        addSwitch(
            title = R.string.kids_pinch,
            get = { config.allowPinchZoom },
            set = { config.allowPinchZoom = it }
        )
        addNumber(
            title = R.string.kids_folder_columns,
            values = 1..MAX_COLUMNS,
            get = { config.dirColumnCnt },
            set = { config.saveFolderColumns(it) }
        )
        addNumber(
            title = R.string.kids_photo_columns,
            values = 1..MAX_COLUMNS,
            get = { config.mediaColumnCnt },
            set = { config.savePhotoColumns(it) }
        )
    }

    private fun addViewingRows() {
        addSection(R.string.kids_viewing)
        addSwitch(
            title = R.string.kids_loop_videos,
            get = { config.loopVideos },
            set = { config.loopVideos = it }
        )
        addSwitch(
            title = R.string.kids_kiosk,
            summary = R.string.kids_kiosk_summary,
            get = { config.isKioskEnabled },
            set = { config.isKioskEnabled = it }
        )
    }

    private fun timeLeftText() = when (val status = config.refreshScreenTime()) {
        is ScreenTime.Status.Playing ->
            getString(R.string.kids_minutes, ScreenTime.minutesLeft(status.remainingMs))

        is ScreenTime.Status.WaitUntil ->
            getString(R.string.kids_next_play, DateFormat.getTimeFormat(this).format(Date(status.atMs)))

        ScreenTime.Status.DoneToday -> getString(R.string.kids_used_up)
    }

    private fun askKey(onSet: () -> Unit) = pickText(
        title = R.string.kids_key,
        hint = R.string.kids_key_hint,
        current = topics.key,
        problemWith = { null }
    ) {
        topics.key = it
        updateRows()
        if (it.isNotEmpty()) onSet()
    }

    private fun addTopic() {
        if (topics.key.isEmpty()) {
            askKey(::addTopic)
            return
        }

        pickText(
            title = R.string.kids_topic_add,
            hint = R.string.kids_topic_name,
            problemWith = { name ->
                when {
                    !TopicStore.isValidName(name) -> R.string.kids_topic_name_rules
                    topics.topics().any { it.name.equals(name, true) } -> R.string.kids_topic_exists
                    else -> null
                }
            }
        ) { reviewPictures(it, isNew = true, page = 1) }
    }

    private fun chooseTopic() {
        val folders = topics.topics()
        if (folders.isEmpty()) {
            addTopic()
            return
        }

        getAlertDialogBuilder()
            .setTitle(R.string.kids_topic_list)
            .setItems(folders.map { it.name }.toTypedArray()) { _, index -> changeTopic(folders[index]) }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .show()
    }

    private fun changeTopic(folder: File) {
        val actions = arrayOf(getString(R.string.kids_topic_refresh), getString(R.string.kids_topic_delete))
        getAlertDialogBuilder()
            .setTitle(folder.name)
            .setItems(actions) { _, index ->
                if (index == 0) {
                    reviewPictures(folder.name, isNew = false, page = config.topicPage(folder.name))
                } else {
                    confirmDelete(folder)
                }
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(folder: File) {
        getAlertDialogBuilder()
            .setMessage(getString(R.string.kids_topic_delete_confirm, folder.name))
            .setPositiveButton(R.string.kids_topic_delete) { _, _ ->
                ensureBackgroundThread {
                    topics.delete(folder)
                    onTopicsChanged()
                }
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .show()
    }

    /** Search, then let the parent untick pictures. Nothing is kept unless they tap Save. */
    private fun reviewPictures(topic: String, isNew: Boolean, page: Int) {
        val busy = showBusy(R.string.kids_searching)
        ensureBackgroundThread {
            val result = runCatching { topics.search(topic, page) }
            whenAlive {
                busy.dismiss()
                val batch = result.getOrNull()
                when {
                    batch == null -> toast(messageFor(result.exceptionOrNull()), Toast.LENGTH_LONG)
                    batch.pictures.isEmpty() -> toast(R.string.kids_search_empty)
                    else -> openDialog = ReviewPicturesDialog(
                        activity = this,
                        batch = batch,
                        onOther = { reviewPictures(topic, isNew, batch.nextPage) },
                        onSave = { savePictures(topic, isNew, it, batch.nextPage) }
                    ).dialog
                }
            }
        }
    }

    private fun messageFor(error: Throwable?) = when ((error as? PixabayException)?.problem) {
        PixabayException.Problem.WRONG_KEY -> R.string.kids_key_wrong
        PixabayException.Problem.BUSY -> R.string.kids_search_busy
        else -> R.string.kids_search_failed
    }

    /** Goes on after the parent leaves, unless there is something to ask: then nothing changes. */
    private fun savePictures(topic: String, isNew: Boolean, pictures: List<OnlinePicture>, nextPage: Int) {
        val busy = showBusy(R.string.kids_downloading)
        ensureBackgroundThread {
            val staged = topics.download(pictures)
            val count = staged.list().orEmpty().size
            val save = {
                val isSaved = topics.save(topic, staged, isNew, nextPage)
                val message = if (isSaved) {
                    getString(R.string.kids_topic_saved, topic, count)
                } else {
                    getString(R.string.kids_topic_not_saved)
                }
                applicationContext.toast(message, Toast.LENGTH_LONG)
                onTopicsChanged()
            }

            if (count == pictures.size) save()
            whenAlive(orElse = { staged.deleteRecursively() }) {
                busy.dismiss()
                when (count) {
                    pictures.size -> Unit
                    0 -> {
                        staged.deleteRecursively()
                        toast(R.string.kids_search_failed, Toast.LENGTH_LONG)
                    }

                    else -> openDialog = getAlertDialogBuilder()
                        .setMessage(getString(R.string.kids_topic_some_saved, count, pictures.size))
                        .setPositiveButton(R.string.kids_save) { _, _ -> ensureBackgroundThread { save() } }
                        .setNegativeButton(org.fossify.commons.R.string.cancel) { _, _ -> staged.deleteRecursively() }
                        .setCancelable(false)
                        .show()
                }
            }
        }
    }

    private fun showBusy(message: Int): AlertDialog = getAlertDialogBuilder()
        .setMessage(message)
        .setCancelable(false)
        .show()
        .also { openDialog = it }

    private fun onTopicsChanged() = whenAlive {
        MediaActivity.mMedia.clear()
        updateRows()
    }

    /** Run [action] on the main thread if this screen is still open, else [orElse]. */
    private fun whenAlive(orElse: () -> Unit = {}, action: () -> Unit) = runOnUiThread {
        if (isFinishing || isDestroyed) orElse() else action()
    }

    /** Tick the only folders the child may see. */
    private fun chooseFolders() = ensureBackgroundThread {
        val counts = MediaFetcher(applicationContext).getMediaFolderCounts() + topics.counts()
        // Keep ticked folders that are empty right now, so they can still be unticked.
        val folders = (counts.keys + config.whitelistedFolders)
            .distinctBy { it.lowercase() }
            .sortedBy { File(it).name.lowercase() }

        runOnUiThread {
            when {
                isFinishing || isDestroyed -> Unit
                folders.isEmpty() -> toast(org.fossify.commons.R.string.no_items_found)
                else -> showFolderPicker(folders, counts)
            }
        }
    }

    private fun showFolderPicker(folders: List<String>, counts: Map<String, Int>) {
        val checked = folders.map { it.isWhitelisted(config.whitelistedFolders) }.toBooleanArray()
        val labels = folders.map {
            val path = when {
                topics.isTopic(it) -> getString(R.string.kids_topic_folder)
                else -> it.removePrefix(config.internalStoragePath)
            }
            getString(R.string.kids_folder_label, File(it).name, counts[it] ?: 0, path)
        }

        getAlertDialogBuilder()
            .setTitle(R.string.kids_choose_folders)
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, index, isChecked ->
                checked[index] = isChecked
            }
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ ->
                config.whitelistedFolders = folders.filterIndexed { index, _ -> checked[index] }.toSet()
                MediaActivity.mMedia.clear()
                updateRows()
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .show()
    }

    private fun updateRows() = rowUpdaters.forEach { it() }

    private fun addSection(title: Int) {
        ItemParentSettingSectionBinding.inflate(layoutInflater, binding.parentSettingsHolder, true).root.apply {
            setText(title)
            rowUpdaters += { setTextColor(getProperPrimaryColor()) }
        }
    }

    private fun addSwitch(
        title: Int,
        summary: Int? = null,
        isShown: () -> Boolean = { true },
        get: () -> Boolean,
        set: (Boolean) -> Unit
    ) {
        ItemParentSettingSwitchBinding.inflate(layoutInflater, binding.parentSettingsHolder, true).apply {
            settingSwitch.setText(title)
            settingSwitchSummary.isVisible = summary != null
            summary?.let(settingSwitchSummary::setText)
            root.setOnClickListener {
                set(!get())
                updateRows()
            }
            rowUpdaters += {
                settingSwitch.isChecked = get()
                root.isVisible = isShown()
            }
        }
    }

    private fun addRow(
        title: Int,
        value: () -> String,
        isShown: () -> Boolean = { true },
        onClick: () -> Unit
    ) {
        ItemParentSettingBinding.inflate(layoutInflater, binding.parentSettingsHolder, true).apply {
            settingLabel.setText(title)
            root.setOnClickListener { onClick() }
            rowUpdaters += {
                settingValue.text = value()
                root.isVisible = isShown()
            }
        }
    }

    private fun addNumber(
        title: Int,
        values: IntRange,
        label: (Int) -> String = Int::toString,
        isShown: () -> Boolean = { true },
        get: () -> Int,
        set: (Int) -> Unit
    ) = addRow(title, { label(get()) }, isShown) {
        pickNumber(title, values.toList(), get(), label) {
            set(it)
            updateRows()
        }
    }
}
