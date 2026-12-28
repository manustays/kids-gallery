package org.fossify.gallery.activities

import android.app.ActivityManager
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore.Images
import android.provider.MediaStore.Video
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isInvisible
import androidx.lifecycle.Lifecycle
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isPiePlus
import org.fossify.gallery.R
import org.fossify.gallery.dialogs.StoragePermissionRequiredDialog
import org.fossify.gallery.extensions.addPathToDB
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.parentAuth
import org.fossify.gallery.extensions.updateDirectoryPath
import org.fossify.gallery.helpers.ScreenTime
import org.fossify.gallery.helpers.getPermissionToRequest
import org.fossify.gallery.helpers.getPermissionsToRequest

open class SimpleActivity : BaseSimpleActivity() {
    companion object {
        private const val NAMESPACE = "org.fossify.gallery"
        private const val TICK_MS = 1_000L
        private const val BADGE_SHOW_MS = 2_500L
        private const val BADGE_POP_MS = 450L

        /** Our screens now on show; 0 means the app left the screen. */
        private var startedScreens = 0

        /** Ask to pin once per visit, so declining doesn't bring Android's dialog back on every screen. */
        private var wasPinAsked = false
    }

    private var dialog: AlertDialog? = null
    private var isCreating = false
    private var isAskingParent = false

    /** Whether time on this screen counts as viewing, and running out of time closes it. */
    protected open val isScreenTimed = true
    protected open val isPinnable = true
    private val tickHandler = Handler(Looper.getMainLooper())

    /** elapsedRealtime up to which viewing is counted, or null while the clock is stopped. */
    private var countedUntil: Long? = null

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            if (uri != null) {
                val path = getRealPathFromURI(uri)
                if (path != null) {
                    updateDirectoryPath(path.getParentPath())
                    addPathToDB(path)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        isCreating = true
        super.onCreate(savedInstanceState)
        isCreating = false
    }

    /**
     * commons warns about a "fake version" in onCreate unless the package starts with org.fossify.
     * This is an honest fork under its own ID, so show commons the code's namespace just there.
     */
    override fun getPackageName(): String {
        return if (isCreating) NAMESPACE else super.getPackageName()
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_name)

    override fun getRepositoryName() = "Gallery"

    /** Run [onSuccess] only after the phone's own unlock. One prompt at a time. */
    fun askParent(subtitle: Int, onSuccess: () -> Unit) {
        if (isAskingParent) return
        isAskingParent = true
        stopClock()
        parentAuth(
            subtitle = subtitle,
            onEnd = {
                isAskingParent = false
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startClock()
            },
            onSuccess = onSuccess
        )
    }

    override fun onResume() {
        super.onResume()
        if (!isAskingParent) startClock()
        pinIfWanted()
    }

    override fun onStart() {
        super.onStart()
        startedScreens++
    }

    override fun onStop() {
        super.onStop()
        startedScreens--
        if (startedScreens == 0 && !isChangingConfigurations) wasPinAsked = false
    }

    private fun isPinned(): Boolean {
        val state = getSystemService(ActivityManager::class.java).lockTaskModeState
        return state != ActivityManager.LOCK_TASK_MODE_NONE
    }

    /** Kiosk mode: Android's screen pinning. Waits for media access, whose prompt needs the parent anyway. */
    private fun pinIfWanted() {
        val isReady = isPinnable && config.isKioskEnabled && hasPermission(getPermissionToRequest())
        if (isReady && !wasPinAsked && !isPinned()) {
            wasPinAsked = true
            startLockTask()
        }
    }

    protected fun unpin() {
        if (!isPinned()) return
        try {
            stopLockTask()
        } catch (_: SecurityException) {
            // Pinned by hand from Recents, so Android lets only the person undo it.
        }
    }

    override fun onPause() {
        super.onPause()
        stopClock()
    }

    private fun startClock() {
        if (!isScreenTimed) return
        countedUntil = SystemClock.elapsedRealtime()
        tick()
    }

    /** Count the last partial second and stop. */
    private fun stopClock() {
        tickHandler.removeCallbacksAndMessages(null)
        countTime()
        countedUntil = null
    }

    // ponytail: saves every second, so killing the app wins back a second at most. It is a small
    // file; keep the pending time in memory and save less often if it ever shows up in a profile.
    private fun countTime(): ScreenTime.Status? {
        val since = countedUntil ?: return null
        val now = SystemClock.elapsedRealtime()
        countedUntil = now
        return config.refreshScreenTime(now - since)
    }

    private fun tick() {
        tickHandler.removeCallbacksAndMessages(null)
        val status = countTime() ?: return
        // Hide photos before the first frame too, so opening the app after time is up shows none.
        findViewById<View>(android.R.id.content).isInvisible = status !is ScreenTime.Status.Playing
        if (status is ScreenTime.Status.Playing) {
            showBadgeIfDue(status.remainingMs)
            tickHandler.postDelayed(::tick, TICK_MS)
        } else {
            showTimeUp()
        }
    }

    /**
     * Go back to the main screen, which closes a viewer or a playing video, and cover it. Not with
     * CLEAR_TASK: Android refuses that while the app is pinned.
     */
    private fun showTimeUp() {
        val screen = if (this is MainActivity) TimeUpActivity::class.java else MainActivity::class.java
        val flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(Intent(this, screen).addFlags(flags))
    }

    /** Pop up 3, 2, 1 in the middle of the screen as the last minutes begin. */
    private fun showBadgeIfDue(remainingMs: Long) {
        val state = config.screenTimeState
        val minute = ScreenTime.badgeDue(state, remainingMs) ?: return
        config.screenTimeState = state.copy(lastBadge = minute)

        val content = findViewById<ViewGroup>(android.R.id.content)
        val badge = layoutInflater.inflate(R.layout.view_kids_badge, content, false) as TextView
        badge.text = minute.toString()
        badge.contentDescription = getString(R.string.kids_minutes_left, minute)
        content.addView(badge)
        badge.scaleX = 0f
        badge.scaleY = 0f
        badge.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator()).setDuration(BADGE_POP_MS).start()
        badge.postDelayed({ content.removeView(badge) }, BADGE_SHOW_MS)
    }

    protected fun checkNotchSupport() {
        if (isPiePlus()) {
            val cutoutMode = when {
                config.showNotch -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }

            window.attributes.layoutInDisplayCutoutMode = cutoutMode
            if (config.showNotch) {
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
        }
    }

    protected fun registerFileUpdateListener() {
        try {
            contentResolver.registerContentObserver(Images.Media.EXTERNAL_CONTENT_URI, true, observer)
            contentResolver.registerContentObserver(Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        } catch (ignored: Exception) {
        }
    }

    protected fun unregisterFileUpdateListener() {
        try {
            contentResolver.unregisterContentObserver(observer)
        } catch (ignored: Exception) {
        }
    }

    protected fun showAddIncludedFolderDialog(callback: () -> Unit) {
        FilePickerDialog(this, config.lastFilepickerPath, false, config.shouldShowHidden, false, true) {
            config.lastFilepickerPath = it
            config.addIncludedFolder(it)
            callback()
            ensureBackgroundThread {
                scanPathRecursively(it)
            }
        }
    }

    protected fun requestMediaPermissions(enableRationale: Boolean = false, onGranted: () -> Unit) {
        when {
            hasAllPermissions(getPermissionsToRequest()) -> onGranted()
            config.showPermissionRationale -> {
                if (enableRationale) {
                    showPermissionRationale()
                } else {
                    onPermissionDenied()
                }
            }

            else -> {
                handlePartialMediaPermissions(getPermissionsToRequest(), force = true) { granted ->
                    if (granted) {
                        onGranted()
                    } else {
                        config.showPermissionRationale = true
                        showPermissionRationale()
                    }
                }
            }
        }
    }

    private fun showPermissionRationale() {
        dialog?.dismiss()
        StoragePermissionRequiredDialog(
            activity = this,
            onOkay = ::openDeviceSettings,
            onCancel = ::onPermissionDenied
        ) { dialog ->
            this.dialog = dialog
        }
    }

    private fun onPermissionDenied() {
        toast(org.fossify.commons.R.string.no_storage_permissions)
        finish()
    }
}
