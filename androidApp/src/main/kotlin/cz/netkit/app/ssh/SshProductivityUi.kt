@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cz.netkit.app.ssh

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.ssh.*
import java.util.UUID
import kotlinx.serialization.json.Json

/** Entry card on the profile list, same layout as the key card. */
@Composable
internal fun SnippetCard(state: SshUiState, onOpen: () -> Unit) {
    val count = state.data.snippets.size
    Panel(Modifier.testTag("ssh_snippets"), padding = 0.dp, onClick = onOpen) {
        ListRow(stringResource(R.string.ssh_snippets),
            if (count == 0) stringResource(R.string.ssh_snippets_card_empty) else pluralStringResource(R.plurals.ssh_snippets_card_count, count, count),
            NetKitIcons.Document, modifier = Modifier.padding(horizontal = Spacing.normal, vertical = Spacing.tiny)) {
            Icon(NetKitIcons.ChevronRight, null, Modifier.size(18.dp), tint = NetKitTheme.colors.dim)
        }
    }
}

/** Snippet list with an inline editor. A text that looks like a credential needs an explicit second confirmation. */
@Composable
internal fun SnippetManager(state: SshUiState, viewModel: SshViewModel, onClose: () -> Unit) {
    var editingJson by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = remember(editingJson) { editingJson?.let { Json.decodeFromString<SshSnippet>(it) } }
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var text by rememberSaveable(editing?.id) { mutableStateOf(editing?.text.orEmpty()) }
    var sendEnter by rememberSaveable(editing?.id) { mutableStateOf(editing?.sendEnter ?: true) }
    var scope by rememberSaveable(editing?.id) { mutableStateOf(editing?.profileId) }
    var deleting by remember { mutableStateOf<SshSnippet?>(null) }
    var secretWarning by remember { mutableStateOf<SshSnippet?>(null) }
    val colors = NetKitTheme.colors
    val reset = { editingJson = null; name = ""; text = ""; sendEnter = true; scope = null }
    BackHandler { if (editing != null) reset() else onClose() }
    val draft = SshSnippet(editing?.id ?: "draft", name.trim(), text, sendEnter, scope)
    val full = editing == null && state.data.snippets.size >= SSH_MAX_SNIPPETS
    val duplicate = draft.name.isNotEmpty() && snippetNameTaken(state.data, draft)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        item { SubscreenHeader(stringResource(R.string.ssh_snippets), onBack = { if (editing != null) reset() else onClose() }) }
        item {
            Panel {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    SshField(name, { name = it.take(SSH_SNIPPET_NAME_LIMIT) }, R.string.ssh_snippet_name)
                    OutlinedTextField(text, { value -> text = value.take(SSH_SNIPPET_TEXT_LIMIT) }, label = { Text(stringResource(R.string.ssh_snippet_text)) },
                        textStyle = FieldMono, shape = NetKitShape.nested, colors = netKitFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("ssh_snippet_text"))
                    CheckRow(sendEnter, stringResource(R.string.ssh_snippet_send_enter)) { sendEnter = it }
                    Text(stringResource(R.string.ssh_snippet_scope_label), style = NetKitType.label, color = colors.muted)
                    ChoiceRow(scope == null, stringResource(R.string.ssh_snippet_scope_all), onClick = { scope = null })
                    state.data.profiles.forEach { profile ->
                        ChoiceRow(scope == profile.id, stringResource(R.string.ssh_snippet_scope_profile, profile.name), onClick = { scope = profile.id })
                    }
                    Hint(stringResource(if (full) R.string.ssh_snippet_limit else R.string.ssh_snippet_hint))
                    if (name.isNotEmpty() && text.isNotEmpty() && !draft.copy(id = "draft").valid()) Hint(stringResource(R.string.ssh_snippet_invalid))
                    if (duplicate) Box(Modifier.testTag("ssh_snippet_duplicate")) { StatusBanner(stringResource(R.string.ssh_snippet_duplicate), StatusKind.WARNING) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        PrimaryButton(stringResource(if (editing == null) R.string.ssh_snippet_add else R.string.ssh_save), small = true,
                            enabled = draft.copy(id = "draft").valid() && !duplicate && !state.busy && !full, modifier = Modifier.testTag("ssh_snippet_save"),
                            onClick = {
                                val snippet = draft.copy(id = editing?.id ?: UUID.randomUUID().toString())
                                if (snippetLooksSecret(snippet.text)) secretWarning = snippet
                                else viewModel.saveSnippet(snippet) { reset() }
                            })
                        if (editing != null) NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = reset)
                    }
                }
            }
        }
        if (state.data.snippets.isEmpty()) item { Panel { EmptyState(stringResource(R.string.ssh_snippet_empty), NetKitIcons.Document) } }
        items(state.data.snippets, key = { it.id }) { snippet ->
            Panel {
                Text(snippet.name, style = NetKitType.panelTitle, color = colors.text)
                Text(snippet.text + if (snippet.sendEnter) " ⏎" else "", style = NetKitType.addressFor(NetKitType.label), color = colors.muted,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                snippet.profileId?.let { id -> state.data.profiles.find { it.id == id } }?.let {
                    Tag(stringResource(R.string.ssh_snippet_scope_profile, it.name), Tone.NEUTRAL)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    TonalButton(stringResource(R.string.ssh_edit), small = true, enabled = !state.busy,
                        onClick = { editingJson = Json.encodeToString(snippet) })
                    DangerTextButton(stringResource(R.string.ssh_delete), enabled = !state.busy) { deleting = snippet }
                }
            }
        }
    }
    deleting?.let { snippet -> ConfirmDialog(stringResource(R.string.ssh_snippet_delete, snippet.name), onCancel = { deleting = null }) {
        viewModel.deleteSnippet(snippet.id); deleting = null
        if (editing?.id == snippet.id) reset()
    } }
    secretWarning?.let { snippet ->
        NetKitDialog(onDismiss = { secretWarning = null }, title = stringResource(R.string.ssh_snippet_secret_title),
            text = { Box(Modifier.testTag("ssh_snippet_secret_warning")) { StatusBanner(stringResource(R.string.ssh_snippet_secret_warning), StatusKind.WARNING) } },
            confirm = { PrimaryButton(stringResource(R.string.ssh_snippet_save_anyway), small = true, modifier = Modifier.testTag("ssh_snippet_save_anyway"),
                onClick = { viewModel.saveSnippet(snippet) { reset() }; secretWarning = null }) },
            dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = { secretWarning = null }) })
    }
}

/** Horizontal snippet bar above the terminal keys; sends through the normal bounded write queue. */
@Composable
internal fun SnippetBar(snippets: List<SshSnippet>, enabled: Boolean, onSend: (SshSnippet) -> Unit) {
    if (snippets.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()).testTag("ssh_snippet_bar"), horizontalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        snippets.forEach { snippet ->
            val label = stringResource(R.string.ssh_snippet_send, snippet.name)
            KeyPill(snippet.name, { onSend(snippet) }, enabled = enabled, width = 64.dp,
                modifier = Modifier.testTag("ssh_snippet_${snippet.id}").semantics { contentDescription = label })
        }
    }
}

/** Active forwards of a session: loopback address, target, state, copy action. */
@Composable
internal fun SessionForwards(session: SshSessionState, access: SshAccess, expanded: Boolean, setExpanded: (Boolean) -> Unit) {
    if (session.forwards.isEmpty()) return
    val context = LocalContext.current
    val colors = NetKitTheme.colors
    val problems = session.forwards.count { it.state != SshForwardState.ACTIVE }
    val openSocks = session.forwards.any { it.kind == SshForwardKind.DYNAMIC && it.state == SshForwardState.ACTIVE && it.credentials == null }
    // Review of 41 (P2): up to 8× -L and -D above the terminal must not eat its height (with the keyboard
    // open the terminal would get 0 px). One summary line; details on demand in a bounded, scrolled panel.
    // Details and the keyboard exclude each other: typing collapses them, opening them closes the keyboard.
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) { if (imeVisible) setExpanded(false) }
    val view = LocalView.current
    Column(Modifier.fillMaxWidth().testTag("ssh_forwards"), verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        Row(Modifier.fillMaxWidth().clickable {
                if (expanded) setExpanded(false)
                else access.protect {
                    context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(view.windowToken, 0)
                    setExpanded(true)
                }
            }.padding(vertical = Spacing.tiny).testTag("ssh_forwards_toggle"),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.ssh_forwards_summary, session.forwards.size, session.forwards.size),
                Modifier.weight(1f), style = NetKitType.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (problems > 0) Tag(pluralStringResource(R.plurals.ssh_forwards_problems, problems, problems), Tone.ERR, dot = true)
            // The open-SOCKS warning stays visible even when collapsed (security, zadání 41).
            if (openSocks) Tag(stringResource(R.string.ssh_forwards_socks_open_tag), Tone.WARN, dot = true)
            Icon(if (expanded) NetKitIcons.Minus else NetKitIcons.Expand,
                contentDescription = stringResource(if (expanded) R.string.ssh_forwards_collapse else R.string.ssh_forwards_expand),
                tint = colors.muted, modifier = Modifier.size(18.dp))
        }
        if (expanded) Column(Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState()).testTag("ssh_forwards_details"),
            verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
            session.forwards.forEach { forward -> ForwardDetail(forward, context, access) }
        }
    }
}

@Composable
internal fun ForwardDetail(forward: SshForwardStatus, context: android.content.Context, access: SshAccess) {
    val colors = NetKitTheme.colors
    val (stateText, tone) = when (forward.state) {
        SshForwardState.ACTIVE -> R.string.ssh_forward_active to Tone.OK
        SshForwardState.PORT_IN_USE -> R.string.ssh_forward_port_in_use to Tone.ERR
        SshForwardState.FAILED -> R.string.ssh_forward_failed to Tone.ERR
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.tiny), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(if (forward.kind == SshForwardKind.DYNAMIC) stringResource(R.string.ssh_forward_socks, forward.localAddress)
            else "${forward.localAddress} → ${forward.target}", style = NetKitType.addressFor(NetKitType.label), color = colors.text)
        Tag(stringResource(stateText), tone, dot = true, modifier = Modifier.testTag("ssh_forward_state_${forward.localPort}"))
        if (forward.state == SshForwardState.ACTIVE) NeutralButton(stringResource(R.string.ssh_forward_copy, forward.localAddress), small = true,
            modifier = Modifier.testTag("ssh_forward_copy_${forward.localPort}"), onClick = { copyText(context, forward.localAddress) })
    }
    forward.credentials?.let { login ->
        // Shown only while the session runs; generated per session and never stored.
        FlowRow(Modifier.fillMaxWidth().testTag("ssh_socks_login"), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.tiny), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ssh_forward_socks_login, login.username, login.password),
                style = NetKitType.addressFor(NetKitType.label), color = colors.muted)
            NeutralButton(stringResource(R.string.ssh_forward_socks_copy_password), small = true,
                onClick = { access.protect { copyText(context, login.password, sensitive = true) } })
        }
    }
    if (forward.kind == SshForwardKind.DYNAMIC && forward.state == SshForwardState.ACTIVE && forward.credentials == null)
        StatusBanner(stringResource(R.string.ssh_forward_socks_open_warning), StatusKind.WARNING)
}

/** Recording indicator and the reason a log stopped by itself. */
@Composable
internal fun SessionLogStatus(session: SshSessionState, viewModel: SshViewModel) {
    if (session.logging) Box(Modifier.testTag("ssh_log_active")) { Tag(stringResource(R.string.ssh_log_active), Tone.WARN, dot = true) }
    session.logStop?.let { reason ->
        val (text, kind) = when (reason) {
            SshLogStop.LIMIT -> R.string.ssh_log_stopped_limit to StatusKind.WARNING
            SshLogStop.WRITE_FAILED -> R.string.ssh_log_stopped_failed to StatusKind.ERROR
            SshLogStop.OVERFLOW -> R.string.ssh_log_stopped_overflow to StatusKind.WARNING
            SshLogStop.USER, SshLogStop.SESSION_ENDED -> R.string.ssh_log_stopped to StatusKind.INFO
        }
        Column(Modifier.testTag("ssh_log_stopped"), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            StatusBanner(stringResource(text), kind)
            NeutralButton(stringResource(R.string.ssh_ok), small = true, onClick = { viewModel.dismissLogStop(session.id) })
        }
    }
}

/** Editable jump/forwarding settings of the profile form; every value is saveable (none is a secret). */
internal class ProfileRouting(jumpState: MutableState<String?>, private val forwardsState: MutableState<String>,
    dynamicEnabledState: MutableState<Boolean>, dynamicPortState: MutableState<String>, dynamicNoAuthState: MutableState<Boolean>,
    localPortState: MutableState<String>, targetHostState: MutableState<String>, targetPortState: MutableState<String>) {
    var localPort by localPortState
    var targetHost by targetHostState
    var targetPort by targetPortState
    val hasPendingForward get() = localPort.isNotEmpty() || targetPort.isNotEmpty() || targetHost != "127.0.0.1"
    var jump: String? by jumpState
    var forwards: List<SshLocalForward>
        get() = Json.decodeFromString(forwardsState.value)
        set(value) { forwardsState.value = Json.encodeToString(value) }
    var dynamicEnabled: Boolean by dynamicEnabledState
    var dynamicPort: String by dynamicPortState
    var dynamicNoAuth: Boolean by dynamicNoAuthState
    fun apply(profile: SshProfile): SshProfile = profile.copy(jumpProfileId = jump, localForwards = forwards,
        dynamicForwardPort = if (dynamicEnabled) dynamicPort.toIntOrNull() ?: -1 else null,
        dynamicForwardNoAuth = dynamicEnabled && dynamicNoAuth)
}

@Composable
internal fun rememberProfileRouting(original: SshProfile): ProfileRouting {
    val jump = rememberSaveable(original.id) { mutableStateOf(original.jumpProfileId) }
    val forwards = rememberSaveable(original.id) { mutableStateOf(Json.encodeToString(original.localForwards)) }
    val enabled = rememberSaveable(original.id) { mutableStateOf(original.dynamicForwardPort != null) }
    val port = rememberSaveable(original.id) { mutableStateOf(original.dynamicForwardPort?.toString() ?: "1080") }
    val noAuth = rememberSaveable(original.id) { mutableStateOf(original.dynamicForwardNoAuth) }
    val localPort = rememberSaveable(original.id) { mutableStateOf("") }
    val targetHost = rememberSaveable(original.id) { mutableStateOf("127.0.0.1") }
    val targetPort = rememberSaveable(original.id) { mutableStateOf("") }
    return remember(original.id) { ProfileRouting(jump, forwards, enabled, port, noAuth, localPort, targetHost, targetPort) }
}

/** Jump host choice and -L/-D rules inside the profile form. */
@Composable
internal fun ProfileRoutingFields(draft: SshProfile, data: SshData, routing: ProfileRouting) {
    val colors = NetKitTheme.colors
    val candidates = data.jumpCandidates(draft)
    Text(stringResource(R.string.ssh_jump_host), style = NetKitType.panelTitle, color = colors.text)
    Column(Modifier.testTag("ssh_jump_choices")) {
        ChoiceRow(routing.jump == null, stringResource(R.string.ssh_jump_none), onClick = { routing.jump = null })
        candidates.forEach { candidate ->
            ChoiceRow(routing.jump == candidate.id, stringResource(R.string.ssh_jump_via, candidate.name),
                onClick = { routing.jump = candidate.id }, modifier = Modifier.testTag("ssh_jump_${candidate.id}"))
        }
    }
    if (routing.jump != null && candidates.none { it.id == routing.jump }) StatusBanner(stringResource(R.string.ssh_jump_missing), StatusKind.WARNING)
    Hint(stringResource(R.string.ssh_jump_hint))
    HorizontalDivider(thickness = 1.dp, color = colors.divider)
    Text(stringResource(R.string.ssh_forwards), style = NetKitType.panelTitle, color = colors.text)
    routing.forwards.forEach { rule ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("127.0.0.1:${rule.localPort} → ${rule.target}", Modifier.weight(1f), style = NetKitType.addressFor(NetKitType.label), color = colors.text)
            val label = stringResource(R.string.ssh_forward_remove, "${rule.localPort}")
            IconButton(onClick = { routing.forwards = routing.forwards - rule }, modifier = Modifier.semantics { contentDescription = label }) {
                Icon(NetKitIcons.Close, null, Modifier.size(18.dp), tint = colors.muted)
            }
        }
    }
    if (routing.forwards.isNotEmpty()) StatusBanner(stringResource(R.string.ssh_forward_local_warning), StatusKind.WARNING)
    if (routing.forwards.size < SSH_MAX_LOCAL_FORWARDS) {
        val rule = SshLocalForward(routing.localPort.toIntOrNull() ?: 0, routing.targetHost.trim(), routing.targetPort.toIntOrNull() ?: 0)
        val usedPorts = routing.forwards.map { it.localPort } + listOfNotNull(routing.dynamicPort.toIntOrNull().takeIf { routing.dynamicEnabled })
        val addable = rule.valid() && rule.localPort !in usedPorts
        SshField(routing.localPort, { routing.localPort = it.filter(Char::isDigit).take(5) }, R.string.ssh_forward_local_port, number = true, mono = true)
        SshField(routing.targetHost, { routing.targetHost = it.take(253) }, R.string.ssh_forward_host, mono = true)
        SshField(routing.targetPort, { routing.targetPort = it.filter(Char::isDigit).take(5) }, R.string.ssh_forward_port, number = true, mono = true)
        if ((routing.localPort.isNotEmpty() && routing.targetPort.isNotEmpty()) && !addable) Hint(stringResource(R.string.ssh_forward_invalid))
        NeutralButton(stringResource(R.string.ssh_forward_add), small = true, enabled = addable, modifier = Modifier.testTag("ssh_forward_add"),
            onClick = {
                routing.forwards = routing.forwards + rule
                routing.localPort = ""
                routing.targetHost = "127.0.0.1"
                routing.targetPort = ""
            })
    }
    CheckRow(routing.dynamicEnabled, stringResource(R.string.ssh_forward_dynamic)) { routing.dynamicEnabled = it }
    if (routing.dynamicEnabled) {
        SshField(routing.dynamicPort, { routing.dynamicPort = it.filter(Char::isDigit).take(5) }, R.string.ssh_forward_dynamic_port, number = true, mono = true)
        Hint(stringResource(R.string.ssh_forward_dynamic_hint))
        CheckRow(routing.dynamicNoAuth, stringResource(R.string.ssh_forward_dynamic_no_auth)) { routing.dynamicNoAuth = it }
        if (routing.dynamicNoAuth) StatusBanner(stringResource(R.string.ssh_forward_socks_open_warning), StatusKind.WARNING)
    }
    Hint(stringResource(R.string.ssh_forward_hint))
}
