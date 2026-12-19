package cz.netkit.app.test

import android.app.Instrumentation
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.AccessPointRow
import cz.netkit.app.wifi.SpectrumLegendItem
import cz.netkit.app.wifi.SpectrumPanel
import cz.netkit.app.wifi.spectrumDrawnTraces
import cz.netkit.shared.wifi.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Zadání 34 (AC-004), UI only: the production 2.4 GHz spectrum card over synthetic APs on
 * channel 1 and 13 (20 MHz), 13 (40 MHz without centre, HT40− from the raster) and 6 (40 MHz
 * without centre, ambiguous → "centre unknown"), plus the expanded detail of the last one.
 * Synthetic, locally administered BSSIDs; not an RF scan.
 */
suspend fun captureWifiSpectrumEvidence(
    instrumentation: Instrumentation,
    activity: ComponentActivity,
    screenshot: (String) -> Unit,
    marker: (String) -> Unit,
) {
    fun point(ssid: String, id: Int, frequency: Int, width: Int, rssi: Int, selected: Boolean = false) = AccessPoint(ssid,
        "02:00:00:00:34:0$id", rssi, frequency, centerFrequencyMhz = null, channel = channelForFrequency(frequency),
        band = WifiBand.GHZ_2_4, widthMhz = width, security = WifiSecurity.WPA2, standard = "n", ageMs = 0,
        locallyAdministered = true, isSelected = selected)
    val ch1 = point("Ch1 20 MHz", 1, 2412, 20, -48)
    val ch13 = point("Ch13 20 MHz", 2, 2472, 20, -58)
    val ch13Bonded = point("Ch13 40 MHz", 3, 2472, 40, -66)
    val ch6Bonded = point("Ch6 40 MHz", 4, 2437, 40, -74, selected = true)
    val points = listOf(ch1, ch13, ch13Bonded, ch6Bonded)
    val spectrum = bandSpectrum(points, WifiBand.GHZ_2_4)!!
    val axis = spectrum.axis

    // Model behind the picture: axis 1–14 with margin, shaded range above 2483.5 MHz, both skirts inside.
    check(axis.minMhz == 2397.0 && axis.maxMhz == 2499.0) { "2.4 GHz axis range" }
    check(axis.ticks.first().let { it.channel == 1 && it.labelled } && axis.ticks.last().let { it.channel == 14 && it.labelled && it.outOfBand })
    check(axis.outOfBand == listOf(SpectrumGap(2483.5, 2499.0)))
    for (trace in spectrum.traces) for (shape in trace.shapes)
        check(axis.fraction(shape.lowerMhz) > 0.0 && axis.fraction(shape.upperMhz) < 1.0) { "${trace.key} skirt on the edge" }
    val bonded13 = spectrum.traces.single { it.accessPoint === ch13Bonded }
    check(bonded13.centerSource == BondingCenterSource.RASTER && bonded13.shapes.single().let { it.lowerMhz == 2442.0 && it.upperMhz == 2482.0 })
    val bonded6 = spectrum.traces.single { it.accessPoint === ch6Bonded }
    check(bonded6.centerUnknown && bonded6.shapes.single().let { it.lowerMhz == 2427.0 && it.upperMhz == 2447.0 })

    val context = instrumentation.targetContext
    val identity = "SYNTHETIC UI · spectrum 2.4 GHz axis"
    val state = WifiAnalyzerState(accessPoints = points, status = WifiScanStatus.READY)
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal),
                        verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(identity, style = MaterialTheme.typography.labelSmall)
                        SpectrumPanel(spectrum, "2,4 GHz", spectrumDrawnTraces(spectrum.traces))
                        AccessPointRow(ch6Bonded, null, showDivider = false, state = state, history = emptyList(),
                            elapsedNow = 0, onOwn = {}, onSelect = {})
                    }
                }
            }
        }
    }
    instrumentation.waitForIdleSync()
    awaitSpectrumNode(instrumentation) { it.text?.toString() == identity }
    // Chart description: channel 14 sentence and the centre-unknown width of the channel 6 trace.
    val outOfBand = context.getString(R.string.wifi_spectrum_channel14_out_of_band)
    val unknownWidth = context.getString(R.string.wifi_width_center_unknown, 40)
    val chart = awaitSpectrumNode(instrumentation) { it.contentDescription?.contains(outOfBand) == true }
    check(chart.contentDescription.toString().lines().count { unknownWidth in it } == 1) { "exactly one trace has an unknown centre" }
    marker("WIFI:SPECTRUM:AXIS24:UI_VERIFIED")
    // AP detail note.
    awaitSpectrumNode(instrumentation) { it.text?.toString() == context.getString(R.string.wifi_width_center_unknown_detail, 40) }
    marker("WIFI:SPECTRUM:CENTER_UNKNOWN:UI_VERIFIED")
    // The accessibility tree can be ahead of the composited frame (swiftshader): on warm runs the
    // screenshot otherwise caught the production screen MainActivity drew first.
    delay(1_500)
    instrumentation.waitForIdleSync()
    instrumentation.uiAutomation.waitForIdle(500, 5_000)
    screenshot("wifi-spectrum-axis24.png")

    // Codex review P2: a 32-character SSID at font scale 1.3 must not squeeze the note to zero width.
    // The production legend clears its semantics (the chart description carries it), so the same
    // SpectrumLegendItem is also shown in a card without that, where its text nodes can be measured.
    val longSsid = "W".repeat(32)
    val long = point(longSsid, 5, 2437, 40, -60)
    val longSpectrum = bandSpectrum(listOf(ch1, long), WifiBand.GHZ_2_4)!!
    val longTraces = spectrumDrawnTraces(longSpectrum.traces)
    check(longTraces.single { it.accessPoint === long }.centerUnknown)
    val longIdentity = "SYNTHETIC UI · legend 32-char SSID, font 1.3"
    val hidden = context.getString(R.string.wifi_hidden_network)
    instrumentation.runOnMainSync {
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NetKitTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            Text(longIdentity, style = MaterialTheme.typography.labelSmall)
                            SectionCard("legend") {
                                longTraces.forEachIndexed { index, trace ->
                                    SpectrumLegendItem(index, trace, Color.Blue, hidden)
                                }
                            }
                            SpectrumPanel(longSpectrum, "2,4 GHz", longTraces)
                        }
                    }
                }
            }
        }
    }
    instrumentation.waitForIdleSync()
    awaitSpectrumNode(instrumentation) { it.text?.toString() == longIdentity }
    val ssidBounds = Rect().also(awaitSpectrumNode(instrumentation) { it.text?.toString() == longSsid }::getBoundsInScreen)
    val noteBounds = Rect().also(awaitSpectrumNode(instrumentation) { it.text?.toString() == unknownWidth }::getBoundsInScreen)
    val screen = Rect().also { instrumentation.uiAutomation.rootInActiveWindow!!.getBoundsInScreen(it) }
    check(noteBounds.width() > 0 && noteBounds.height() > 0) { "note has no size: $noteBounds" }
    check(noteBounds.top >= ssidBounds.bottom - 1 && noteBounds.left == ssidBounds.left) { "note is not under the SSID: $ssidBounds / $noteBounds" }
    check(ssidBounds.right <= screen.right && noteBounds.right <= screen.right) { "legend runs off screen: $ssidBounds / $noteBounds" }
    marker("WIFI:SPECTRUM:LEGEND_LONG_SSID_FONT_1_3:UI_VERIFIED")
    delay(1_500)
    instrumentation.waitForIdleSync()
    instrumentation.uiAutomation.waitForIdle(500, 5_000)
    screenshot("wifi-spectrum-legend-long-ssid.png")

    // Reproduce the compact AP list separately from the chart legend, with both status badges.
    val connected = ch1.copy(ssid = "AndroidWifi", isCurrent = true)
    instrumentation.runOnMainSync {
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NetKitTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.safeDrawingPadding()) {
                            Column(Modifier.width(248.dp)) {
                                AccessPointRow(connected, null, false, state, emptyList(), 0, {}, {}, pinned = true)
                            }
                        }
                    }
                }
            }
        }
    }
    instrumentation.waitForIdleSync()
    suspend fun bounds(text: String) = Rect().also(awaitSpectrumNode(instrumentation) { it.text?.toString() == text }::getBoundsInScreen)
    val nameBounds = bounds("AndroidWifi")
    val connectedBounds = bounds(context.getString(R.string.wifi_spectrum_connected))
    val pinBounds = bounds(context.getString(R.string.wifi_pinned_tag))
    val rssiBounds = bounds(cz.netkit.app.overview.signed(connected.rssiDbm))
    val density = activity.resources.displayMetrics.density
    check(nameBounds.width() > 70 * density && nameBounds.height() in 1..(32 * density).toInt()) {
        "Expected a readable single-line SSID at font scale 1.3: $nameBounds"
    }
    check(listOf(connectedBounds, pinBounds, rssiBounds).all { it.top >= nameBounds.bottom - 1 }) {
        "Status and RSSI must flow below the SSID in the narrow row"
    }
    screenshot("wifi-spectrum-connected-pinned-font13.png")
}

private suspend fun awaitSpectrumNode(instrumentation: Instrumentation, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo =
    withTimeout(5_000) {
        var found = findSpectrumNode(instrumentation, predicate)
        while (found == null) { delay(50); found = findSpectrumNode(instrumentation, predicate) }
        found
    }

private fun findSpectrumNode(instrumentation: Instrumentation, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
    fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && predicate(node)) return node
        for (index in 0 until node.childCount) node.getChild(index)?.let(::find)?.let { return it }
        return null
    }
    return instrumentation.uiAutomation.rootInActiveWindow?.let(::find)
}
