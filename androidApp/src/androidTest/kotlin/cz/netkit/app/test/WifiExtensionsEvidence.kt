package cz.netkit.app.test

import android.app.Instrumentation
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cz.netkit.app.R
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.AccessPointRow
import cz.netkit.app.wifi.ExportDialog
import cz.netkit.app.wifi.NetworkListOptions
import cz.netkit.app.wifi.RegionalRasterNote
import cz.netkit.app.wifi.SpectrumPanel
import cz.netkit.app.wifi.live.WalkCard
import cz.netkit.app.wifi.live.WalkUiState
import cz.netkit.app.wifi.networksCard
import cz.netkit.app.wifi.rememberExportLauncher
import cz.netkit.app.wifi.writeExportDocument
import cz.netkit.shared.wifi.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Zadání 38, UI only with synthetic, locally administered BSSIDs (not an RF scan):
 * AC-001 spectrum with the connected AP, pinned APs and a pin missing from the scan; AC-002 the
 * networks card grouped by SSID; AC-003 scan export through the real system picker (SAF) into a
 * file that is read back and deleted; AC-004 the walk card (mark dialog, summary); AC-005 note.
 */
@OptIn(ExperimentalComposeUiApi::class)
suspend fun captureWifiExtensionsEvidence(
    instrumentation: Instrumentation,
    activity: ComponentActivity,
    screenshot: (String) -> Unit,
    marker: (String) -> Unit,
) {
    val context = instrumentation.targetContext
    val ui = SshEvidenceUi(instrumentation)
    fun point(ssid: String?, id: Int, frequency: Int, rssi: Int, current: Boolean = false, selected: Boolean = false) = AccessPoint(
        ssid, "02:00:00:00:38:${id.toString(16).padStart(2, '0')}", rssi, frequency, channel = channelForFrequency(frequency),
        band = bandForFrequency(frequency), widthMhz = 20, security = WifiSecurity.WPA2, standard = "ax", ageMs = 0,
        locallyAdministered = true, isCurrent = current, isSelected = selected)
    suspend fun settle() {
        // The accessibility tree can be ahead of the composited frame (see WifiSpectrumEvidence).
        delay(1_500)
        instrumentation.mainThreadPass()
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
    }

    // --- AC-001 pins + AC-005 regional note --------------------------------------------------
    val connected = point("Moje síť", 1, 2437, -72, current = true)
    val strong = (2..5).map { point("Soused $it", it, 2412 + it * 10, -40 - it) }
    val weak6 = point("Sklep AP", 6, 2462, -86, selected = true)
    val weak7 = point("Garáž AP", 7, 2472, -88)
    val gone = point("Půda AP", 9, 2412, -80) // pinned in an earlier scan, absent now
    val points = listOf(connected) + strong + listOf(weak6, weak7)
    var pins = emptyList<PinnedAccessPoint>()
    for (ap in listOf(gone, weak6, weak7)) pins = togglePinnedAccessPoint(pins, ap).pins
    check(togglePinnedAccessPoint(pins, strong[0]).change == PinChange.LIMIT_REACHED)
    pins = refreshPinnedAccessPoints(pins, points)
    val spectrum = bandSpectrum(points, WifiBand.GHZ_2_4)!!
    val selection = spectrumSelection(spectrum.traces, pins, WifiBand.GHZ_2_4, points)
    check(selection.drawn.map { it.accessPoint } == listOf(connected, weak6, weak7, strong[0], strong[1], strong[2])) { "drawn order" }
    check(selection.missingPins.map { it.ssid } == listOf("Půda AP"))
    val state = WifiAnalyzerState(accessPoints = points, status = WifiScanStatus.READY, selectedBssid = weak6.bssid)
    val raster = regional24Raster("cz")!!
    val pinsState = mutableStateOf(pins)
    val pinsIdentity = "SYNTHETIC UI · pins (connected → pinned → strongest)"
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal)
                        .semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(pinsIdentity, style = MaterialTheme.typography.labelSmall)
                        // Same selection as WifiScreen, recomputed from the pins state; the unpin button uses unpinAccessPoint.
                        val current = spectrumSelection(spectrum.traces, pinsState.value, WifiBand.GHZ_2_4, points)
                        SpectrumPanel(spectrum, "2,4 GHz", current.drawn, current.pinnedKeys, current.missingPins,
                            onUnpin = { bssid -> pinsState.value = unpinAccessPoint(pinsState.value, bssid) })
                        AccessPointRow(weak6, null, showDivider = false, state = state, history = emptyList(), elapsedNow = 0,
                            onOwn = {}, onSelect = {}, pinned = true, onPin = {})
                        RegionalRasterNote(raster, 14)
                    }
                }
            }
        }
    }
    instrumentation.mainThreadPass()
    ui.await { it.text?.toString() == pinsIdentity }
    val pinnedTag = context.getString(R.string.wifi_pinned_tag)
    val missingLine = context.getString(R.string.wifi_pin_missing, "Půda AP")
    val chart = ui.await { it.contentDescription?.contains(missingLine) == true }
    val lines = chart.contentDescription.toString().lines()
    val traceLines = lines.filter { line -> line.substringBefore(". ").toIntOrNull() != null }
    check(traceLines.size == 6) { "six drawn traces: $traceLines" }
    check(traceLines[0].contains("Moje síť") && traceLines[1].contains("Sklep AP") && traceLines[2].contains("Garáž AP")) { "order $traceLines" }
    check(traceLines.count { it.contains(pinnedTag) } == 2 && traceLines[1].contains(pinnedTag) && traceLines[2].contains(pinnedTag))
    marker("WIFI:PIN:ORDER:UI_VERIFIED")
    check(lines.last() == missingLine)
    marker("WIFI:PIN:MISSING:UI_VERIFIED")
    settle()
    screenshot("wifi-pins.png")
    // The row is clickable, so Compose merges its texts (and the "pinned" tag) into one node.
    val rowTexts = withTimeout(8_000) {
        var texts = emptyList<String>()
        while (pinnedTag !in texts) {
            // Texts of the AP row's node tree (merged or not): the row holding "Sklep AP" must show the tag.
            val row = ui.all().firstOrNull { node -> node.isClickable && treeTexts(node).any { it.contains("Sklep AP") } }
            texts = row?.let(::treeTexts).orEmpty().flatMap { it.split(", ") }
            if (pinnedTag !in texts) delay(100)
        }
        texts
    }
    marker("WIFI:PIN:ROW_TEXTS:" + rowTexts.take(4).joinToString("|"))
    // Compose leaves off-screen nodes out of the tree: scroll the evidence column to reach them.
    check(scrollTo(ui) { it.viewIdResourceName == "wifi_pin_toggle" }.isChecked) { "pin toggle of a pinned AP is checked" }
    marker("WIFI:PIN:DETAIL:UI_VERIFIED")
    scrollTo(ui) { it.text?.toString() == context.getString(R.string.wifi_region_raster, "CZ", context.getString(R.string.wifi_region_eu), 1, 13) }
    scrollTo(ui) { it.text?.toString() == context.getString(R.string.wifi_region_outside, 14) }
    marker("WIFI:REGION:NOTE:UI_VERIFIED")
    settle()
    screenshot("wifi-pins-detail.png")
    // Codex revize kolo 1: a pin missing from the scan has no list row; its legend row unpins it.
    repeat(8) {
        ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        delay(200)
    }
    ui.clickTag("wifi_pin_missing_unpin")
    withTimeout(5_000) { while (pinsState.value.size != 2) delay(50) }
    check(pinsState.value.none { it.ssid == "Půda AP" })
    withTimeout(5_000) {
        while (ui.all().any { it.contentDescription?.contains(missingLine) == true || it.viewIdResourceName == "wifi_pin_missing" }) delay(100)
    }
    check(togglePinnedAccessPoint(pinsState.value, strong[0]).change == PinChange.PINNED) { "limit freed" }
    marker("WIFI:PIN:MISSING_UNPIN:UI_VERIFIED")

    // --- AC-002 groups + AC-003 export through SAF --------------------------------------------
    val tricky = "Kavárna, \"U Lípy\"\nPatro 2"
    val scan = listOf(
        point("Home", 0x11, 2412, -61, current = true), point("Home", 0x12, 5180, -52), point("Home", 0x13, 5975, -70),
        point("Office", 0x14, 5500, -58), point(tricky, 0x15, 2437, -66).copy(vendor = "Acme, Inc."),
        point(null, 0x16, 2462, -75), point(null, 0x17, 2462, -77),
    )
    val visible = sortedAccessPoints(scan, null, WifiSort.SIGNAL)
    val entries = essListEntries(visible, WifiSort.SIGNAL)
    val home = entries.filterIsInstance<EssListEntry.Group>().single { it.ssid == "Home" }
    check(home.apCount == 3 && home.bands.size == 3 && entries.filterIsInstance<EssListEntry.Single>().size == 2)
    val scanState = WifiAnalyzerState(accessPoints = scan, status = WifiScanStatus.READY)
    val exportOpen = mutableStateOf(false)
    var pickedUri: CompletableDeferred<Uri?> = CompletableDeferred()
    var pickedFormat: WifiExportFormat? = null
    val groupsIdentity = "SYNTHETIC UI · ESS groups"
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                val launch = rememberExportLauncher { pickedUri.complete(it) }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LazyColumn(Modifier.safeDrawingPadding().semantics { testTagsAsResourceId = true },
                        contentPadding = PaddingValues(Spacing.normal)) {
                        item { Text(groupsIdentity, style = MaterialTheme.typography.labelSmall) }
                        networksCard(visible, emptyMap(), scanState, emptyList(), 0, WifiSort.SIGNAL, {}, "", {}, {}, { _, _ -> },
                            {}, NetworkListOptions(grouped = true, entries = entries, expandedGroups = setOf(home.key),
                                onExport = { exportOpen.value = true }, exportEnabled = true))
                    }
                }
                if (exportOpen.value) ExportDialog(context.getString(R.string.wifi_export_title),
                    context.getString(R.string.wifi_export_warning), context.getString(R.string.wifi_export_note),
                    onDismiss = { exportOpen.value = false }) { format ->
                    pickedFormat = format
                    check(launch(format, "netkit-wifi-scan-evidence"))
                }
            }
        }
    }
    instrumentation.mainThreadPass()
    ui.await { it.text?.toString() == groupsIdentity }
    val homeSubtitle = (listOf(context.getString(R.string.wifi_group_ap_count, 3)) +
        listOf(R.string.wifi_band_24 to 1, R.string.wifi_band_5 to 36, R.string.wifi_band_6 to 5).map { (band, channel) ->
            context.getString(band) + " " + context.getString(R.string.wifi_group_channels, channel.toString())
        }).joinToString(" · ")
    ui.await { it.text?.toString() == homeSubtitle }
    // Expanded Home: the group row and its three APs (top of the list, on screen).
    check(ui.all().count { it.text?.toString() == "Home" } == 4) { "group row + 3 AP rows" }
    settle()
    screenshot("wifi-ess-groups.png")
    // The lazy list composes only what is on screen: collect the rest while scrolling down.
    val hiddenName = context.getString(R.string.wifi_hidden_network)
    val groupTitles = mutableSetOf<String>()
    val hiddenBssids = mutableSetOf<String>()
    repeat(6) {
        val nodes = ui.all()
        nodes.filter { it.viewIdResourceName == "wifi_ess_group" }.forEach { group ->
            fun texts(node: AccessibilityNodeInfo): List<String> = listOfNotNull(node.text?.toString()) +
                (0 until node.childCount).mapNotNull { node.getChild(it) }.flatMap(::texts)
            texts(group).firstOrNull { it in setOf("Home", "Office", tricky) }?.let { groupTitles += it }
        }
        if (nodes.any { it.text?.toString() == hiddenName }) hiddenBssids += nodes.count { it.text?.toString() == hiddenName }.toString()
        nodes.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        delay(400)
    }
    check(groupTitles == setOf("Home", "Office", tricky)) { "groups $groupTitles" }
    check("2" in hiddenBssids) { "two hidden single rows, saw $hiddenBssids" }
    marker("WIFI:ESS_GROUPS:UI_VERIFIED")
    repeat(8) {
        ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        delay(250)
    }

    for (format in WifiExportFormat.entries) try {
        pickedUri = CompletableDeferred()
        marker("WIFI:EXPORT:STEP:${format.name}:OPEN")
        ui.clickTag("wifi_export_open")
        ui.await { it.text?.toString() == context.getString(R.string.wifi_export_warning) }
        // The dialog is its own window/composition: no test tags as resource ids there, click by text.
        ui.clickText(context.getString(if (format == WifiExportFormat.CSV) R.string.lan_format_csv else R.string.lan_format_json))
        if (format == WifiExportFormat.CSV) { settle(); screenshot("wifi-export-dialog.png") }
        marker("WIFI:EXPORT:STEP:${format.name}:CONFIRM")
        ui.clickText(context.getString(R.string.wifi_export_confirm))
        saveInDocumentsUi(ui, marker)
        marker("WIFI:EXPORT:STEP:${format.name}:SAVED_IN_PICKER")
        val uri = withTimeout(20_000) { pickedUri.await() } ?: error("picker returned no document")
        check(pickedFormat == format)
        val now = System.currentTimeMillis()
        val text = exportWifiScan(scan, format, now, android.os.SystemClock.elapsedRealtime(), null)
        check(writeExportDocument(context, uri, text)) { "write failed" }
        val read = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        check(read == text) { "read-back differs" }
        val name = context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        check(name?.endsWith(".${format.extension}") == true) { "name $name" }
        when (format) {
            WifiExportFormat.CSV -> check(read.contains("\"Kavárna, \"\"U Lípy\"\"\nPatro 2\"") && read.contains("\"Acme, Inc.\"") &&
                read.lines().first().startsWith("time,ssid,bssid,vendor,band,channel,width_mhz,center_mhz"))
            WifiExportFormat.JSON -> {
                val rows = Json.parseToJsonElement(read).jsonObject.getValue("accessPoints").jsonArray
                check(rows.size == scan.size && rows.any { it.jsonObject["ssid"]?.jsonPrimitive?.content == tricky })
            }
        }
        marker("WIFI:EXPORT:${format.name}:SAF_FILE_VERIFIED:bytes=${read.encodeToByteArray().size}:name=$name")
        // Leave no synthetic file behind in the emulator's storage.
        check(DocumentsContract.deleteDocument(context.contentResolver, uri)) { "cleanup" }
        withTimeout(10_000) { while (ui.all().none { it.text?.toString() == groupsIdentity }) delay(100) }
    } catch (error: Throwable) {
        marker("WIFI:DIAG:NODES:" + ui.all().mapNotNull { node ->
            listOfNotNull(node.packageName?.toString()?.substringAfterLast('.'), node.viewIdResourceName, node.text?.toString()?.take(20),
                node.contentDescription?.toString()?.take(20), if (node.isEnabled) null else "disabled").joinToString("/").ifEmpty { null }
        }.joinToString("|").take(1500))
        screenshot("wifi-export-failure.png")
        throw error
    }

    // --- AC-004 walk card ------------------------------------------------------------------------
    val recorder = WalkRecorder()
    val roaming = RoamingDetector()
    val start = 1_000_000L
    recorder.start(start, System.currentTimeMillis())
    for (second in 0 until 30) {
        val t = start + second * 1_000L
        val lost = second in 12..13
        recorder.observeGateway(t, if (lost) null else 3.0, lost)
        val bssid = if (second < 15) "02:00:00:00:38:21" else "02:00:00:00:38:22"
        recorder.sample(t, -48 - second, bssid, if (second < 15) 1 else 36, 300, 280, roaming.observe(t, bssid, if (second < 15) 2412 else 5180))
    }
    val now = start + 30_000L
    val walkState: MutableState<WalkUiState> = mutableStateOf(WalkUiState(WalkStatus.RECORDING, start, recorder.summary(now)))
    val walkIdentity = "SYNTHETIC UI · walk log"
    instrumentation.runOnMainSync {
        activity.setContent {
            NetKitTheme {
                val walk by walkState
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal)
                        .semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(walkIdentity, style = MaterialTheme.typography.labelSmall)
                        WalkCard(walk, onStart = {}, onStop = {}, onMark = { recorder.mark(now, it) }, onExport = {}, onDiscard = {})
                    }
                }
            }
        }
    }
    instrumentation.mainThreadPass()
    ui.await { it.text?.toString() == walkIdentity }
    ui.await { it.text?.toString() == context.resources.getQuantityString(R.plurals.walk_recording, 30, "0:30", 30) }
    ui.clickTag("walk_mark")
    val editable = ui.await { it.isEditable }
    check(editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Chodba 2. patro, sever")
    }))
    delay(300)
    settle()
    screenshot("walk-mark-dialog.png")
    ui.clickText(context.getString(R.string.walk_mark_add))
    ui.await { it.text?.toString() == context.getString(R.string.walk_mark_added) }
    check(recorder.snapshot(now).events.any { it.kind == WalkEventKind.MARK && it.detail == "Chodba 2. patro, sever" })
    marker("WIFI:WALK:MARK:UI_VERIFIED")
    settle()
    screenshot("walk-recording.png")
    recorder.stop(now, WalkStopReason.USER)
    val summary = recorder.summary(now)!!
    check(summary.roamings == 1 && summary.gatewayLost == 2 && summary.gatewaySent == 30 && summary.marks == 1 && summary.minRssiDbm == -77)
    instrumentation.runOnMainSync { walkState.value = WalkUiState(WalkStatus.STOPPED, start, summary) }
    // The tag also exists while recording (expanded): wait for the recomposed, collapsed state instead of reading it at once.
    val toggle = scrollTo(ui) {
        it.viewIdResourceName == "walk_toggle" && (android.os.Build.VERSION.SDK_INT < 30 ||
            it.stateDescription?.toString() == context.getString(R.string.cell_detail_collapsed))
    }
    check(toggle.containsNode { it.className?.toString() == "android.widget.Button" })
    ui.clickTag("walk_toggle")
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        ui.await { it.viewIdResourceName == "walk_toggle" && it.stateDescription?.toString() == context.getString(R.string.cell_detail_expanded) }
    }
    ui.await { it.text?.toString() == context.getString(R.string.walk_stopped_user) }
    scrollTo(ui) { it.text?.toString() == context.getString(R.string.walk_summary_ping_loss_value, 2, 30) }
    scrollTo(ui) { it.viewIdResourceName == "walk_export" }
    scrollTo(ui) { it.text?.toString() == context.getString(R.string.walk_precision) }
    marker("WIFI:WALK:SUMMARY:UI_VERIFIED")
    settle()
    screenshot("walk-summary.png")
}

/** Finds a node, scrolling the first scrollable container forward (up to 12 pages) until it appears. */
private suspend fun scrollTo(ui: SshEvidenceUi, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
    repeat(12) {
        ui.all().firstOrNull(predicate)?.let { return it }
        ui.all().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        delay(300)
    }
    return ui.await(predicate)
}

private fun treeTexts(node: AccessibilityNodeInfo): List<String> = listOfNotNull(node.text?.toString(),
    node.contentDescription?.toString()) + (0 until node.childCount).mapNotNull { node.getChild(it) }.flatMap(::treeTexts)

/**
 * Drives the system DocumentsUI "create document" screen: presses Save (switching to Downloads
 * when the opened root does not accept new documents). Only the emulator's own storage is used.
 */
private suspend fun saveInDocumentsUi(ui: SshEvidenceUi, marker: (String) -> Unit) {
    fun isSave(node: AccessibilityNodeInfo) = node.text?.toString()?.equals("save", ignoreCase = true) == true ||
        node.viewIdResourceName?.endsWith(":id/button1") == true && node.packageName?.contains("documentsui") == true
    val save = withTimeout(20_000) {
        var found: AccessibilityNodeInfo? = null
        while (found == null) {
            found = ui.all().firstOrNull { isSave(it) && it.packageName?.contains("documentsui") == true }
            if (found == null) delay(200)
        }
        found
    }
    if (!save.isEnabled) {
        marker("WIFI:EXPORT:PICKER:SWITCH_TO_DOWNLOADS")
        ui.all().firstOrNull { it.contentDescription?.toString().equals("Show roots", ignoreCase = true) }?.let { ui.click(it) }
        delay(500)
        ui.all().firstOrNull { it.text?.toString() == "Downloads" }?.let { ui.click(it) }
        delay(800)
    }
    val enabled = withTimeout(10_000) {
        var found: AccessibilityNodeInfo? = null
        while (found == null) {
            found = ui.all().firstOrNull { isSave(it) && it.isEnabled && it.packageName?.contains("documentsui") == true }
            if (found == null) delay(200)
        }
        found
    }
    ui.click(enabled)
}
