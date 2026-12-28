package org.fossify.gallery.activities

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import androidx.core.view.WindowCompat
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.viewBinding
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ActivityTimeUpBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.pickNumber
import org.fossify.gallery.helpers.ScreenTime
import java.util.Date

/** "Time is up!" It covers the gallery until time opens again; only a parent can add more. */
class TimeUpActivity : SimpleActivity() {
    companion object {
        private const val CHECK_EVERY_MS = 1_000L
        private const val PAGE = "file:///android_asset/timeup.html"
        private val BONUS_MINUTES = (5..60 step 5).toList()
    }

    override val isScreenTimed = false

    private val binding by viewBinding(ActivityTimeUpBinding::inflate)
    private val checkHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(
            padTopSystem = listOf(binding.timeUpHolder),
            padBottomSystem = listOf(binding.timeUpHolder)
        )
        // The page is bundled and the app has no internet permission; the script only animates it.
        binding.timeUpPage.settings.javaScriptEnabled = true
        binding.timeUpPage.settings.allowFileAccess = false
        binding.timeUpPage.settings.allowContentAccess = false
        binding.timeUpPage.loadUrl(PAGE)
        binding.timeUpAdd.setOnClickListener { addTime() }
    }

    override fun onResume() {
        super.onResume()
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        checkTime()
    }

    override fun onPause() {
        super.onPause()
        checkHandler.removeCallbacksAndMessages(null)
    }

    // Back would only return to a gallery that sends the child straight here again.
    override fun onBackPressedCompat() = true

    /** Close as soon as time opens again: the next session, a new day, or a parent's change. */
    private fun checkTime() {
        checkHandler.removeCallbacksAndMessages(null)
        when (val status = config.refreshScreenTime()) {
            is ScreenTime.Status.Playing -> return finish()
            is ScreenTime.Status.WaitUntil -> {
                val time = DateFormat.getTimeFormat(this).format(Date(status.atMs))
                binding.timeUpWait.text = getString(R.string.kids_next_play, time)
                binding.timeUpWait.beVisibleIf(true)
            }

            ScreenTime.Status.DoneToday -> binding.timeUpWait.beVisibleIf(false)
        }
        checkHandler.postDelayed(::checkTime, CHECK_EVERY_MS)
    }

    private fun addTime() = askParent(R.string.kids_auth_time) {
        pickNumber(
            title = R.string.kids_add_time_title,
            values = BONUS_MINUTES,
            current = BONUS_MINUTES.first(),
            label = { getString(R.string.kids_minutes, it) }
        ) { minutes ->
            config.screenTimeState = ScreenTime.addBonus(config.screenTimeState, minutes)
            checkTime()
        }
    }
}
