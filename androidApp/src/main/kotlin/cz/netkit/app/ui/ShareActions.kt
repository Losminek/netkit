package cz.netkit.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import cz.netkit.app.R
import cz.netkit.shared.lan.lanTextFitsIpc

/*
 * Zadání 47: copy, share and long-press helpers. Everything here runs only on a user action; the
 * app never sends a copied, shared or saved value anywhere by itself (docs/public/evidence toků).
 */

/**
 * Puts [text] on the clipboard. [sensitive] marks the clip `EXTRA_IS_SENSITIVE` on API 33+, so
 * the system preview and keyboard suggestions hide it (public IP, BSSID, a report with them).
 * False when the text is over the Binder-safe size or the clipboard refused it.
 */
fun copyPlainText(context: Context, label: String, text: String, sensitive: Boolean): Boolean {
    if (!lanTextFitsIpc(text)) return false
    return try {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) { false }
}

/** Opens the system share sheet with [text] as `text/plain`; false when it is too large or no target exists. */
fun shareText(context: Context, chooserTitle: String, text: String, subject: String? = null): Boolean {
    if (!lanTextFitsIpc(text)) return false
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
    }
    return try {
        context.startActivity(Intent.createChooser(send, chooserTitle).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
}

/**
 * Feedback after a copy like the subnet calculator (zadání 35): a toast on failure, and on success
 * only below API 33 (from 33 on the system shows its own clipboard confirmation).
 */
fun copyFeedback(context: Context, copied: Boolean) {
    if (!copied || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, if (copied) R.string.lan_value_copied else R.string.lan_copy_failed, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Long press copies [value] (null = nothing to copy, modifier is a no-op) with haptic and toast
 * feedback. No click handler is added: a tap keeps doing what the element did before. The long-press
 * action is exposed to accessibility services as "Kopírovat hodnotu".
 */
@Composable
fun Modifier.copyOnLongPress(value: String?, sensitive: Boolean = false): Modifier {
    if (value.isNullOrEmpty()) return this
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.lan_copy_value)
    val clipLabel = stringResource(R.string.app_name)
    val current by rememberUpdatedState(value)
    val copy = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        copyFeedback(context, copyPlainText(context, clipLabel, current, sensitive))
    }
    return this
        .semantics { onLongClick(label) { copy(); true } }
        .pointerInput(Unit) { detectTapGestures(onLongPress = { copy() }) }
}
