package com.niimbot.printagent.ui

import android.content.DialogInterface
import android.content.res.ColorStateList
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.niimbot.printagent.R

/*
 * Dialog buttons are styled by ThemeOverlay.LithiaLabelPrinter.Dialog: the positive action is
 * filled, negative/neutral are outlined. These helpers only show the dialog and, for destructive
 * confirmations, turn the positive action red.
 */

internal fun MaterialAlertDialogBuilder.showWithBoxedButtons(destructive: Boolean = false): AlertDialog =
    create().also { it.showWithBoxedButtons(destructive) }

internal fun AlertDialog.showWithBoxedButtons(destructive: Boolean = false) {
    show()
    if (destructive) {
        (getButton(DialogInterface.BUTTON_POSITIVE) as? MaterialButton)?.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(context, R.color.error))
    }
}
