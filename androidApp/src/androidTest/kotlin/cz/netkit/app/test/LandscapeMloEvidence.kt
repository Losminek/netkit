package cz.netkit.app.test

import android.app.Instrumentation
import android.app.LocaleManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.live.MloCard
import cz.netkit.shared.wifi.AssociatedLink
import cz.netkit.shared.wifi.MloScanWidth
import cz.netkit.shared.wifi.mloConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt

/** Real destinations and a connected M1 host fixture. Only the MLO card uses synthetic radio readings. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun landscapeMloEvidence(test: Instrumentation, app: M1TestApplication, language: String,
    profileId: String, fingerprint: String, screenshot: (String) -> Unit, marker: (String) -> Unit) {
    require(language == "cs" || language == "en")
    val ui = SshEvidenceUi(test)
    fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(test.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    val size = shell("wm size")
    check(Regex("""Physical size: \d+x\d+""").containsMatchIn(size))
    val originalSize = Regex("""Override size: (\d+x\d+)""").find(size)?.groupValues?.get(1) ?: "reset"
    val rotation = shell("wm user-rotation")
    check(rotation == "free" || Regex("""lock [0-3]""").matches(rotation))
    val locales = app.getSystemService(LocaleManager::class.java)
    val originalLocales = locales.applicationLocales
    val density = app.resources.displayMetrics.density
    /*
     * Integrace 2.0: Přehled shows the live indicator (an infinite "breathing" animation by design), so the main looper
     * is never idle and Instrumentation.waitForIdleSync() can block forever on the emulator. One main-thread pass
     * after a short pause is enough to have the verified frame laid out.
     */
    suspend fun settle() { delay(150); test.runOnMainSync { } }
    // The resumed MainActivity, followed across the recreations caused by `wm size` and rotation.
    val resumed = java.util.concurrent.atomic.AtomicReference<MainActivity?>()
    val tracker = object : android.app.Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: android.app.Activity) { if (activity is MainActivity) resumed.set(activity) }
        override fun onActivityPaused(activity: android.app.Activity) { resumed.compareAndSet(activity as? MainActivity, null) }
        override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {}
        override fun onActivityStarted(activity: android.app.Activity) {}
        override fun onActivityStopped(activity: android.app.Activity) {}
        override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) {}
        override fun onActivityDestroyed(activity: android.app.Activity) {}
    }
    app.registerActivityLifecycleCallbacks(tracker)
    /*
     * Integrace 2.0 (first emulator run of this phase): the activity used to be finished between sizes, which left the
     * portrait-locked launcher on top, so the locked user rotation was never applied and the wait for landscape timed
     * out. NetKit now stays on top while the display changes; the system recreates the activity and the recreated,
     * resumed instance (matching orientation and width class) is the one measured.
     */
    suspend fun atSize(width: Int, height: Int, body: suspend (MainActivity) -> Unit) {
        if (resumed.get() == null) test.startActivityNoIdle(Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val pixels = "${(minOf(width, height) * density).roundToInt()}x${(maxOf(width, height) * density).roundToInt()}"
        check(shell("wm user-rotation lock ${if (width > height) 1 else 0}").isEmpty())
        check(shell("wm size $pixels").isEmpty())
        val orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        fun matches(activity: MainActivity?) = activity != null && !activity.isFinishing &&
            activity.resources.configuration.let { it.orientation == orientation && (it.screenWidthDp >= 600) == (width >= 600) }
        try {
            withTimeout(15_000) { while (!matches(resumed.get())) delay(100) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val current = resumed.get()?.resources?.configuration
            marker("LAYOUT:SIZE_WAIT:${width}x$height:orientation=${current?.orientation}:widthDp=${current?.screenWidthDp}:" +
                shell("dumpsys window displays").lines().firstOrNull { "mRotation=" in it }?.trim())
            throw e
        }
        settle()
        val activity = checkNotNull(resumed.get())
        check(activity.resources.configuration.locales[0].language == language)
        body(activity)
    }
    suspend fun tag(name: String) = ui.await { it.viewIdResourceName == name && it.isVisibleToUser }
    fun bounds(node: AccessibilityNodeInfo) = Rect().apply { node.getBoundsInScreen(this) }
    suspend fun save(name: String) {
        delay(400) // Allow the tab transition and the frame containing the verified semantics to finish.
        settle()
        screenshot("$name-$language.png")
    }
    /*
     * Integrace 2.0: right after `wm size`/rotation the system still animates the window, and node bounds read in
     * that moment are transformed (e.g. rail at x = -468). Geometry is therefore read only once it is stable.
     */
    suspend fun stableBounds(name: String): Rect = withTimeout(8_000) {
        var last = bounds(tag(name))
        while (true) {
            delay(250)
            val now = bounds(tag(name))
            if (now == last && now.left >= 0 && now.top >= 0) break
            last = now
        }
        last
    }
    suspend fun checkWide(layout: String, activity: MainActivity) {
        val rail = stableBounds("nav_rail")
        val tabs = listOf("signal" to "signal_screen", "wifi" to "wifi_scan_action", "lan" to "lan_segment_devices",
            "ssh" to "ssh_add", "wol" to "wol_add")
        for ((tab, content) in tabs) {
            val item = "tab_$tab"
            // A short landscape window can scroll the rail independently of the current destination.
            if (ui.all().none { it.viewIdResourceName == item && it.isVisibleToUser }) {
                ui.all().firstOrNull { it.isScrollable && bounds(it).right <= rail.right }
                    ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
            ui.clickTag(item)
            val actual = stableBounds(content)
            if (!(actual.width() > 0 && actual.left >= rail.right && actual.right <= activity.window.decorView.width)) {
                marker("LAYOUT:BOUNDS:$layout:$tab:content=$actual:rail=$rail:decor=${activity.window.decorView.width}")
            }
            check(actual.width() > 0 && actual.left >= rail.right && actual.right <= activity.window.decorView.width)
            check(ui.all().none { it.viewIdResourceName == "nav_bottom" })
            save("$layout-$tab")
        }
        marker("LAYOUT:$layout:TABS:PASS")
    }

    try {
        test.runOnMainSync { locales.applicationLocales = LocaleList.forLanguageTags(language) }
        atSize(412, 840) {
            tag("nav_bottom")
            check(ui.all().none { it.viewIdResourceName == "nav_rail" })
            save("portrait")
        }
        atSize(840, 412) { activity ->
            checkWide("landscape", activity)
            ui.clickTag("tab_ssh")
            ui.clickTag("ssh_connect_$profileId")
            ui.clickTag("ssh_confirm")
            // On a 412 dp tall landscape window the fingerprint sits below the fold of the scrollable host-key dialog and
            // Compose leaves clipped nodes out of the accessibility tree: scroll it into view, as the user would.
            withTimeout(10_000) {
                while (ui.all().none { it.text?.contains(fingerprint) == true }) {
                    ui.all().filter { it.isScrollable }.forEach { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
                    delay(250)
                }
            }
            ui.clickTag("ssh_trust")
            ui.await { it.text?.contains("NETKIT_FIXTURE_READY") == true }
            val grid = bounds(tag("ssh_terminal_output"))
            check(grid.height() > 0 && ui.all().none { it.viewIdResourceName in listOf("nav_rail", "nav_bottom", "tab_ssh") })
            save("landscape-terminal")
            ui.clickTag("ssh_terminal_options")
            ui.clickTag("ssh_toggle_controls")
            tag("ssh_options")
            check(bounds(tag("ssh_terminal_output")).height() < grid.height())
            ui.clickTag("ssh_terminal_options")
            ui.clickTag("ssh_toggle_controls")
            ui.await { it.viewIdResourceName == "ssh_terminal_output" && bounds(it).height() == grid.height() }
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            tag("ssh_options")
            val closePrompt = activity.getString(R.string.ssh_close_confirm)
            check(ui.all().none { it.text?.toString() == closePrompt })
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            ui.await { it.text?.toString() == closePrompt }
            ui.click(ui.await { it.text?.toString() == activity.getString(R.string.ssh_cancel) })
            tag("ssh_options")
            ui.click(ui.await { it.text?.toString() == activity.getString(R.string.ssh_profiles) })
            tag("nav_rail")
            marker("LAYOUT:TERMINAL:PASS")
        }
        atSize(800, 1000) { activity ->
            checkWide("tablet", activity)
            val mld = "02:00:00:00:52:01"
            val synthetic = checkNotNull(mloConnection(listOf(AssociatedLink(0, 2, 36, 5180, -55, 3),
                AssociatedLink(1, 8, 5, 5975, -63, 2)), mld, true, listOf(MloScanWidth(mld, 0, 5180, 1000, 2)), 1100))
            test.runOnMainSync {
                activity.setContent {
                    NetKitTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.safeDrawingPadding().semantics { testTagsAsResourceId = true }) { MloCard(synthetic) }
                        }
                    }
                }
            }
            check(tag("mlo_link_0").text.toString().let { it.contains(activity.getString(R.string.wifi_width_mhz, 80)) && it.contains("-55") && it.contains(activity.getString(R.string.wifi_mlo_active)) })
            check(tag("mlo_link_1").text.toString().let { it.contains("—") && it.contains("-63") && it.contains(activity.getString(R.string.wifi_mlo_idle)) })
            ui.await { it.text?.contains(mld) == true }
            save("mlo-synthetic")
            marker("MLO:SYNTHETIC:PASS")
        }
        marker("LAYOUT:LANGUAGE:$language")
    } finally {
        app.unregisterActivityLifecycleCallbacks(tracker)
        resumed.get()?.let { activity -> test.runOnMainSync { activity.finish() } }
        try {
            check(shell("wm size $originalSize").isEmpty())
        } finally {
            try { check(shell("wm user-rotation $rotation").isEmpty()) }
            finally { test.runOnMainSync { locales.applicationLocales = originalLocales } }
        }
    }
}
