package cz.netkit.shared.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppTargetTest {
    private val uuid = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val key = "0123456789abcdef"

    @Test fun whitelistedTargetsParse() {
        assertEquals(AppTarget.Signal, parseAppTarget("signal"))
        assertEquals(AppTarget.Spectrum, parseAppTarget("spectrum"))
        assertEquals(AppTarget.Speed, parseAppTarget("speed"))
        assertEquals("speed", AppTarget.Speed.encode())
        assertEquals(AppTarget.Ssh, parseAppTarget("ssh"))
        assertEquals("ssh", AppTarget.Ssh.encode())
        assertEquals(AppTarget.LanTools(AppLanTool.PING), parseAppTarget("lan_tools/ping"))
        AppLanTool.entries.forEach { assertEquals(AppTarget.LanTools(it), parseAppTarget("lan_tools/${it.key}")) }
        assertEquals(AppTarget.SshProfile(uuid), parseAppTarget("ssh_profile/$uuid"))
        assertEquals(AppTarget.WolDevice(key), parseAppTarget("wol_device/$key"))
    }

    @Test fun unknownOrMalformedTargetsAreRejected() {
        listOf(null, "", "SIGNAL", "signal/", " signal", "settings", "lan_tools", "lan_tools/", "lan_tools/discovery",
            "lan_tools/PING", "lan_tools/ping/x", "ssh_profile", "ssh_profile/", "ssh_profile/a/b", "wol_device/..",
            "wol_device/.", "ssh_profile/a b", "ssh_profile/a%2Fb", "ssh_profile/üser", "wol_device/aa:bb:cc:dd:ee:ff",
            "ssh_profile/root@host", "wol_device/x;reboot", "/ssh_profile", "ssh/1", "SSH", "ssh/", " ssh", "file:///etc/passwd",
            // WoL accepts only the opaque 16-hex device key, never an ID that looks like a host.
            "wol_device/nas_1.home", "wol_device/192.168.1.10", "wol_device/0123456789ABCDEF", "wol_device/0123456789abcde",
            "wol_device/0123456789abcdef0", "wol_device/$uuid",
        ).forEach { assertNull(parseAppTarget(it), "accepted: $it") }
    }

    @Test fun idLengthIsBounded() {
        val max = "a".repeat(APP_TARGET_ID_MAX)
        assertEquals(AppTarget.SshProfile(max), parseAppTarget("ssh_profile/$max"))
        assertNull(parseAppTarget("ssh_profile/${max}a"), "ID over limit")
        assertNull(parseAppTarget("ssh_profile/" + "a".repeat(10_000)), "huge input")
    }

    @Test fun recordTargetNeedsExistingRecord() {
        val ssh = AppTarget.SshProfile("p1")
        val wol = AppTarget.WolDevice(key)
        assertEquals(ssh, resolveAppTarget(ssh, listOf("p1"), emptyList()))
        assertNull(resolveAppTarget(ssh, listOf("p2"), listOf("p1")), "missing profile → default tab")
        assertNull(resolveAppTarget(ssh, null, null), "unreadable store → default tab")
        assertEquals(wol, resolveAppTarget(wol, null, listOf(key)))
        assertNull(resolveAppTarget(wol, listOf("d1"), emptyList()), "missing device → default tab")
        assertEquals(AppTarget.Spectrum, resolveAppTarget(AppTarget.Spectrum, null, null))
        assertNull(resolveAppTarget(null, listOf("p1"), listOf("d1")))
    }

    @Test fun encodingRoundTripsAndCarriesOnlyTheTarget() {
        val targets = listOf(AppTarget.Signal, AppTarget.Spectrum, AppTarget.Ssh, AppTarget.LanTools(AppLanTool.TRACE),
            AppTarget.SshProfile(uuid), AppTarget.WolDevice(key))
        targets.forEach { target ->
            assertEquals(target, parseAppTarget(target.encode()))
            // A shortcut intent carries exactly one extra: the whitelisted target, nothing about the host.
            assertEquals(mapOf(APP_TARGET_EXTRA to target.encode()), appTargetExtras(target))
        }
        assertEquals("ssh_profile/$uuid", AppTarget.SshProfile(uuid).shortcutId())
        assertFailsWith<IllegalArgumentException> { AppTarget.SshProfile("host name").encode() }
    }

    @Test fun deletedRecordsDisableTheirShortcuts() {
        val a = "aaaaaaaaaaaaaaaa"; val b = "bbbbbbbbbbbbbbbb"; val c = "cccccccccccccccc"
        val pinned = listOf(
            PinnedShortcut("wol_device/$a", true, "NAS"),
            PinnedShortcut("wol_device/$b", true, "PC"),
            PinnedShortcut("wol_device/$c", false, "Old"),
            PinnedShortcut("ssh_profile/a", true, "Router"),
            PinnedShortcut("signal", true, "Signál"),
        )
        // b deleted (or replaced: its key is gone) → disabled; c is back → enabled; a renamed → new label.
        val plan = planPinnedShortcutSync(AppRecordKind.WOL_DEVICE, pinned, mapOf(a to "NAS doma", c to "Old"))
        assertEquals(listOf("wol_device/$b"), plan.disable)
        assertEquals(listOf("wol_device/$c"), plan.enable)
        assertEquals(mapOf("wol_device/$a" to "NAS doma"), plan.relabel)
        val ssh = planPinnedShortcutSync(AppRecordKind.SSH_PROFILE, pinned, emptyMap())
        assertEquals(listOf("ssh_profile/a"), ssh.disable)
        assertTrue(ssh.enable.isEmpty() && ssh.relabel.isEmpty())
        // Already in sync: nothing to do.
        assertTrue(planPinnedShortcutSync(AppRecordKind.SSH_PROFILE, pinned, mapOf("a" to "Router")).isEmpty)
        // A value that could never have had a shortcut is ignored instead of failing.
        assertTrue(planPinnedShortcutSync(AppRecordKind.WOL_DEVICE, emptyList(), mapOf("bad id" to "x", "nas.home" to "y")).isEmpty)
        assertNull(AppRecordKind.WOL_DEVICE.target("192.168.1.10"))
    }
}
