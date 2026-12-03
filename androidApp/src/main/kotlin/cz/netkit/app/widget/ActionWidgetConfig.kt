package cz.netkit.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.BuildConfig
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.ScreenHeader
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType

/*
 * Shared parts of the S4 widget configuration activities (zadání 55): provider check of the launcher's app widget ID,
 * a screen with header, scrolling content (style section, choices) and a fixed save button, and a checkable row.
 */

/**
 * The app widget ID of the configuration intent if it belongs to [receiver] of this app; null otherwise (the activity
 * is exported only for APPWIDGET_CONFIGURE and must refuse IDs of other providers).
 */
fun Activity.ownWidgetId(receiver: Class<*>): Int? {
    val id = try { intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }
        catch (_: RuntimeException) { null } ?: return null
    if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return null
    return id.takeIf { AppWidgetManager.getInstance(this).getAppWidgetInfo(it)?.provider == ComponentName(this, receiver) }
}

/** Finishes a configuration with RESULT_OK for [appWidgetId] (the launcher then keeps the widget). */
fun Activity.finishConfigured(appWidgetId: Int) {
    setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
    finish()
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActionWidgetConfigScreen(title: String, subtitle: String, saveLabel: String, canSave: Boolean, onSave: () -> Unit,
                             content: LazyListScope.() -> Unit) {
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = BuildConfig.DEBUG }, color = NetKitTheme.colors.background) {
        Column(Modifier.safeDrawingPadding()) {
            Box(Modifier.padding(Spacing.normal)) { ScreenHeader(title, subtitle) }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Spacing.normal, vertical = Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small), content = content)
            Box(Modifier.fillMaxWidth().padding(Spacing.normal)) {
                PrimaryButton(saveLabel, onSave, Modifier.fillMaxWidth().testTag("widget_config_save"), enabled = canSave)
            }
        }
    }
}

/** A checkable choice row (≥ 48 dp) with an optional order number of the pick. */
@Composable
fun WidgetPickRow(title: String, detail: String?, checked: Boolean, order: Int?, enabled: Boolean, onToggle: () -> Unit, tag: String) {
    val colors = NetKitTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }).testTag(tag)
        .padding(horizontal = Spacing.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.accentInk))
        Column(Modifier.weight(1f)) {
            Text(title, style = NetKitType.body, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = NetKitType.label, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        order?.let { Text("$it", style = NetKitType.label, color = colors.accent) }
    }
}
