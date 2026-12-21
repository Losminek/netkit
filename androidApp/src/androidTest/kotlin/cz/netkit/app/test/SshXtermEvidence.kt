package cz.netkit.app.test

import android.app.Instrumentation
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.ssh.SshViewModel
import cz.netkit.shared.ssh.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Background colour of [column] in [row]: runs cover the row cell by cell (wide characters count twice). */
private fun TerminalRow.backgroundAt(column: Int): Int {
    var start = 0
    for (run in runs) { if (column < start + run.columns) return run.background; start += run.columns }
    error("column $column outside row")
}

/**
 * Zadání 43, AC-002: real SSH session (app UI, JSch, PTY xterm-256color) against the loopback fixture. The fixture
 * sends canned printf-equivalent output (256 SGR 48;5 swatches, truecolor, attributes) and a full-screen demo
 * (alternate screen, OSC 2 title, DEC line drawing, scroll region, wide characters); the app's terminal snapshot
 * must match cell by cell and the primary screen must come back after leaving the alternate screen.
 */
suspend fun sshXtermEvidence(test: Instrumentation, app: M1TestApplication, config: JsonObject,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val server = config.getValue("server").jsonObject
    val credential = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content
    val profile = SshProfile("m1-xterm-profile", "M1 xterm fixture", "10.0.2.2", 22222,
        server.getValue("username").jsonPrimitive.content, secretRef = "ui-password")
    val snippets = listOf("colors", "alt", "main").map { SshSnippet("xterm-$it", it, "netkit-xterm-$it", sendEnter = true) }
    withContext(Dispatchers.IO) {
        val bytes = credential.encodeToByteArray()
        try { app.createSshSecretStore().put("ui-password", bytes) } finally { bytes.fill(0) }
        app.sshStore.update { SshData(profiles = listOf(profile), snippets = snippets) }
    }
    val ui = SshEvidenceUi(test)
    val activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }) as MainActivity
    lateinit var model: SshViewModel
    test.runOnMainSync { model = ViewModelProvider(activity)[SshViewModel::class.java] }
    fun terminal() = model.state.value.sessions.single().terminal
    fun all(snapshot: TerminalSnapshot) = snapshot.history + snapshot.screen
    try {
        withTimeout(8000) { model.state.first { it.loaded } }
        ui.clickTag("tab_ssh")
        ui.clickTag("ssh_connect_${profile.id}")
        ui.clickTag("ssh_confirm")
        ui.clickTag("ssh_trust")
        withTimeout(15000) { model.state.first { s -> s.sessions.any { it.connected } } }
        withTimeout(8000) { model.state.first { s -> s.sessions.single().terminal.screen.any { it.text.contains("NETKIT_FIXTURE_READY") } } }
        check(terminal().screen.first().columns >= 32) { "grid narrower than the 32-column swatch table" }

        ui.clickTag("ssh_snippet_xterm-colors")
        withTimeout(10000) { model.state.first { s -> all(s.sessions.single().terminal).any { it.text.startsWith("NETKIT_XTERM_COLORS_OK") } } }
        val rows = all(terminal())
        val header = rows.indexOfLast { it.text.startsWith("256 colors") }
        check(header >= 0) { "header" }
        for (line in 0 until 16) for (column in 0 until 16)
            check(rows[header + 1 + line].backgroundAt(column * 2) == line * 16 + column) { "swatch $line/$column" }
        val styles = rows[header + 17].runs
        check(styles.first().foreground == (0x1000000 or 0xFF6400) && styles.any { it.bold && it.text.contains("BOLD") } &&
            styles.any { it.dim } && styles.any { it.italic } && styles.any { it.underline } && rows[header + 17].text.contains("中文")) { "styles" }
        marker("SSH_XTERM:COLORS_256:PASS")
        screenshot("ssh-xterm-colors.png")

        ui.clickTag("ssh_snippet_xterm-alt")
        withTimeout(10000) { model.state.first { s -> s.sessions.single().terminal.let { t -> t.alternateScreen && t.screen.any { it.text.startsWith("NETKIT_XTERM_ALT_OK") } } } }
        val alt = terminal()
        check(alt.history.isEmpty()) { "alternate screen hides scrollback" }
        check(alt.screen[0].text.startsWith("┌────────────────┐")) { "line drawing" }
        check(alt.screen[2].text.startsWith("│ 宽字符 😀")) { "wide characters" }
        check(alt.screen.subList(5, 8).map { it.text.trim() } == listOf("region-2", "region-3", "region-4")) { "scroll region" }
        marker("SSH_XTERM:ALT_SCREEN:PASS")
        check(alt.title == "NetKit alt") { "title" }
        ui.await { it.text?.toString()?.contains("NetKit alt") == true }
        marker("SSH_XTERM:TITLE_SHOWN:PASS")
        screenshot("ssh-xterm-alt.png")

        ui.clickTag("ssh_snippet_xterm-main")
        withTimeout(10000) { model.state.first { s -> s.sessions.single().terminal.let { t -> !t.alternateScreen && all(t).any { it.text.startsWith("NETKIT_XTERM_MAIN_OK") } } } }
        val main = all(terminal())
        check(main.any { it.text.startsWith("256 colors") } && main.none { it.text.startsWith("NETKIT_XTERM_ALT_OK") }) { "primary restored" }
        marker("SSH_XTERM:ALT_RESTORED:PASS")
        screenshot("ssh-xterm-main.png")

        ui.clickTag("ssh_close")
        ui.clickTag("ssh_confirm")
        ui.await { it.viewIdResourceName == "ssh_connect_${profile.id}" && it.isEnabled }
    } catch (failure: Throwable) {
        try { screenshot("ssh-xterm-failure.png") } catch (_: Throwable) { }
        throw failure
    } finally {
        withContext(NonCancellable) {
            test.runOnMainSync { activity.finish() }
            withTimeout(3000) { while (!activity.isDestroyed) delay(50) }
        }
    }
}
