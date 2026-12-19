package cz.netkit.app

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.ui.motion.rememberNetKitExit
import cz.netkit.app.ui.motion.rememberNetKitEnter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import android.content.res.Configuration
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.vector.ImageVector
import cz.netkit.shared.nav.navigationPlacement
import cz.netkit.shared.nav.NavigationPlacement
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.app.cellular.CellDetailViewModel
import cz.netkit.shared.nav.APP_TARGET_ACTION
import cz.netkit.shared.nav.APP_TARGET_EXTRA
import cz.netkit.shared.nav.AppTarget
import cz.netkit.app.speed.widget.SpeedAutostart
import cz.netkit.shared.nav.parseAppTarget
import cz.netkit.shared.nav.resolveAppTarget
import cz.netkit.shared.nav.TabPlace
import cz.netkit.shared.nav.settingsBackPlace
import cz.netkit.shared.nav.settingsOrigin
import cz.netkit.app.ui.LocalOpenSettings
import androidx.compose.runtime.CompositionLocalProvider
import cz.netkit.shared.wol.wolDeviceByKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.unit.dp
import cz.netkit.app.ui.NetKitIcons
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.wol.WolViewModel
import cz.netkit.app.diagnose.DiagnosisScreen
import cz.netkit.app.diagnose.DiagnosisViewModel
import cz.netkit.app.ui.about.AboutScreen
import cz.netkit.app.ui.about.OssLicensesScreen
import cz.netkit.app.update.UpdateDialog
import cz.netkit.app.update.UpdateCard
import cz.netkit.app.update.UpdateViewModel
import cz.netkit.app.wol.WolScreen
import cz.netkit.app.lan.LanViewModel
import cz.netkit.app.lan.LanScreen
import cz.netkit.app.wifi.WifiViewModel
import cz.netkit.app.wifi.WifiScreen
import cz.netkit.app.ssh.SshViewModel
import cz.netkit.app.ssh.SshScreen
import cz.netkit.app.speed.SIGNAL_SEGMENT_LIVE
import cz.netkit.app.speed.SIGNAL_SEGMENT_SPEED
import cz.netkit.app.speed.SignalHost
import cz.netkit.app.speed.SpeedTestViewModel
import cz.netkit.app.wifi.live.WifiLiveViewModel
import cz.netkit.app.lan.DevicesScreen
import cz.netkit.app.lan.LanDevicesViewModel
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.LanWolBridge
import cz.netkit.app.lan.LanRunChip
import cz.netkit.app.lan.runChip
import cz.netkit.app.lan.runKind
import cz.netkit.app.lan.keepsScreenOn
import cz.netkit.app.ui.KeepScreenOn
import cz.netkit.shared.lan.lanRunSurvivesNavigation
import cz.netkit.app.ui.SegmentedTabs
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import cz.netkit.app.ui.theme.NetKitTheme
import androidx.activity.compose.BackHandler
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.settings.SettingsScreen
import cz.netkit.app.settings.SettingsViewModel
import cz.netkit.shared.settings.tabBackTarget
import cz.netkit.shared.lan.PortAction
import cz.netkit.shared.lan.portUrl

class MainActivity : FragmentActivity() {
    private val wol by lazy { ViewModelProvider(this)[WolViewModel::class.java] }

    private val lan by lazy { ViewModelProvider(this)[LanViewModel::class.java] }
    private val wifi by lazy { ViewModelProvider(this)[WifiViewModel::class.java] }
    private val live by lazy { ViewModelProvider(this)[WifiLiveViewModel::class.java] }
    private val devices by lazy { ViewModelProvider(this)[LanDevicesViewModel::class.java] }
    private val speed by lazy { ViewModelProvider(this)[SpeedTestViewModel::class.java] }
    private val diagnosis by lazy { ViewModelProvider(this)[DiagnosisViewModel::class.java] }
    private val cellDetail by lazy { ViewModelProvider(this)[CellDetailViewModel::class.java] }

    private val ssh by lazy { ViewModelProvider(this)[SshViewModel::class.java] }
    private val update by lazy { ViewModelProvider(this)[UpdateViewModel::class.java] }
    private val settings by lazy { ViewModelProvider(this)[SettingsViewModel::class.java] }

    override fun onStop() {
        wifi.setScreenActive(false)
        if (!isChangingConfigurations || lan.state.value.tool == LanTool.NEIGHBORS) lan.cancelActive()
        if (!isChangingConfigurations) {
            wol.controller.cancelWake()
            wifi.cancelActive()
            // Both screens also stop themselves on pause; this covers a stop without composition.
            live.setActive(false)
            devices.setActive(false)
            speed.setActive(false)
            diagnosis.pause()
            ssh.onBackground()
            update.onBackground()
        }
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        ssh.onForeground()
        // Startup can show a dialog; later onStart checks only refresh the card (24 h).
        update.onForeground()
    }

    override fun onDestroy() {
        if (isFinishing) ssh.cancelActive()
        super.onDestroy()
    }

    /** Pending external navigation (zadání 36 §2.1); consumed by [NetKitApp] once applied. */
    private val navRequest = mutableStateOf<NavRequest?>(null)
    private var navSequence = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity (rotation, restored process) keeps its saved tab instead of replaying the intent.
        if (savedInstanceState == null) handleNavigation(intent)
        setContent { SettingsHost(settings, this) { NetKitApp(wol, lan, wifi, live, devices, ssh, speed, update,
            navRequest = navRequest.value, onNavigationConsumed = { navRequest.value = null }, settings = settings,
            cellDetail = cellDetail, diagnosis = diagnosis) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNavigation(intent)
    }

    /**
     * MainActivity is exported: any app may send [APP_TARGET_ACTION]. Only whitelisted targets are
     * accepted, record IDs must exist locally, and nothing runs without a further tap by the user.
     * Anything else (unknown target, missing record) opens the default tab.
     */
    private fun handleNavigation(intent: Intent?) {
        if (intent?.action != APP_TARGET_ACTION) return
        val raw = try { intent.getStringExtra(APP_TARGET_EXTRA) } catch (_: RuntimeException) { null } // malformed extras
        val target = parseAppTarget(raw)
        // Zadání 55 S4: a test starts only with the one-time token of the app's own SpeedWidgetLaunchActivity; any
        // other intent (this activity is exported) just opens the Speed segment. The token is consumed at once.
        val presented = if (target == AppTarget.Speed) try { intent.getStringExtra(SpeedAutostart.EXTRA) } catch (_: RuntimeException) { null } else null
        val startSpeed = presented != null && SpeedAutostart.consume(presented, System.currentTimeMillis())
        if (presented != null) intent.removeExtra(SpeedAutostart.EXTRA)
        val sequence = ++navSequence
        lifecycleScope.launch {
            val app = application as NetKitApplication
            var wolDeviceId: String? = null
            val resolved = when (target) {
                // SSH profiles and (zadání 55 S4, SSH widget) Telnet/USB console profiles share the target; both open a confirmation.
                is AppTarget.SshProfile -> resolveAppTarget(target, recordIds { app.sshStore.read().let { d -> d.profiles.map { it.id } + d.consoles.map { it.id } } }, null)
                // The target carries the opaque device key; the local ID never leaves the app.
                // An ambiguous key (two devices) opens nothing specific: default tab.
                is AppTarget.WolDevice -> recordIds { listOfNotNull(wolDeviceByKey(app.devices.load(), target.key)?.id) }
                    ?.singleOrNull()?.let { id -> wolDeviceId = id; target }
                else -> target
            }
            if (sequence == navSequence) navRequest.value = NavRequest(resolved, sequence, wolDeviceId, startSpeed = startSpeed && resolved == AppTarget.Speed)
        }
    }

    /** Unreadable store (corrupt, I/O) counts as "no such record". */
    private suspend fun recordIds(read: suspend () -> List<String>): List<String>? =
        try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}

/**
 * One external navigation request; null [target] means the default tab. [sequence] makes repeats distinct.
 * [wolDeviceId] is the local ID resolved from the opaque key of a WoL target.
 */
data class NavRequest(val target: AppTarget?, val sequence: Long, val wolDeviceId: String? = null,
    /** Zadání 55 S4: start the speed test (only after a valid one-time token of the Speed widget). */
    val startSpeed: Boolean = false)

/** Test tags keep the M1 names: Spektrum is the former Wi-Fi tab, Zařízení the former LAN tab. */
private enum class Destination(@param:StringRes val label: Int, val tag: String) {
    SIGNAL(R.string.tab_signal, "tab_signal"),
    SPECTRUM(R.string.tab_spectrum, "tab_wifi"),
    DEVICES(R.string.tab_devices, "tab_lan"),
    SSH(R.string.tab_ssh, "tab_ssh"),
    WOL(R.string.tab_wol, "tab_wol"),
}

private val Destination.icon: ImageVector get() = when (this) {
    Destination.SIGNAL -> NetKitIcons.Signal
    Destination.SPECTRUM -> NetKitIcons.Spectrum
    Destination.DEVICES -> NetKitIcons.Devices
    Destination.SSH -> NetKitIcons.Terminal
    Destination.WOL -> NetKitIcons.Power
}

@Composable
private fun SideNavigation(destination: Destination, onOpen: (Destination) -> Unit) {
    val colors = NetKitTheme.colors
    // Scaffold already applied system bar insets. Keep all destinations reachable on short windows.
    NavigationRail(modifier = Modifier.testTag("nav_rail"), containerColor = colors.navBackground,
        windowInsets = WindowInsets(0, 0, 0, 0)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Destination.entries.forEach { item ->
                NavigationRailItem(selected = destination == item, onClick = { onOpen(item) },
                    modifier = Modifier.testTag(item.tag), icon = { Icon(item.icon, null) },
                    label = { NavLabel(stringResource(item.label)) },
                    colors = NavigationRailItemDefaults.colors(selectedIconColor = colors.accent,
                        selectedTextColor = colors.text, indicatorColor = colors.accentSoft,
                        unselectedIconColor = colors.dim, unselectedTextColor = colors.muted))
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NetKitApp(wol: WolViewModel, lan: LanViewModel, wifi: WifiViewModel, live: WifiLiveViewModel,
    devices: LanDevicesViewModel, ssh: SshViewModel, speed: SpeedTestViewModel, update: UpdateViewModel,
    navRequest: NavRequest? = null, onNavigationConsumed: () -> Unit = {}, settings: SettingsViewModel? = null,
    cellDetail: CellDetailViewModel? = null, diagnosis: DiagnosisViewModel? = null) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var lanSegment by rememberSaveable { mutableIntStateOf(0) }
    var sshPrefillHost by rememberSaveable { mutableStateOf<String?>(null) }
    // Vlna 6 F1: a port action from the device detail prefills the port and may ask for a Telnet console form.
    var sshPrefillPort by rememberSaveable { mutableStateOf<Int?>(null) }
    var sshPrefillTelnet by rememberSaveable { mutableStateOf(false) }
    // From a pinned shortcut: the profile whose connect confirmation is shown (never connects by itself).
    var sshConnectId by rememberSaveable { mutableStateOf<String?>(null) }
    // From a pinned shortcut or the widget: the WoL device to highlight with its "Wake" button.
    var wolHighlightId by rememberSaveable { mutableStateOf<String?>(null) }
    // Zadání 55 S4: a request to show a segment of Přehled (sequence to segment): Rychlost from the Speed widget,
    // Živě from the "Signál Wi-Fi" tile and shortcut (revize 69 V3), whatever segment the user left open.
    var signalSegmentRequest by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var diagnosisOpen by rememberSaveable { mutableStateOf(false) }
    fun startDiagnosis() {
        val current = live.state.value
        diagnosis?.start(current.internetLatency.target ?: cz.netkit.shared.wifi.LIVE_DEFAULT_INTERNET_TARGET, current.dns.name)
        diagnosisOpen = true
    }
    // Any tab tap, Přehled included, closes its subscreens.
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    // Open-source licences, a subscreen of About; closed together with About.
    var licensesOpen by rememberSaveable { mutableStateOf(false) }
    // Settings (zadání 46), a subscreen of Přehled like About; back returns to where it was opened from.
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // Zadání 74: the tab (and Zařízení segment) Settings was opened from; null tab = Přehled or About.
    var settingsFromTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var settingsFromSegment by rememberSaveable { mutableIntStateOf(0) }
    val updateState by update.state.collectAsStateWithLifecycle()
    updateState.dialog?.let { info ->
        UpdateDialog(info, onClose = update::closeDialog, onDismissVersion = { update.dismiss(info) })
    }
    val destination = Destination.entries[selectedTab]
    val savedTabs = rememberSaveableStateHolder()
    val sshState by ssh.state.collectAsStateWithLifecycle()
    val lanState by lan.state.collectAsStateWithLifecycle()
    // Revize vlny 6 (P2): switching tabs removes LanScreen and its KeepScreenOn; a ping/TCP ping that keeps running
    // holds the display here instead (same user setting). Holders on the view are counted, so this one and
    // LanScreen's never clear each other; in Tools only LanScreen holds it.
    KeepScreenOn(lanState.keepsScreenOn && lanRunSurvivesNavigation(lanState.runKind) &&
        !(destination == Destination.DEVICES && lanSegment == 1))
    val context = LocalContext.current
    val wolState by wol.controller.state.collectAsStateWithLifecycle()
    val divider = NetKitTheme.colors.divider
    fun open(target: Destination) {
        // Vlna 6 F4: a running ping/TCP ping survives the switch (chip in the top bar); onStop still stops it.
        if (selectedTab != target.ordinal) { lan.cancelForNavigation(); wifi.cancelActive() }
        selectedTab = target.ordinal
        if (diagnosisOpen) diagnosis?.close()
        diagnosisOpen = false
        aboutOpen = false
        licensesOpen = false
        backupOpen = false
        settingsOpen = false
        settingsFromTab = null
        if (target != Destination.WOL) wolHighlightId = null
    }
    /** Within Přehled keep the underlying screen. From another tab use the ordinary switch and remember its origin. */
    fun openSettings() {
        val origin = settingsOrigin(TabPlace(selectedTab, lanSegment))
        if (origin != null) open(Destination.SIGNAL)
        settingsOpen = true
        settingsFromTab = origin?.tab
        settingsFromSegment = origin?.lanSegment ?: 0
    }
    fun closeSettings() {
        val back = settingsBackPlace(settingsFromTab?.let { TabPlace(it, settingsFromSegment) }, Destination.entries.size)
        if (back == null) settingsOpen = false
        else { open(Destination.entries[back.tab]); lanSegment = back.lanSegment }
    }
    LaunchedEffect(navRequest) {
        val request = navRequest ?: return@LaunchedEffect
        when (val target = request.target) {
            null -> open(Destination.SIGNAL)
            AppTarget.Signal -> {
                open(Destination.SIGNAL)
                signalSegmentRequest = request.sequence to SIGNAL_SEGMENT_LIVE
            }
            AppTarget.Spectrum -> {
                wifi.onExternalSpectrumOpen()
                open(Destination.SPECTRUM)
            }
            // Speed widget (zadání 55 S4): the Rychlost segment; the test starts only with the verified token.
            AppTarget.Speed -> {
                open(Destination.SIGNAL)
                signalSegmentRequest = request.sequence to SIGNAL_SEGMENT_SPEED
                if (request.startSpeed) speed.startFromWidget()
            }
            // SSH session notification (zadání 42): the tab only, never a session action.
            AppTarget.Ssh -> open(Destination.SSH)
            is AppTarget.LanTools -> {
                open(Destination.DEVICES)
                lan.openTool(LanTool.valueOf(target.tool.name))
                lanSegment = 1
            }
            is AppTarget.SshProfile -> { ssh.access.leave(); open(Destination.SSH); sshConnectId = target.id }
            is AppTarget.WolDevice -> { open(Destination.WOL); wolHighlightId = request.wolDeviceId }
        }
        onNavigationConsumed()
    }
    // Predictive back (zadání 46 §2): another tab goes back to Přehled. Registered before the screens,
    // so their own handlers (subscreens, editors, details, dialogs) take precedence.
    BackHandler(enabled = tabBackTarget(selectedTab) != null) { tabBackTarget(selectedTab)?.let { open(Destination.entries[it]) } }
    var terminalVisible by remember { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val windowWidthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value.toInt() }
    val placement = navigationPlacement(windowWidthDp, landscape, destination == Destination.SSH && terminalVisible)
    Scaffold(
        modifier = Modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        containerColor = NetKitTheme.colors.background,
        topBar = {
            val sshPending = destination != Destination.SSH && (sshState.hostChallenge != null || sshState.authChallenge != null)
            // Vlna 6 F4: chip of a ping that keeps running while another tab or the Devices segment is shown.
            // Hidden over a landscape terminal, which needs the full height (the ping keeps running).
            val runChip = lanState.runChip()?.takeIf { (destination != Destination.DEVICES || lanSegment != 1) &&
                !(destination == Destination.SSH && terminalVisible && landscape) }
            if (sshPending || runChip != null) {
                Column(Modifier.statusBarsPadding().padding(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (sshPending) {
                        StatusBanner(stringResource(R.string.ssh_prompt_pending))
                        TextButton(onClick = { open(Destination.SSH) }, modifier = Modifier.testTag("ssh_pending_open")) {
                            Text(stringResource(R.string.ssh_open_pending))
                        }
                    }
                    runChip?.let { chip ->
                        LanRunChip(chip, onOpen = { open(Destination.DEVICES); lan.openTool(lanState.tool); lanSegment = 1 }, onStop = lan::cancelActive)
                    }
                }
            }
        },
        bottomBar = {
            if (placement == NavigationPlacement.BOTTOM) NavigationBar(
                // A hairline instead of elevation keeps the flat M3 layers (docs/design.md §5).
                Modifier.testTag("nav_bottom").drawBehind { drawLine(divider, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
                containerColor = NetKitTheme.colors.navBackground, tonalElevation = 0.dp,
            ) {
                Destination.entries.forEach { item ->
                    NavigationBarItem(
                        modifier = Modifier.testTag(item.tag),
                        selected = destination == item,
                        onClick = { open(item) },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { NavLabel(stringResource(item.label)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = NetKitTheme.colors.accent, selectedTextColor = NetKitTheme.colors.text,
                            indicatorColor = NetKitTheme.colors.accentSoft,
                            unselectedIconColor = NetKitTheme.colors.dim, unselectedTextColor = NetKitTheme.colors.muted,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (placement == NavigationPlacement.RAIL) SideNavigation(destination, ::open)
            val screen = Modifier.fillMaxSize()
            val enter = rememberNetKitEnter(); val exit = rememberNetKitExit()
            // Zadání 74: while Přehled fades out, its content keeps Settings. Otherwise a return straight to another tab
            // would compose SignalHost for the fade and start the live sampling.
            val settingsShown = remember { booleanArrayOf(settingsOpen) }
            if (destination == Destination.SIGNAL) settingsShown[0] = settingsOpen
            val settingsEntry = remember<() -> Unit> { { openSettings() } } // one instance: the local is static
            CompositionLocalProvider(LocalOpenSettings provides settingsEntry.takeIf { settings != null }) {
            AnimatedContent(destination, transitionSpec = { enter togetherWith exit }, label = "tab") { shown ->
                savedTabs.SaveableStateProvider(shown.name) {
                    when (shown) {
                        Destination.SIGNAL -> if (settingsOpen && backupOpen)
                            cz.netkit.app.backup.BackupScreen(ssh, canClose = {
                                ssh.canCloseForRestore() && !speed.state.value.running && !devices.state.value.scan.running &&
                                    !lan.state.value.busy && live.state.value.walk.status != cz.netkit.shared.wifi.WalkStatus.RECORDING &&
                                    with(wol.controller.state.value) { !saving && sendingDeviceId == null && draft == null }
                            }, onBack = { backupOpen = false }, screen)
                            else if (settingsShown[0] && settings != null)
                                SettingsScreen(settings, update, live, speed, devices, lan, onBack = ::closeSettings, screen, onBackup = { backupOpen = true })
                            else if (aboutOpen && licensesOpen) OssLicensesScreen(onBack = { licensesOpen = false }, screen)
                            else if (aboutOpen) AboutScreen(update, onBack = { aboutOpen = false }, onOpenLicenses = { licensesOpen = true },
                                onOpenSettings = { settingsOpen = true }, screen)
                            else if (diagnosisOpen && diagnosis != null) DiagnosisScreen(diagnosis, ::startDiagnosis,
                                onBack = { diagnosis.close(); diagnosisOpen = false }, screen)
                            else SignalHost(live, speed, screen, segmentRequest = signalSegmentRequest,
                                onSegmentShown = { signalSegmentRequest = null },
                                updateCard = updateState.card?.let { info -> { UpdateCard(info, onDismiss = { update.dismiss(info) }) } },
                                onOpenAbout = { aboutOpen = true }, onOpenSettings = { settingsOpen = true }.takeIf { settings != null },
                                onDiagnose = if (diagnosis != null) ::startDiagnosis else null, cellDetail = cellDetail, onRdap = { target ->
                                    if (lan.state.value.busy) {
                                        Toast.makeText(context, R.string.diag_rdap_busy, Toast.LENGTH_SHORT).show()
                                    } else {
                                        open(Destination.DEVICES)
                                        lanSegment = 1
                                        lan.tool(LanTool.RDAP)
                                        lan.diagnosticInput(target)
                                    }
                                })
                        Destination.SPECTRUM -> WifiScreen(wifi, screen)
                        Destination.DEVICES -> Column(screen) {
                            SegmentedTabs(listOf(stringResource(R.string.lan_segment_devices), stringResource(R.string.lan_segment_tools)),
                                // Leaving Tools stops its run, as leaving the tab does, so the two scanners never overlap.
                                lanSegment, { segment ->
                                    if (segment != lanSegment) {
                                        if (segment == 1) lan.showDirectory() else lan.cancelForNavigation()
                                        lanSegment = segment
                                    }
                                },
                                Modifier.padding(horizontal = Spacing.normal, vertical = Spacing.small),
                                testTags = listOf("lan_segment_devices", "lan_segment_tools"))
                            val prefillSsh: (String) -> Unit = { address ->
                                sshPrefillHost = address; sshPrefillPort = null; sshPrefillTelnet = false; open(Destination.SSH)
                            }
                            if (lanSegment == 0) DevicesScreen(devices,
                                onTrace = { address -> lan.host(address); lan.tool(LanTool.TRACE); lanSegment = 1 },
                                onSsh = prefillSsh,
                                modifier = Modifier.weight(1f),
                                // WoL from the device detail (zadání 36 §2.7): wake a saved device or open a prefilled form.
                                wol = LanWolBridge(wolState, onWake = wol.controller::wake,
                                    onAdd = { draft -> wol.add(draft); if (wol.controller.state.value.draft != null) open(Destination.WOL) }),
                                onPortAction = { address, port, action ->
                                    when (action) {
                                        PortAction.SSH, PortAction.TELNET -> {
                                            sshPrefillHost = address; sshPrefillPort = port; sshPrefillTelnet = action == PortAction.TELNET
                                            open(Destination.SSH)
                                        }
                                        PortAction.TCP_PING -> { lan.tool(LanTool.TCP_PING); lan.host(address); lan.tcpPort(port.toString()); lanSegment = 1 }
                                        PortAction.WEB_TLS -> portUrl(address, port)?.let { url ->
                                            lan.tool(LanTool.WEB); lan.diagnosticInput(url); lanSegment = 1
                                        }
                                        // Browser actions are handled inside the device detail.
                                        PortAction.OPEN_HTTP, PortAction.OPEN_HTTPS -> Unit
                                    }
                                })
                            else LanScreen(lan, Modifier.weight(1f), onSsh = prefillSsh)
                        }
                        Destination.SSH -> SshScreen(ssh, screen, prefillHost = sshPrefillHost, prefillPort = sshPrefillPort, prefillTelnet = sshPrefillTelnet,
                            onPrefillConsumed = { sshPrefillHost = null; sshPrefillPort = null; sshPrefillTelnet = false },
                            connectProfileId = sshConnectId, onConnectRequestConsumed = { sshConnectId = null },
                            landscape = landscape, onTerminalVisible = { terminalVisible = it })
                        Destination.WOL -> WolScreen(wol, screen, highlightId = wolHighlightId)
                    }
                }
            }
            }
        }
    }
}

/** Largest font scale the bottom-navigation label follows; beyond it the label stops growing. */
private const val NAV_MAX_FONT_SCALE = 1.15f

/**
 * Bottom-navigation label (`nav` role): one line, never ellipsized. It grows with the system font
 * scale only up to [NAV_MAX_FONT_SCALE] (size × min(fontScale, 1.15)); a label that still does not
 * fit its item is shrunk step by step down to 80 % of that size.
 */
@Composable
private fun NavLabel(text: String) {
    val density = LocalDensity.current
    val color = LocalContentColor.current
    val base = NetKitType.nav
    val scale = density.fontScale.coerceAtMost(NAV_MAX_FONT_SCALE)
    // Converted from dp, so the sp value already contains the capped scale (also with non-linear scaling).
    val max = with(density) { (base.fontSize.value * scale).dp.toSp() }
    val min = with(density) { (base.fontSize.value * scale * 0.8f).dp.toSp() }
    val lineHeight = with(density) { (base.lineHeight.value * scale).dp.toSp() }
    BasicText(
        text, style = base.copy(fontSize = max, lineHeight = lineHeight), color = { color },
        maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = min, maxFontSize = max, stepSize = 0.25.sp),
    )
}
