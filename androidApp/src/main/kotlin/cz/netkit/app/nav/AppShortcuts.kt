package cz.netkit.app.nav

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.shared.nav.APP_TARGET_ACTION
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.nav.PinnedShortcut
import cz.netkit.shared.nav.appTargetExtras
import cz.netkit.shared.nav.AppRecordKind
import cz.netkit.shared.nav.parseAppTarget
import cz.netkit.shared.nav.planPinnedShortcutSync
import cz.netkit.shared.nav.shortcutId

/**
 * Intents and pinned shortcuts for external navigation (zadání 36 §2.1–2.3). Every intent is
 * explicit (MainActivity of this package) and carries only the whitelisted target extra.
 */
object AppShortcuts {
    /** Longest label put on the home screen; launchers ellipsize anything longer anyway. */
    private const val LABEL_MAX = 25

    fun openIntent(context: Context, target: AppTarget): Intent =
        Intent(APP_TARGET_ACTION).setClass(context, MainActivity::class.java).apply {
            appTargetExtras(target).forEach { (key, value) -> putExtra(key, value) }
        }

    /** The home-screen label: the record name, shortened; never the host, MAC or user name. */
    fun label(name: String): String = name.trim().take(LABEL_MAX).ifEmpty { "NetKit" }

    /** The pin menu item is shown only when the launcher supports it and the record fits the whitelist. */
    fun canPin(context: Context, kind: AppRecordKind, value: String): Boolean =
        kind.target(value) != null && ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** Asks the launcher to pin; the launcher shows its own confirmation. False if it refused. */
    fun requestPin(context: Context, target: AppTarget, name: String): Boolean {
        val info = shortcut(context, target, label(name))
        return try { ShortcutManagerCompat.requestPinShortcut(context, info, null) }
        catch (_: IllegalStateException) { false } // app not in foreground or launcher refused
    }

    private fun shortcut(context: Context, target: AppTarget, label: String): ShortcutInfoCompat {
        @DrawableRes val icon = when (target) {
            is AppTarget.SshProfile -> R.drawable.ic_shortcut_ssh
            is AppTarget.WolDevice -> R.drawable.ic_shortcut_wol
            else -> R.drawable.ic_shortcut_signal
        }
        return ShortcutInfoCompat.Builder(context, target.shortcutId())
            .setShortLabel(label).setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context, icon))
            .setIntent(openIntent(context, target))
            .build()
    }

    /**
     * Matches pinned shortcuts of one kind to a successfully loaded record list: deleted records
     * get their shortcut disabled with [disabledMessage], restored ones enabled, renamed ones relabelled.
     * Call only with a complete, successfully read list (never after a load failure).
     */
    fun sync(context: Context, kind: AppRecordKind, records: Map<String, String>, disabledMessage: CharSequence) {
        try {
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .map { PinnedShortcut(it.id, it.isEnabled, it.shortLabel.toString()) }
            val plan = planPinnedShortcutSync(kind, pinned, records.mapValues { (_, name) -> label(name) })
            if (plan.isEmpty) return
            if (plan.disable.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, plan.disable, disabledMessage)
            if (plan.enable.isNotEmpty()) ShortcutManagerCompat.enableShortcuts(context, plan.enable.mapNotNull { id ->
                parseAppTarget(id)?.let { shortcut(context, it, label(records.getValue(it.recordId()))) }
            })
            if (plan.relabel.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, plan.relabel.mapNotNull { (id, label) ->
                parseAppTarget(id)?.let { shortcut(context, it, label) }
            })
        } catch (_: IllegalStateException) {
            // Rate limit or launcher state; the next record change retries.
        } catch (_: IllegalArgumentException) {
            // A shortcut changed concurrently (e.g. unpinned); the next record change retries.
        }
    }

    private fun AppTarget.recordId(): String = when (this) {
        is AppTarget.SshProfile -> id
        is AppTarget.WolDevice -> key
        else -> ""
    }
}
