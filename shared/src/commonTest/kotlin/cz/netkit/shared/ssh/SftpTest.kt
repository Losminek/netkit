package cz.netkit.shared.ssh

import kotlin.test.*

class SftpTest {
    @Test fun namesAreSinglePathElements() {
        listOf("a", "file.txt", ".bashrc", "..x", "x..", "mezera v názvu", "a".repeat(SFTP_MAX_NAME)).forEach {
            assertTrue(isValidSftpName(it), it)
        }
        listOf("", ".", "..", "a/b", "/", "../etc", "a\u0000b", "a\nb", "a\u007fb", "a".repeat(SFTP_MAX_NAME + 1)).forEach {
            assertFalse(isValidSftpName(it), it)
        }
    }

    @Test fun childPathsNeverContainDotDot() {
        assertEquals("/a", sftpChild("/", "a"))
        assertEquals("/home/u/a", sftpChild("/home/u", "a"))
        assertEquals("/home/u/a", sftpChild("/home/u/", "a"))
        assertFailsWith<IllegalArgumentException> { sftpChild("/home", "..") }
        assertFailsWith<IllegalArgumentException> { sftpChild("/home", "../etc") }
        assertFailsWith<IllegalArgumentException> { sftpChild("relative", "a") }
    }

    @Test fun parentIsOnlyARealpathRequest() {
        assertEquals("/home/u/..", sftpParentRequest("/home/u"))
        assertEquals("/..", sftpParentRequest("/"))
        assertFailsWith<IllegalArgumentException> { sftpParentRequest("home") }
    }

    @Test fun displayNameHidesControlAndBidi() {
        assertEquals("a?b", displaySftpName("a\u001bb"))
        assertEquals("invoice?fdp.exe", displaySftpName("invoice‮fdp.exe"))
        assertEquals("x?y", displaySftpName("x⁦y"))
        assertEquals("Žluťoučký kůň.txt", displaySftpName("Žluťoučký kůň.txt"))
        assertEquals(SFTP_MAX_NAME, displaySftpName("a".repeat(400)).length)
    }

    @Test fun displayReplacesEveryUnsafeFormatCharacterButKeepsJoiners() {
        for (code in unsafeFormatCodes)
            assertEquals("a?b", displaySftpName("a${code.toChar()}b"), "code $code")
        assertEquals("a\u200Cb\u200Dc", displaySftpName("a\u200Cb\u200Dc"))
    }

    @Test fun directoriesFirstThenName() {
        val sorted = sortSftpEntries(listOf(
            SftpEntry("b.txt", SftpEntryKind.FILE, 1, 0), SftpEntry("Zeta", SftpEntryKind.DIRECTORY, 0, 0),
            SftpEntry("a-link", SftpEntryKind.LINK, 0, 0), SftpEntry("alpha", SftpEntryKind.DIRECTORY, 0, 0),
            SftpEntry("B.txt", SftpEntryKind.FILE, 1, 0)))
        assertEquals(listOf("alpha", "Zeta", "a-link", "B.txt", "b.txt"), sorted.map { it.name })
    }

    @Test fun statusCodesAndLimits() {
        assertEquals(SftpFailure.NOT_FOUND, sftpFailureForStatus(2))
        assertEquals(SftpFailure.PERMISSION, sftpFailureForStatus(3))
        assertEquals(SftpFailure.FAILURE, sftpFailureForStatus(4))
        assertEquals(SftpFailure.CONNECTION, sftpFailureForStatus(7))
        assertEquals(SftpFailure.UNSUPPORTED, sftpFailureForStatus(8))
        assertEquals(2_147_483_648L, SFTP_MAX_FILE_BYTES)
        assertTrue(sftpSizeAllowed(SFTP_MAX_FILE_BYTES))
        assertFalse(sftpSizeAllowed(SFTP_MAX_FILE_BYTES + 1))
        assertTrue(sftpSizeAllowed(null)); assertTrue(sftpSizeAllowed(-1))
        assertNull(sftpProgress(10, null)); assertNull(sftpProgress(10, 0))
        assertEquals(0.5f, sftpProgress(5, 10)); assertEquals(1f, sftpProgress(20, 10))
    }
}
