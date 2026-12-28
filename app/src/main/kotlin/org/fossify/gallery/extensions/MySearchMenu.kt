package org.fossify.gallery.extensions

import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.views.MySearchMenu

/** Kids Gallery has no search: turn the search bar into a plain title, with an optional back arrow. */
fun MySearchMenu.showAsTitle(title: String, onBack: (() -> Unit)? = null) {
    updateHintText(title)
    toggleForceArrowBackIcon(onBack != null)
    onNavigateBackClickListener = onBack
    binding.topToolbarSearchIcon.beVisibleIf(onBack != null)
    binding.topToolbarSearch.apply {
        isFocusable = false
        isFocusableInTouchMode = false
        isLongClickable = false
        isClickable = false
    }
}
