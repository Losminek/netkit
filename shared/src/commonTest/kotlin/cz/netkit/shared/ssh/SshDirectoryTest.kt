package cz.netkit.shared.ssh

import kotlinx.serialization.json.Json
import kotlin.test.*

class SshDirectoryTest {
    private val ssh = SshProfile("one", "B", "192.0.2.1", username = "Operator", group = "Lab")
    private val telnet = ConsoleProfile("one", "C", ConsoleKind.TELNET, "192.0.2.2", group = "Lab")
    private val serial = ConsoleProfile("two", "A", ConsoleKind.SERIAL, group = "Lab")
    private val source = SshData(profiles = listOf(ssh), consoles = listOf(telnet, serial))

    @Test fun allTransportsSearchByAvailableFieldsAndGroup() {
        for ((term, expected) in listOf("OpEr" to listOf(ssh), " 192.0.2.2 " to listOf(telnet),
            "A" to listOf(telnet, serial, ssh), "laB" to listOf(telnet, serial, ssh), "missing" to emptyList())) {
            assertEquals(expected, source.profileGroups(term, ProfileSort.MANUAL).values.flatten())
        }
        val ungrouped = serial.copy(group = null)
        assertEquals(listOf(ungrouped), source.copy(consoles = listOf(ungrouped))
            .profileGroups("", ProfileSort.MANUAL)[null])
    }

    @Test fun mixedManualOrderAndRecencySurviveSerializationAndNeverCollide() {
        val swapped = source.swapProfiles(telnet.listKey, ssh.listKey)
        val used = swapped.profileUsed(ssh.listKey).profileUsed(telnet.listKey).profileUsed(ssh.listKey)
        val roundtrip = Json.decodeFromString<SshData>(Json.encodeToString(used))
        fun names(sort: ProfileSort) = roundtrip.profileGroups("", sort)["Lab"]!!.map { it.name }
        assertEquals(listOf("B", "A", "C"), names(ProfileSort.MANUAL))
        assertEquals(listOf("A", "B", "C"), names(ProfileSort.ALPHABETICAL))
        assertEquals(listOf("B", "C", "A"), names(ProfileSort.RECENT))
        assertEquals(listOf(ssh.listKey, telnet.listKey), roundtrip.recentProfiles)
        assertSame(used, used.profileUsed("ssh:deleted"))
    }

    @Test fun optionalGroupRoundTripsAndOldImportsPreserveLocalGroups() {
        fun wire(profile: SshProfile) = encodeSshProfileExport(SshData(profiles = listOf(profile)), "test")
        val incoming = decodeSshProfileImport(wire(ssh))
        val added = applySshImportPlan(SshData(), planSshProfileImport(SshData(), incoming, null) { "new" })
        assertEquals("Lab", added.profiles.single().group)
        val older = wire(ssh.copy(group = null))
        assertFalse("group" in older.decodeToString())
        assertEquals(source, applySshImportPlan(source, planSshProfileImport(source, decodeSshProfileImport(older), null) { error("new") }))
        for (invalid in listOf(" ", "a\nb", "x".repeat(61))) {
            assertFalse(ssh.copy(group = invalid).valid())
            assertFalse(telnet.copy(group = invalid).valid())
        }
    }

    @Test fun deadlineIsExclusiveAndZeroNeverReusesAnAuthentication() {
        assertTrue(SshUnlock().canReuse(0))
        assertEquals(5, SshUnlock().minutes)
        for (minutes in 0..15) {
            val locked = SshUnlock(enabled = true, minutes = minutes)
            assertFalse(locked.canView(100))
            val grant = locked.copy(authenticatedAt = 100L)
            assertTrue(grant.canView(100))
            assertFalse(grant.canReuse(99))
            if (minutes > 0) assertTrue(grant.canReuse(99 + minutes * 60_000L))
            assertFalse(grant.canReuse(100 + minutes * 60_000L))
        }
        assertFailsWith<IllegalArgumentException> { SshUnlock(true, 16) }
    }

    @Test fun enablingAfterAuthenticationKeepsTheGrantAndStartsTheTimer() {
        // setEnabled authenticates while the stored settings are still "off": no timer yet.
        val off = SshUnlock(enabled = false, minutes = 5, authenticatedAt = 1_000L)
        assertNull(off.expiresIn(1_000))
        val on = off.reconfigure(enabled = true, minutes = 5, now = 1_200)
        assertEquals(1_000L, on.authenticatedAt)
        assertTrue(on.canView(1_200) && on.canReuse(1_200))
        assertEquals(5 * 60_000L - 200, on.expiresIn(1_200))
        // Not authenticated: enabling locks, nothing to time.
        val locked = SshUnlock().reconfigure(enabled = true, minutes = 5, now = 1_200)
        assertFalse(locked.canView(1_200))
        assertNull(locked.expiresIn(1_200))
    }

    @Test fun shorterLimitIsJudgedFromTheOriginalAuthentication() {
        val grant = SshUnlock(enabled = true, minutes = 5, authenticatedAt = 0L)
        val soon = grant.reconfigure(enabled = true, minutes = 1, now = 30_000)
        assertEquals(0L, soon.authenticatedAt)
        assertTrue(soon.canView(30_000))
        assertEquals(30_000L, soon.expiresIn(30_000))
        assertFalse(soon.canView(60_000))
        val late = grant.reconfigure(enabled = true, minutes = 1, now = 120_000)
        assertNull(late.authenticatedAt)
        assertFalse(late.canView(120_000))
        assertNull(late.expiresIn(120_000))
    }

    @Test fun zeroKeepsTheCurrentViewButNotTheNextAction() {
        val grant = SshUnlock(enabled = true, minutes = 5, authenticatedAt = 0L)
        val zero = grant.reconfigure(enabled = true, minutes = 0, now = 30_000)
        assertEquals(0L, zero.authenticatedAt)
        assertTrue(zero.canView(30_000))
        assertFalse(zero.canReuse(30_000))
        assertNull(zero.expiresIn(30_000))
        // Disabling keeps everything reusable and needs no timer.
        val disabled = grant.reconfigure(enabled = false, minutes = 5, now = 30_000)
        assertTrue(disabled.canReuse(30_000))
        assertNull(disabled.expiresIn(30_000))
    }
}
