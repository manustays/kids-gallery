package org.fossify.gallery.activities

import android.os.Bundle
import android.text.format.DateFormat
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
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.isWhitelisted
import org.fossify.gallery.extensions.pickNumber
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.gallery.helpers.ScreenTime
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

    /** Tick the only folders the child may see. */
    private fun chooseFolders() = ensureBackgroundThread {
        val counts = MediaFetcher(applicationContext).getMediaFolderCounts()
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
            val path = it.removePrefix(config.internalStoragePath)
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
