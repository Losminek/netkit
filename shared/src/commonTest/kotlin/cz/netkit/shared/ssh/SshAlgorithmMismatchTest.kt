package cz.netkit.shared.ssh

import kotlin.test.*

class SshAlgorithmMismatchTest {
    private val labels = SshAlgorithmMismatchLabels(
        title = "Algorithm negotiation failed",
        category = { it.name }, direction = { if (it == SshAlgorithmDirection.CLIENT_TO_SERVER) "c2s" else "s2c" },
        server = "Server offers", permitted = "NetKit permits", none = "(none)",
        omitted = { "$it omitted" }, policyNote = "Policy unchanged.",
    )

    @Test fun categoriesAndDirectionsFollowJschListNames() {
        val cases = mapOf(
            "kex" to (SshAlgorithmCategory.KEX to null),
            "server_host_key" to (SshAlgorithmCategory.HOST_KEY to null),
            "cipher.c2s" to (SshAlgorithmCategory.CIPHER to SshAlgorithmDirection.CLIENT_TO_SERVER),
            "cipher.s2c" to (SshAlgorithmCategory.CIPHER to SshAlgorithmDirection.SERVER_TO_CLIENT),
            "mac.c2s" to (SshAlgorithmCategory.MAC to SshAlgorithmDirection.CLIENT_TO_SERVER),
            "mac.s2c" to (SshAlgorithmCategory.MAC to SshAlgorithmDirection.SERVER_TO_CLIENT),
            "compression.c2s" to (SshAlgorithmCategory.COMPRESSION to SshAlgorithmDirection.CLIENT_TO_SERVER),
            "lang.s2c" to (SshAlgorithmCategory.OTHER to SshAlgorithmDirection.SERVER_TO_CLIENT),
            "" to (SshAlgorithmCategory.OTHER to null),
        )
        for ((name, expected) in cases) {
            val mismatch = sshAlgorithmMismatch(name, "a", "b")
            assertEquals(expected.first, mismatch.category, name)
            assertEquals(expected.second, mismatch.direction, name)
        }
        assertEquals(SshAlgorithmCategory.OTHER, sshAlgorithmMismatch(null, null, null).category)
    }

    @Test fun kexMarkersAreNotListedAsAlgorithms() {
        val mismatch = sshAlgorithmMismatch("kex",
            SshAlgorithms.kex.joinToString(",") + ",ext-info-c,kex-strict-c-v00@openssh.com",
            "diffie-hellman-group1-sha1,diffie-hellman-group14-sha1,kex-strict-s-v00@openssh.com")
        assertEquals(SshAlgorithms.kex, mismatch.permitted)
        assertEquals(listOf("diffie-hellman-group1-sha1", "diffie-hellman-group14-sha1"), mismatch.serverOffer)
        assertEquals(0, mismatch.serverOmitted)
    }

    @Test fun hostileServerProposalIsSanitizedAndCapped() {
        val hostile = listOf("ssh-rsa", "evil\u001b[2J", "x y", "a\nb", "", "ok-1@x.org", "-leading").joinToString(",")
        val mismatch = sshAlgorithmMismatch("server_host_key", "ssh-ed25519", hostile)
        assertEquals(listOf("ssh-rsa", "ok-1@x.org"), mismatch.serverOffer)
        assertEquals(4, mismatch.serverOmitted)
        val long = (1..100).joinToString(",") { "alg$it" }
        val capped = sshAlgorithmMismatch("cipher.c2s", "aes256-ctr", long)
        assertEquals(SSH_ALGORITHM_LIST_MAX, capped.serverOffer.size)
        assertEquals(60, capped.serverOmitted)
        val tooLongName = "a".repeat(SSH_ALGORITHM_NAME_MAX + 1)
        assertTrue(sshAlgorithmMismatch("mac.c2s", "", tooLongName).serverOffer.isEmpty())
        val huge = sshAlgorithmMismatch("kex", "", "x".repeat(100_000))
        assertTrue(huge.serverOffer.isEmpty())
        assertTrue(huge.serverOmitted > 0)
    }

    @Test fun formattedTextNamesCategoryServerOfferAndPolicy() {
        val text = formatSshAlgorithmMismatch(sshAlgorithmMismatch("cipher.s2c", "aes256-gcm@openssh.com,aes128-ctr", "3des-cbc,aes128-cbc"), labels)
        assertEquals("""
            Algorithm negotiation failed
            CIPHER (s2c)
            Server offers: 3des-cbc, aes128-cbc
            NetKit permits: aes256-gcm@openssh.com, aes128-ctr
            Policy unchanged.
        """.trimIndent(), text)
        val empty = formatSshAlgorithmMismatch(sshAlgorithmMismatch("kex", "", "bad\u0000,"), labels)
        assertTrue(empty.contains("Server offers: (none)"))
        assertTrue(empty.contains("1 omitted"))
        assertEquals("KEX", sshAlgorithmMismatchHeading(sshAlgorithmMismatch("kex", "", ""), labels))
    }
}
