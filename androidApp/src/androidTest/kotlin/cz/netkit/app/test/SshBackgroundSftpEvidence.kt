package cz.netkit.app.test

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import cz.netkit.app.MainActivity
import cz.netkit.app.R
import cz.netkit.app.ssh.AndroidSecretStore
import cz.netkit.app.ssh.JschConnection
import cz.netkit.app.ssh.SftpClient
import cz.netkit.app.ssh.SftpOperationException
import cz.netkit.app.ssh.SshInteraction
import cz.netkit.app.ssh.SshSessionService
import cz.netkit.app.ssh.SshStore
import cz.netkit.app.ssh.SshViewModel
import cz.netkit.shared.ssh.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/* Zadání 42: SSH session foreground service (AC-001), SFTP against the loopback fixture (AC-003) and the
 * review-of-41 tunnel panel with the keyboard open. Everything targets 10.0.2.2 fixture ports only. */

private const val GRACE_MS = 3000L

private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
private fun sha256(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun sessionServiceRunning(app: M1TestApplication, foreground: Boolean? = null): Boolean =
    @Suppress("DEPRECATION") // For the caller's own services getRunningServices is still supported.
    app.getSystemService(ActivityManager::class.java).getRunningServices(50).any {
        it.service.className == SshSessionService::class.java.name && it.service.packageName == app.packageName &&
            (foreground == null || it.foreground == foreground)
    }

private fun sessionNotification(app: M1TestApplication): Notification? =
    app.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.id == SshSessionService.NOTIFICATION_ID }?.notification

private fun shell(test: Instrumentation, command: String) {
    test.uiAutomation.executeShellCommand(command).close()
}

private suspend fun seedProfile(app: M1TestApplication, config: JsonObject, profile: SshProfile) = withContext(Dispatchers.IO) {
    val credential = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content
    val bytes = credential.encodeToByteArray()
    try { app.createSshSecretStore().put("ui-password", bytes) } finally { bytes.fill(0) }
    // One DataStore per file: seed through the application singleton (zadání 36).
    app.sshStore.update { SshData(profiles = listOf(profile)) }
}

private fun fixtureProfile(config: JsonObject, id: String, name: String) = SshProfile(id, name, "10.0.2.2", 22222,
    config.getValue("server").jsonObject.getValue("username").jsonPrimitive.content, secretRef = "ui-password")

private suspend fun launch(test: Instrumentation, app: M1TestApplication): Pair<MainActivity, SshViewModel> {
    val activity = test.startActivityNoIdle(Intent(app, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }) as MainActivity
    lateinit var model: SshViewModel
    test.runOnMainSync { model = ViewModelProvider(activity)[SshViewModel::class.java] }
    withTimeout(8000) { model.state.first { it.loaded } }
    return activity to model
}

private suspend fun finishActivity(test: Instrumentation, activity: Activity) = withContext(NonCancellable) {
    test.runOnMainSync { activity.finish() }
    withTimeout(5000) { while (!activity.isDestroyed) delay(50) }
}

private suspend fun connectFromUi(ui: SshEvidenceUi, model: SshViewModel, profile: SshProfile, beforeTrust: suspend () -> Unit = {}) {
    ui.clickTag("tab_ssh")
    ui.clickTag("ssh_connect_${profile.id}")
    ui.clickTag("ssh_confirm")
    beforeTrust()
    ui.clickTag("ssh_trust")
    withTimeout(15000) { model.state.first { s -> s.sessions.any { it.connected } } }
    withTimeout(8000) { model.state.first { s -> s.sessions.single().terminal.screen.any { it.text.contains("NETKIT_FIXTURE_READY") } } }
}

/** LazyColumn composes only visible rows: scroll the SFTP list until the row is there. */
private suspend fun SshEvidenceUi.sftpRow(tag: String): AccessibilityNodeInfo {
    // To the top first, then down: the row may be above or below the current position.
    for (action in listOf(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
        repeat(10) {
            all().firstOrNull { it.viewIdResourceName == tag }?.let { return it }
            val moved = all().firstOrNull { it.viewIdResourceName == "sftp_list" }?.performAction(action) == true
            delay(300)
            if (!moved) return@repeat
        }
    }
    return await { it.viewIdResourceName == tag }
}

private suspend fun lifecycle(test: Instrumentation, activity: MainActivity): Lifecycle.State {
    var state = Lifecycle.State.INITIALIZED
    test.runOnMainSync { state = activity.lifecycle.currentState }
    return state
}

/**
 * AC-001. With notifications granted: the service is foreground with a private notification, the session
 * outlives the (shortened) background limit, and "Odpojit vše" ends the sessions and the service.
 * Denied: the connection asks once, the limit banner is shown, no service runs and the limit closes the session.
 */
suspend fun sshBackgroundEvidence(test: Instrumentation, app: M1TestApplication, config: JsonObject, granted: Boolean,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    M1TestApplication.backgroundGraceMillis = GRACE_MS
    marker("SSH_BG:GRACE_MS:$GRACE_MS")
    // The once-only question is remembered in app preferences, which outlive a run: start from "never asked".
    check(app.getSharedPreferences(cz.netkit.app.ssh.SshSessionKeeper.PREFS, 0).edit().clear().commit())
    val profile = fixtureProfile(config, "m1-bg-profile", "M1 background fixture")
    seedProfile(app, config, profile)
    val ui = SshEvidenceUi(test)
    val (activity, model) = launch(test, app)
    try {
        check(app.sshKeeper.notificationsAllowed() == granted) { "POST_NOTIFICATIONS state does not match the phase" }
        marker("SSH_BG:PERMISSION_STATE:" + if (granted) "granted" else "denied")
        if (granted) {
            connectFromUi(ui, model, profile)
            withTimeout(8000) { app.sshKeeper.serviceForeground.first { it } }
            withTimeout(8000) { while (!sessionServiceRunning(app, foreground = true)) delay(100) }
            marker("SSH_BG:SERVICE_FOREGROUND:PASS")
            val notification = withTimeout(8000) { var n: Notification? = null; while (n == null) { n = sessionNotification(app); if (n == null) delay(100) }; n!! }
            val host = "10.0.2.2"
            val username = config.getValue("server").jsonObject.getValue("username").jsonPrimitive.content
            fun Notification.texts() = listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE), extras.getCharSequence(Notification.EXTRA_TEXT),
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT), tickerText).joinToString("|")
            check(notification.visibility == Notification.VISIBILITY_PRIVATE) { "visibility" }
            val public = checkNotNull(notification.publicVersion) { "public version" }
            check(host !in public.texts() && username !in public.texts() && profile.name !in public.texts()) { "public version leaks details" }
            check(host !in notification.texts() && username !in notification.texts()) { "private version shows host or user" }
            check(notification.contentIntent != null) { "tap target" }
            val action = checkNotNull(notification.actions?.singleOrNull()) { "one action" }
            check(action.title.toString() == app.getString(R.string.ssh_notification_disconnect_all)) { "Odpojit vše action" }
            check(notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) { "FGS notification" }
            marker("SSH_BG:NOTIFICATION_PRIVATE:PASS")

            check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            withTimeout(8000) { while (lifecycle(test, activity).isAtLeast(Lifecycle.State.STARTED)) delay(100) }
            delay(GRACE_MS * 3) // well past the shortened 5-minute limit
            val session = model.state.value.sessions.single()
            check(session.connected && !session.ended) { "session closed in background despite the service" }
            check(sessionServiceRunning(app, foreground = true)) { "service left the foreground" }
            val before = session.terminal.let { (it.history + it.screen).count { line -> line.text.contains("NETKIT_TEST_OK") } }
            test.runOnMainSync { model.send(session.id, "netkit-check\r") }
            withTimeout(8000) {
                model.state.first { s -> s.sessions.single().terminal.let { t -> (t.history + t.screen).count { it.text.contains("NETKIT_TEST_OK") } > before } }
            }
            marker("SSH_BG:SESSION_SURVIVES_BACKGROUND:PASS")

            // "Odpojit vše" from the notification shade as a user would; the PendingIntent is the fallback.
            check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
            delay(1500)
            screenshot("ssh-bg-notification.png")
            val label = app.getString(R.string.ssh_notification_disconnect_all)
            fun shade() = test.uiAutomation.windows.mapNotNull { it.root }.flatMap { root ->
                buildList { fun visit(n: AccessibilityNodeInfo) { add(n); for (i in 0 until n.childCount) n.getChild(i)?.let(::visit) }; visit(root) }
            }
            // A silent notification below another one is collapsed: expand ours (the chevron in its row) first.
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
            shade().firstOrNull { it.text?.toString() == title }?.let { node ->
                generateSequence(node) { it.parent }.take(6).firstNotNullOfOrNull { row ->
                    buildList { fun visit(n: AccessibilityNodeInfo) { add(n); for (i in 0 until n.childCount) n.getChild(i)?.let(::visit) }; visit(row) }
                        .firstOrNull { it.contentDescription?.toString()?.contains("xpand") == true && it.isClickable }
                }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                delay(800)
            }
            val button = withTimeoutOrNull(5000) {
                var found: AccessibilityNodeInfo? = null
                while (found == null) {
                    found = test.uiAutomation.windows.mapNotNull { it.root }.flatMap { root ->
                        buildList { fun visit(n: AccessibilityNodeInfo) { add(n); for (i in 0 until n.childCount) n.getChild(i)?.let(::visit) }; visit(root) }
                    }.firstOrNull { it.text?.toString().equals(label, ignoreCase = true) && it.isVisibleToUser }
                    if (found == null) delay(200)
                }
                found
            }
            val via = if (button != null && generateSequence(button) { it.parent }.firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) "ui"
                else { action.actionIntent.send(); "pendingintent" }
            marker("SSH_BG:DISCONNECT_ALL_VIA:$via")
            withTimeout(10000) { model.state.first { it.sessions.isEmpty() } }
            withTimeout(10000) { app.sshKeeper.serviceForeground.first { !it } }
            withTimeout(10000) { while (sessionServiceRunning(app) || sessionNotification(app) != null) delay(100) }
            marker("SSH_BG:DISCONNECT_ALL_STOPS_SERVICE:PASS")
            test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        } else {
            connectFromUi(ui, model, profile, beforeTrust = {
                // The runtime question comes with the first connection; the user refuses it.
                val deny = withTimeout(10000) {
                    var node: AccessibilityNodeInfo? = null
                    while (node == null) {
                        node = test.uiAutomation.windows.mapNotNull { it.root }.flatMap { root ->
                            buildList { fun visit(n: AccessibilityNodeInfo) { add(n); for (i in 0 until n.childCount) n.getChild(i)?.let(::visit) }; visit(root) }
                        }.firstOrNull { it.viewIdResourceName == "com.android.permissioncontroller:id/permission_deny_button" }
                        if (node == null) delay(200)
                    }
                    node!!
                }
                screenshot("ssh-bg-permission.png")
                check(deny.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                marker("SSH_BG:PERMISSION_ASKED_AT_CONNECT:PASS")
            })
            ui.await { it.viewIdResourceName == "ssh_background_limited" }
            screenshot("ssh-bg-limited.png")
            marker("SSH_BG:LIMIT_BANNER:PASS")
            delay(2000)
            check(!app.sshKeeper.serviceForeground.value && !sessionServiceRunning(app)) { "service without notifications" }
            check(!app.sshKeeper.notificationsAllowed())
            marker("SSH_BG:NO_SERVICE_WITHOUT_NOTIFICATIONS:PASS")
            check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            withTimeout(8000) { while (lifecycle(test, activity).isAtLeast(Lifecycle.State.STARTED)) delay(100) }
            withTimeout(GRACE_MS + 12000) { model.state.first { s -> s.sessions.all { it.ended } } }
            marker("SSH_BG:FALLBACK_LIMIT_CLOSES:PASS")
        }
    } finally {
        withContext(NonCancellable) {
            try { test.runOnMainSync { model.closeAllSessions() } } catch (_: Throwable) { }
            finishActivity(test, activity)
        }
    }
}

private fun testConnection(app: M1TestApplication, profile: SshProfile, store: SshStore, secrets: AndroidSecretStore,
    scope: CoroutineScope, connected: CompletableDeferred<Unit>, failed: CompletableDeferred<SshFailure>) =
    JschConnection(profile, store, secrets, object : SshInteraction {
        override suspend fun confirmHost(offered: TrustedHostKey, previous: TrustedHostKey?): Boolean = true
        override suspend fun authenticate(name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? = null
    }, scope, onText = { }, onConnected = { connected.complete(Unit) }, onEnd = { }, onFailure = { failed.complete(it) })

private inline fun expectFailure(reason: SftpFailure, block: () -> Unit) {
    val error = try { block(); null } catch (e: SftpOperationException) { e }
    check(error?.reason == reason) { "expected $reason, got ${error?.reason}" }
}

/** AC-003: SftpClient over a real JSch session against the sandboxed fixture, then the browser on screen. */
suspend fun sshSftpEvidence(test: Instrumentation, app: M1TestApplication, config: JsonObject, runId: String,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val sftpConfig = config.getValue("sftp").jsonObject
    val home = sftpConfig.getValue("home").jsonPrimitive.content
    val hello = sftpConfig.getValue("helloText").jsonPrimitive.content.encodeToByteArray()
    val dataSha = sftpConfig.getValue("dataSha256").jsonPrimitive.content
    val dataSize = sftpConfig.getValue("dataSize").jsonPrimitive.int
    val profile = fixtureProfile(config, "m1-sftp-profile", "M1 SFTP fixture")
    withContext(Dispatchers.IO) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val namespace = "test-sftp-$runId"
        val secrets = AndroidSecretStore(app, namespace)
        val credential = config.getValue("client").jsonObject.getValue("password").jsonPrimitive.content.encodeToByteArray()
        try { secrets.put("ui-password", credential) } finally { credential.fill(0) }
        val store = SshStore(app, scope, File(File(app.filesDir, "ssh-sftp").apply { check(isDirectory || mkdirs()) }, "store.json"))
        val connected = CompletableDeferred<Unit>(); val failed = CompletableDeferred<SshFailure>()
        val connection = testConnection(app, profile, store, secrets, scope, connected, failed)
        try {
            connection.start()
            withTimeout(20000) { select<Unit> { connected.onAwait { }; failed.onAwait { error("SSH failed: $it") } } }
            val client = SftpClient(connection.openSftp(), connection::releaseSftp)
            check(client.home() == home)
            marker("SFTP:HOME_REALPATH:PASS")

            val listing = client.list(home)
            val byName = listing.entries.associateBy { it.name }
            check(byName.getValue("docs").kind == SftpEntryKind.DIRECTORY && byName.getValue("hello.txt").kind == SftpEntryKind.FILE)
            check(byName.getValue("hello.txt").size == hello.size.toLong() && byName.getValue("data.bin").size == dataSize.toLong())
            check(byName.getValue("link-docs").kind == SftpEntryKind.LINK && byName.getValue("escape").kind == SftpEntryKind.LINK)
            check(listing.hidden == 1 && "bad\nname" !in byName) { "invalid server name must be hidden" }
            check(listing.entries.first().kind == SftpEntryKind.DIRECTORY)
            marker("SFTP:LIST:PASS")

            check(client.parent(home) == "/home" && client.parent("/") == "/")
            check(client.resolve("$home/docs/../..") == "/home" && client.resolve("/../../..") == "/")
            check(runCatching { sftpChild(home, "..") }.isFailure && runCatching { sftpChild(home, "../etc") }.isFailure)
            marker("SFTP:DOTDOT_NORMALIZED_BY_SERVER:PASS")

            check(client.follow(home, "link-docs") == ("$home/docs" to SftpEntryKind.DIRECTORY))
            check(client.follow(home, "link-hello") == ("$home/hello.txt" to SftpEntryKind.FILE))
            expectFailure(SftpFailure.PERMISSION) { client.follow(home, "escape") }
            marker("SFTP:SYMLINKS_RESOLVED_IN_SANDBOX:PASS")

            val download = ByteArrayOutputStream(); var progress = 0L
            check(client.download("$home/data.bin", download, { progress = it }, { false }) == dataSize.toLong())
            check(sha256(download.toByteArray()) == dataSha && progress == dataSize.toLong())
            marker("SFTP:DOWNLOAD_SHA256:PASS")
            var chunks = 0
            expectFailure(SftpFailure.CANCELLED) { client.download("$home/data.bin", ByteArrayOutputStream(), { chunks++ }, { chunks > 0 }) }
            val again = SftpClient(connection.openSftp(), connection::releaseSftp) // a cancelled transfer leaves the channel unusable by design (controller reopens)
            marker("SFTP:DOWNLOAD_CANCEL:PASS")

            val payload = ByteArray(200_000) { (it * 31 + 7).toByte() }
            val uploaded = "up-${runId.take(8)}.bin"
            check(again.upload(home, uploaded, ByteArrayInputStream(payload), { }, { false }) == payload.size.toLong())
            ByteArrayOutputStream().also { again.download("$home/$uploaded", it, { }, { false }); check(it.toByteArray().contentEquals(payload)) }
            fun temps(client: SftpClient) = client.list(home).entries.filter { it.name.startsWith(".netkit-upload-") }
            check(temps(again).isEmpty())
            marker("SFTP:UPLOAD_ROUNDTRIP:PASS")

            expectFailure(SftpFailure.EXISTS) { again.upload(home, "hello.txt", ByteArrayInputStream(byteArrayOf(1, 2, 3)), { }, { false }) }
            ByteArrayOutputStream().also { again.download("$home/hello.txt", it, { }, { false }); check(it.toByteArray().contentEquals(hello)) }
            check(temps(again).isEmpty())
            marker("SFTP:UPLOAD_EXISTING_TARGET_UNTOUCHED:PASS")

            var written = 0
            expectFailure(SftpFailure.CANCELLED) { again.upload(home, "cancelled.bin", ByteArrayInputStream(payload), { written++ }, { written > 0 }) }
            val third = SftpClient(connection.openSftp(), connection::releaseSftp)
            check(temps(third).isEmpty() && third.list(home).entries.none { it.name == "cancelled.bin" }) { "temporary file left after cancel" }
            marker("SFTP:UPLOAD_CANCEL_REMOVES_TEMP:PASS")

            // The final step itself never replaces: a target that appears meanwhile stays as it was.
            third.upload(home, "race-a.txt", ByteArrayInputStream("A".encodeToByteArray()), { }, { false })
            third.upload(home, "race-b.txt", ByteArrayInputStream("B".encodeToByteArray()), { }, { false })
            expectFailure(SftpFailure.EXISTS) { third.publish("$home/race-a.txt", "$home/race-b.txt") }
            ByteArrayOutputStream().also { third.download("$home/race-b.txt", it, { }, { false }); check(it.toString() == "B") }
            marker("SFTP:PUBLISH_NEVER_OVERWRITES:PASS")

            third.rename(home, uploaded, "renamed.bin")
            expectFailure(SftpFailure.EXISTS) { third.rename(home, "renamed.bin", "hello.txt") }
            expectFailure(SftpFailure.EXISTS) { third.rename(home, "empty", "docs") }
            third.rename(home, "empty", "empty2")
            ByteArrayOutputStream().also { third.download("$home/hello.txt", it, { }, { false }); check(it.toByteArray().contentEquals(hello)) }
            check(third.list(home).entries.map { it.name }.containsAll(listOf("renamed.bin", "empty2", "docs")))
            marker("SFTP:RENAME_NO_OVERWRITE:PASS")

            third.mkdir(home, "newdir")
            check(runCatching { third.mkdir(home, "newdir") }.isFailure)
            expectFailure(SftpFailure.INVALID_NAME) { third.mkdir(home, "../x") }
            expectFailure(SftpFailure.INVALID_NAME) { third.upload(home, "a/b", ByteArrayInputStream(byteArrayOf()), { }, { false }) }
            marker("SFTP:MKDIR_AND_NAMES:PASS")

            fun entry(name: String) = third.list(home).entries.single { it.name == name }
            third.delete(home, entry("renamed.bin"))
            third.delete(home, entry("star*.txt")) // escaped: must not expand to starfish.txt
            third.delete(home, entry("link-hello")) // the link only
            expectFailure(SftpFailure.FAILURE) { third.delete(home, entry("docs")) } // not empty
            third.delete(home, entry("newdir"))
            val names = third.list(home).entries.map { it.name }.toSet()
            check("starfish.txt" in names && "hello.txt" in names && "docs" in names)
            check(names.none { it in setOf("renamed.bin", "star*.txt", "link-hello", "newdir") })
            marker("SFTP:DELETE_EXACT_ENTRY:PASS")
            third.close(); again.close(); client.close()
            withTimeout(5000) { while (connection.sftpChannelCount != 0) delay(50) }
            repeat(5) { SftpClient(connection.openSftp(), connection::releaseSftp).apply { home(); close() } }
            check(connection.sftpChannelCount == 0) { "closed SFTP channels stay registered" }
            marker("SFTP:CHANNELS_RELEASED:PASS")

            // --- Review round 1: a hanging peer, cancel, I/O timeout, close during open ------------------
            val hang = "hang.bin"
            suspend fun controller(io: Long, grace: Long, open: () -> com.jcraft.jsch.ChannelSftp = connection::openSftp) =
                cz.netkit.app.ssh.SftpController(scope, "review", app.contentResolver, open = open,
                    release = connection::releaseSftp, ioTimeoutMs = io, cancelGraceMs = grace).also { c ->
                    c.start(); withTimeout(10000) { c.state.first { it.path == home && !it.loading } }
                }
            val sink = File(app.filesDir, "m1-evidence/sftp-hang.bin").apply { parentFile!!.mkdirs(); delete() }
            val cancelling = controller(io = 60_000, grace = 1000)
            val hangEntry = cancelling.state.value.entries.single { it.name == hang }
            cancelling.download(hangEntry, Uri.fromFile(sink))
            withTimeout(8000) { cancelling.state.first { it.transfer != null } }
            delay(500)
            val pressed = System.nanoTime()
            cancelling.cancelTransfer()
            val cancelled = withTimeout(8000) { cancelling.state.first { it.transfer == null && !it.loading } }
            val tookMs = (System.nanoTime() - pressed) / 1_000_000
            check(cancelled.failure == SftpFailure.CANCELLED) { "cancel ended with ${cancelled.failure}" }
            withTimeout(5000) { while (sink.exists()) delay(50) } // the half-written document is removed
            check(!cancelling.hasClient)
            cancelling.refresh() // usable at once, on a new channel, although the old thread still hangs
            withTimeout(10000) { cancelling.state.first { !it.loading && it.failure == null && it.entries.any { e -> e.name == "hello.txt" } } }
            marker("SFTP:CANCEL_HANGING_PEER:PASS")
            marker("SFTP:CANCEL_MS:$tookMs")
            cancelling.close()

            val timing = controller(io = 1500, grace = 60_000)
            timing.download(timing.state.value.entries.single { it.name == hang }, Uri.fromFile(sink))
            val timedOut = withTimeout(10000) { timing.state.first { it.failure != null && !it.loading } }
            check(timedOut.failure == SftpFailure.CONNECTION && timedOut.transfer == null) { "timeout ended with ${timedOut.failure}" }
            withTimeout(5000) { while (sink.exists()) delay(50) }
            marker("SFTP:IO_TIMEOUT_HANGING_PEER:PASS")
            timing.close()
            withTimeout(8000) { while (connection.sftpChannelCount != 0) delay(50) }

            val gate = java.util.concurrent.CountDownLatch(1)
            val entered = java.util.concurrent.CountDownLatch(1)
            val blocked = cz.netkit.app.ssh.SftpController(scope, "review", app.contentResolver,
                open = { entered.countDown(); gate.await(); connection.openSftp() }, release = connection::releaseSftp)
            blocked.start()
            check(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            blocked.close() // while open() is still blocking
            gate.countDown()
            delay(1500)
            withTimeout(8000) { while (connection.sftpChannelCount != 0) delay(50) }
            check(!blocked.hasClient) { "a channel opened after close() was kept" }
            marker("SFTP:CLOSE_DURING_OPEN_RELEASES:PASS")
        } finally {
            // Closing the session right after a hung SFTP peer must not block (it runs on the main thread in the app).
            val closer = Thread { connection.close() }.apply { start() }
            val closeStarted = System.nanoTime()
            closer.join(3000)
            if (closer.isAlive) {
                Thread.getAllStackTraces().filter { (t, st) -> st.any { "jcraft" in it.className || "netkit" in it.className } }
                    .forEach { (t, st) -> marker("SFTP:CLOSE_BLOCKED:${t.name}:" + st.take(10).joinToString(";")) }
                closer.join()
            }
            marker("SFTP:CONNECTION_CLOSE_MS:${(System.nanoTime() - closeStarted) / 1_000_000}")
            scope.cancel()
            withContext(NonCancellable) {
                val encrypted = File(app.noBackupFilesDir, "$namespace-secrets")
                check(!encrypted.exists() || encrypted.deleteRecursively())
                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("netkit.$namespace.aes.v1"); check(!containsAlias("netkit.$namespace.aes.v1")) }
            }
        }
    }

    // --- Browser on screen ------------------------------------------------------------------------
    marker("SFTP:INTEGRATION_CLOSED")
    seedProfile(app, config, profile)
    val ui = SshEvidenceUi(test)
    val (activity, model) = launch(test, app)
    marker("SFTP_UI:LAUNCHED")
    val target = File(app.filesDir, "m1-evidence/sftp-download.txt").apply { parentFile!!.mkdirs(); delete() }
    var requested: Intent? = null
    val monitor = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
            requested = intent
            // Stands in for the document picker: the app writes through ContentResolver as with a SAF Uri.
            return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(target)))
        }
    }
    test.addMonitor(monitor)
    var step = "start"
    try {
        step = "1:connectFromUi(ui, model, profile)"
        connectFromUi(ui, model, profile)
        step = "2:ui.clickTag(ssh_options)"
        ui.clickTag("ssh_options")
        step = "3:ui.clickTag(ssh_sftp_open)"
        ui.clickTag("ssh_sftp_open")
        step = "4:ui.await { it.viewIdResourceName == sft"
        ui.sftpRow("sftp_entry_hello.txt")
        step = "5:ui.await { it.viewIdResourceName == sft"
        ui.sftpRow("sftp_entry_link-docs")
        screenshot("sftp-browser.png")
        marker("SFTP_UI:BROWSER_LISTED:PASS")
        step = "6:ui.clickTag(sftp_entry_link-docs)"
        ui.click(ui.sftpRow("sftp_entry_link-docs"))
        step = "7:ui.await { it.viewIdResourceName == sft"
        ui.await { it.viewIdResourceName == "sftp_path" && it.text?.toString() == "$home/docs" }
        step = "8:ui.await { it.viewIdResourceName == sft"
        ui.sftpRow("sftp_entry_readme.md")
        step = "9:ui.clickTag(sftp_up)"
        ui.clickTag("sftp_up")
        step = "10:ui.await { it.viewIdResourceName == sft"
        ui.await { it.viewIdResourceName == "sftp_path" && it.text?.toString() == home }
        marker("SFTP_UI:NAVIGATE_LINK_AND_UP:PASS")
        step = "11:ui.clickTag(sftp_entry_menu_hello.txt)"
        ui.click(ui.sftpRow("sftp_entry_menu_hello.txt"))
        step = "12:ui.clickTag(sftp_download)"
        ui.clickTag("sftp_download")
        withTimeout(8000) { while (requested == null) delay(25) }
        check(requested!!.getStringExtra(Intent.EXTRA_TITLE) == "hello.txt")
        step = "13:ui.await { it.viewIdResourceName == sft"
        ui.await { it.viewIdResourceName == "sftp_notice" }
        check(target.readBytes().contentEquals(hello))
        marker("SFTP_UI:SAF_DOWNLOAD:PASS")
        step = "14:ui.clickTag(sftp_entry_menu_starfish.tx"
        ui.click(ui.sftpRow("sftp_entry_menu_starfish.txt"))
        step = "15:ui.clickTag(sftp_delete)"
        ui.clickTag("sftp_delete")
        step = "16:ui.await { it.viewIdResourceName == ssh"
        ui.await { it.viewIdResourceName == "ssh_confirm" }
        screenshot("sftp-delete-confirm.png")
        step = "17:ui.clickTag(ssh_confirm)"
        ui.clickTag("ssh_confirm")
        step = "18:ui.await { it.viewIdResourceName == sft"
        ui.await { it.viewIdResourceName == "sftp_notice" }
        withTimeout(8000) { while (ui.all().any { it.viewIdResourceName == "sftp_entry_starfish.txt" }) delay(100) }
        marker("SFTP_UI:DELETE_CONFIRMED:PASS")
        step = "19:test.runOnMainSync { model.closeSftp() }"
        test.runOnMainSync { model.closeSftp() }
        step = "20:ui.await { it.viewIdResourceName == ssh"
        ui.await { it.viewIdResourceName == "ssh_options" }
    } catch (failure: Throwable) {
        marker("SFTP_UI:FAILED_AT:$step")
        try { screenshot("sftp-ui-failure.png") } catch (_: Throwable) { }
        throw failure
    } finally {
        test.removeMonitor(monitor)
        withContext(NonCancellable) {
            try { test.runOnMainSync { model.closeAllSessions() } } catch (_: Throwable) { }
            finishActivity(test, activity)
        }
    }
}

/** Review of 41: eight -L and a -D above the terminal; with the keyboard open the terminal keeps its height. */
suspend fun sshForwardsPanelEvidence(test: Instrumentation, app: M1TestApplication, config: JsonObject,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val echo = config.getValue("server").jsonObject.getValue("tcpEchoPort").jsonPrimitive.int
    val profile = fixtureProfile(config, "m1-fwd-panel", "M1 forwards panel").copy(
        localForwards = (0 until SSH_MAX_LOCAL_FORWARDS).map { SshLocalForward(28091 + it, "127.0.0.1", echo) },
        dynamicForwardPort = 21081)
    check(profile.valid())
    seedProfile(app, config, profile)
    val ui = SshEvidenceUi(test)
    val (activity, model) = launch(test, app)
    try {
        connectFromUi(ui, model, profile)
        withTimeout(10000) { model.state.first { s -> s.sessions.single().forwards.size == SSH_MAX_LOCAL_FORWARDS + 1 } }
        ui.await { it.viewIdResourceName == "ssh_forwards_toggle" }
        check(ui.all().none { it.viewIdResourceName == "ssh_forwards_details" }) { "details collapsed by default" }
        val input = ui.await { it.viewIdResourceName == "cz.netkit.app:id/ssh_direct_input" && it.isVisibleToUser }
        val bounds = Rect().also(input::getBoundsInScreen)
        shell(test, "input tap ${bounds.centerX()} ${bounds.centerY()}")
        val keyboard = withTimeout(8000) {
            var window: AccessibilityWindowInfo? = null
            while (window == null) { window = test.uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }; if (window == null) delay(100) }
            Rect().also(window!!::getBoundsInScreen)
        }
        delay(500)
        val density = app.resources.displayMetrics.density
        fun terminal() = Rect().also { ui.all().first { n -> n.viewIdResourceName == "ssh_terminal_output" }.getBoundsInScreen(it) }
        val collapsed = terminal()
        val summary = Rect().also { ui.all().first { n -> n.viewIdResourceName == "ssh_forwards" }.getBoundsInScreen(it) }
        marker("SSH_FWD_UI:MEASURE:terminal=${collapsed.toShortString()};ime=${keyboard.toShortString()};forwards=${summary.toShortString()};density=$density")
        screenshot("ssh-forwards-ime.png")
        // Collapsed, nine tunnels take one summary row; the terminal keeps several text rows above the IME
        // (before the fix the full list was taller than the space left by the keyboard).
        check(summary.height() <= 48 * density) { "collapsed tunnels ${summary.height()} px" }
        check(!Rect.intersects(collapsed, keyboard) && collapsed.height() >= 56 * density) { "terminal height ${collapsed.height()} px with IME" }
        marker("SSH_FWD_UI:TERMINAL_VISIBLE_WITH_IME:PASS")
        fun imeShown() = test.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        ui.clickTag("ssh_forwards_toggle") // opening the details closes the keyboard
        val details = ui.await { it.viewIdResourceName == "ssh_forwards_details" }
        withTimeout(8000) { while (imeShown()) delay(100) }
        delay(500)
        val panel = Rect().also(ui.await { it.viewIdResourceName == "ssh_forwards_details" }::getBoundsInScreen)
        check(panel.height() <= (120 + 2) * density) { "details panel ${panel.height()} px" }
        check(details.isScrollable || panel.height() >= 112 * density) { "nine tunnels must overflow into the panel's own scroll" }
        val expanded = terminal()
        marker("SSH_FWD_UI:MEASURE_EXPANDED:terminal=${expanded.toShortString()};panel=${panel.toShortString()}")
        check(expanded.height() >= 56 * density) { "terminal ${expanded.height()} px with details open" }
        screenshot("ssh-forwards-expanded.png")
        // Typing again collapses the details, so the keyboard never squeezes the terminal to nothing.
        val again = Rect().also(ui.await { it.viewIdResourceName == "cz.netkit.app:id/ssh_direct_input" && it.isVisibleToUser }::getBoundsInScreen)
        shell(test, "input tap ${again.centerX()} ${again.centerY()}")
        withTimeout(8000) { while (!imeShown()) delay(100) }
        withTimeout(8000) { while (ui.all().any { it.viewIdResourceName == "ssh_forwards_details" }) delay(100) }
        marker("SSH_FWD_UI:DETAILS_BOUNDED_SCROLLED:PASS")
        shell(test, "input keyevent KEYCODE_BACK")
    } finally {
        withContext(NonCancellable) {
            try { test.runOnMainSync { model.closeAllSessions() } } catch (_: Throwable) { }
            finishActivity(test, activity)
        }
    }
}
