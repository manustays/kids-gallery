package org.fossify.gallery.extensions

import android.app.Activity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.NumberPicker
import androidx.appcompat.app.AlertDialog
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.MEDIUM_ALPHA
import org.fossify.gallery.R

/** Fingerprint, face, PIN, pattern or password: whatever unlocks the phone. */
private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

/**
 * Ask for the phone's own unlock, then run [onSuccess]. With no screen lock set, only explain:
 * parent features stay closed until a lock exists. [onEnd] runs once the prompt or explanation is
 * gone, whatever the outcome, before [onSuccess].
 */
fun FragmentActivity.parentAuth(subtitle: Int, onEnd: () -> Unit, onSuccess: () -> Unit) {
    val canAuthenticate = BiometricManager.from(this).canAuthenticate(AUTHENTICATORS)
    if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) {
        getAlertDialogBuilder()
            .setTitle(R.string.kids_no_lock_title)
            .setMessage(R.string.kids_no_lock_body)
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setOnDismissListener { onEnd() }
            .show()
        return
    }

    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            onEnd()
            onSuccess()
        }

        // Cancelled, too many tries, or the app left the screen. One wrong try keeps the prompt open.
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onEnd()
    }

    val promptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle(getString(R.string.kids_auth_title))
        .setSubtitle(getString(subtitle))
        .setAllowedAuthenticators(AUTHENTICATORS)
        .build()
    BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(promptInfo)
}

/** Ask the parent for a line of text. [problemWith] returns a message to keep the dialog open, or null. */
fun Activity.pickText(
    title: Int,
    hint: Int,
    current: String = "",
    problemWith: (String) -> Int?,
    onPicked: (String) -> Unit
) {
    val field = EditText(this).apply {
        setHint(hint)
        setText(current)
        setSingleLine()
        setTextColor(getProperTextColor())
        setHintTextColor(getProperTextColor().adjustAlpha(MEDIUM_ALPHA))
    }
    val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
    val holder = FrameLayout(this).apply {
        setPadding(margin, margin, margin, 0)
        addView(field)
    }

    val dialog = getAlertDialogBuilder()
        .setTitle(title)
        .setView(holder)
        .setPositiveButton(org.fossify.commons.R.string.ok, null)
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val text = field.text.toString().trim()
        val problem = problemWith(text)
        if (problem == null) {
            dialog.dismiss()
            onPicked(text)
        } else {
            // not field.error: its bubble covers the buttons
            toast(problem)
        }
    }
}

/** Let the parent pick one of [values] on a wheel. */
fun Activity.pickNumber(
    title: Int,
    values: List<Int>,
    current: Int,
    label: (Int) -> String = Int::toString,
    onPicked: (Int) -> Unit
) {
    val picker = NumberPicker(this).apply {
        minValue = 0
        maxValue = values.lastIndex
        displayedValues = values.map(label).toTypedArray()
        value = values.indexOf(current).coerceAtLeast(0)
        wrapSelectorWheel = false
        descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
    }

    getAlertDialogBuilder()
        .setTitle(title)
        .setView(picker)
        .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> onPicked(values[picker.value]) }
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .show()
}
