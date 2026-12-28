package org.fossify.gallery.extensions

import android.app.Activity
import android.widget.NumberPicker
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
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
