package cz.netkit.app.test

import android.app.Instrumentation
import android.content.res.Configuration
import android.graphics.Rect
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cz.netkit.app.overview.CellularHeroPanel
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.live.OverviewNetwork
import cz.netkit.app.wifi.live.WifiLiveState
import cz.netkit.shared.cellular.CellLegs
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellSignal
import cz.netkit.shared.cellular.CellularSim
import cz.netkit.shared.cellular.CellularState
import cz.netkit.shared.net.NetKind
import java.util.Locale
import kotlin.math.roundToInt

/** A 360 dp Overview viewport, including the horizontal margins used by SignalScreen. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun cellularHeroEvidence(test: Instrumentation, activity: ComponentActivity,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val lte = CellSignal(-103, -11, 17, null, null, CellRat.LTE)
    val nr = CellSignal(-109, -12, null, null, null, CellRat.NR_NSA)
    val other = CellularSim(0, 1, "Operator A", false, CellRat.LTE, lte, false, 0, legs = CellLegs(lte))
    for ((language, dual) in listOf("cs" to true, "en" to true, "cs" to false)) {
        val primary = CellularSim(1, 2, "Operator B", true, if (dual) CellRat.NR_NSA else CellRat.LTE,
            if (dual) nr else lte, false, 0, legs = CellLegs(lte, nr.takeIf { dual }))
        val state = WifiLiveState(
            cellular = CellularState(listOf(other, primary), phoneStatePermission = true, locationPermission = true,
                airplaneMode = false, noSim = false),
            network = OverviewNetwork(NetKind.CELLULAR, true, false, null, "192.0.2.7", null, 1),
        )
        val config = Configuration(activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        val context = activity.createConfigurationContext(config)
        test.runOnMainSync {
            activity.setContent {
                CompositionLocalProvider(LocalConfiguration provides config, LocalContext provides context) {
                    NetKitTheme(darkTheme = false) {
                        Surface(Modifier.fillMaxSize(), color = NetKitTheme.colors.background) {
                            Box(Modifier.safeDrawingPadding().semantics { testTagsAsResourceId = true }, contentAlignment = Alignment.TopCenter) {
                                Box(Modifier.width(360.dp).testTag("overview_viewport").padding(Spacing.normal)) {
                                    key(language, dual) {
                                        CellularHeroPanel(state, permissionDenied = false, onRequestPhonePermission = {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        test.waitForIdleSync()
        val viewport = ui.await { it.viewIdResourceName == "overview_viewport" }
        val widthPx = Rect().also(viewport::getBoundsInScreen).width()
        check(widthPx == (360 * activity.resources.displayMetrics.density).roundToInt())
        ui.await { it.isVisibleToUser && it.text?.toString() == "192.0.2.7" }
        val scene = if (dual) "dual" else "single"
        if (dual) {
            val missing = if (language == "cs") "neuvedeno" else "not reported"
            for (row in listOf("LTE, RSRP −103 dBm, RSRQ −11 dB, SINR 17 dB",
                "5G NR, RSRP −109 dBm, RSRQ −12 dB, SINR $missing")) {
                val node = ui.await { it.isVisibleToUser && it.contentDescription?.contains(row) == true }
                marker("CELL_HERO:$language:DESCRIPTION:" + node.contentDescription.toString().replace('\n', ' '))
            }
        } else {
            ui.await { it.isVisibleToUser && it.text?.contains("SINR") == true }
            check(ui.all().none { it.contentDescription?.contains("RSRP −109") == true })
        }
        test.uiAutomation.waitForIdle(300, 5_000)
        screenshot("cell-hero-$scene-$language.png")
        marker("CELL_HERO:$language:$scene:360dp:PASS")
    }
}
