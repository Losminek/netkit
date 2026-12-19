package cz.netkit.app.ssh

import cz.netkit.shared.ssh.*
import kotlin.test.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import java.nio.file.Files

class SshProfilePolicyTest {
    private val saved = SshProfile("p1", "Rack", "switch.example", username = "operator", secretRef = "vault")
    private val strict = mapOf(
        "kex" to "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group16-sha512,diffie-hellman-group14-sha256",
        "server_host_key" to "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256",
        "PubkeyAcceptedAlgorithms" to "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256",
        "cipher.c2s" to "aes256-gcm@openssh.com,aes128-gcm@openssh.com,chacha20-poly1305@openssh.com,aes256-ctr,aes128-ctr",
        "cipher.s2c" to "aes256-gcm@openssh.com,aes128-gcm@openssh.com,chacha20-poly1305@openssh.com,aes256-ctr,aes128-ctr",
        "mac.c2s" to "hmac-sha2-512-etm@openssh.com,hmac-sha2-256-etm@openssh.com,hmac-sha2-512,hmac-sha2-256",
        "mac.s2c" to "hmac-sha2-512-etm@openssh.com,hmac-sha2-256-etm@openssh.com,hmac-sha2-512,hmac-sha2-256",
        "compression.c2s" to "none", "compression.s2c" to "none",
    )

    @Test fun exactProposalsAndRsaPinPreference() {
        assertEquals(strict, hopAlgorithmConfig(saved, null))
        for (weak in listOf(false, true)) {
            val expected = strict.mapValues { (key, value) ->
                if (!weak) value else value + when (key) {
                    "kex" -> ",diffie-hellman-group14-sha1,diffie-hellman-group-exchange-sha1"
                    "server_host_key", "PubkeyAcceptedAlgorithms" -> ",ssh-rsa"
                    "cipher.c2s", "cipher.s2c" -> ",aes128-cbc,aes256-cbc"
                    "mac.c2s", "mac.s2c" -> ",hmac-sha1"
                    else -> ""
                }
            }
            val profile = saved.copy(legacyAlgorithms = weak)
            assertEquals(expected, hopAlgorithmConfig(profile, null))
            val pinned = "rsa-sha2-512,rsa-sha2-256,ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521"
            assertEquals(expected + ("server_host_key" to (pinned + if (weak) ",ssh-rsa" else "")), hopAlgorithmConfig(profile, "ssh-rsa"))
        }
    }

    @Test fun weakModeIsLocalToOneHop() {
        for (weakJump in listOf(true, false)) {
            val jump = saved.copy(legacyAlgorithms = weakJump)
            val target = saved.copy(id = "target", jumpProfileId = jump.id, legacyAlgorithms = !weakJump)
            val hops = assertIs<SshJumpResolution.Chain>(resolveSshJumpChain(listOf(jump, target), target)).hops
            val proposals = (hops + target).map { hopAlgorithmConfig(it, null) }
            assertEquals(strict, proposals[if (weakJump) 1 else 0])
            assertTrue(proposals[if (weakJump) 0 else 1].getValue("server_host_key").endsWith(",ssh-rsa"))
        }
    }

    @Test fun mismatchHintOnlyForMatchingCategoryAndMissingAlgorithm() {
        assertTrue(sshAlgorithmMismatch("cipher.c2s", "aes128-ctr", "aes128-cbc").legacyCouldHelp())
        assertFalse(sshAlgorithmMismatch("kex", "", "aes128-cbc,diffie-hellman-group1-sha1").legacyCouldHelp())
        assertFalse(sshAlgorithmMismatch("mac.c2s", "hmac-sha1", "hmac-sha1").legacyCouldHelp())
    }

    @Test fun onlyReusingAnExistingPasswordOnANewTargetNeedsConsent() {
        for (newTarget in listOf(saved.copy(host = "other"), saved.copy(port = 2222), saved.copy(username = "Operator")))
            assertTrue(needsPasswordChoice(saved, newTarget, true, ""))
        val moved = saved.copy(host = "other")
        assertFalse(needsPasswordChoice(saved, saved.copy(host = "SWITCH.EXAMPLE", name = "renamed"), true, ""))
        assertFalse(needsPasswordChoice(saved.copy(secretRef = null), moved, true, ""))
        assertFalse(needsPasswordChoice(null, moved, true, ""))
        assertFalse(needsPasswordChoice(saved, moved, false, ""))
        assertFalse(needsPasswordChoice(saved, moved, true, "x"))
        assertFalse(needsPasswordChoice(saved, moved.copy(authentication = SshAuthentication.KEY), true, ""))
    }

    @Test fun reloadRetriesAnInterruptedVaultDeletionFromTheCommittedReceipt() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val directory = Files.createTempDirectory("netkit-profile-save").toFile()
        var unavailable = true
        val refs = mutableSetOf("vault")
        val secrets = object : SecretStore {
            override suspend fun put(id: String, secret: ByteArray) = error("Unexpected write")
            override suspend fun get(id: String): ByteArray = error("Unexpected read")
            override suspend fun delete(id: String) {
                if (unavailable) throw java.io.IOException()
                refs.remove(id)
            }
        }
        try {
            val store = SshStore(directory.resolve("ssh.json"), scope)
            store.update { SshData(profiles = listOf(saved)) }
            val moved = saved.copy(port = 2222)
            assertFalse(persistSshProfile(saved, moved, "", true, SavedPasswordChoice.DELETE, secrets, store::update))
            assertEquals(moved.copy(secretRef = null), store.read().profiles.single())
            val reloaded = directory.resolve("ssh.json").inputStream().use { SshDataSerializer.readFrom(it) }
            assertEquals("vault", reloaded.retiredPasswordRef)
            assertEquals(setOf("vault"), refs)
            unavailable = false
            finishPasswordDeletion(reloaded, secrets, store::update)
            assertTrue(refs.isEmpty())
            assertNull(store.read().retiredPasswordRef)
        } finally {
            scope.coroutineContext[Job]!!.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun consentAndSaveFailurePreserveTheCorrectVaultEntry() = runTest {
        val moved = saved.copy(host = "other")
        for (choice in listOf(null, SavedPasswordChoice.KEEP, SavedPasswordChoice.DELETE)) {
            var data = SshData(profiles = listOf(saved))
            val refs = mutableSetOf("vault")
            val vault = object : SecretStore {
                override suspend fun put(id: String, secret: ByteArray) = error("Unexpected write")
                override suspend fun get(id: String): ByteArray = error("Unexpected read")
                override suspend fun delete(id: String) {
                    assertNull(data.profiles.single().secretRef)
                    assertTrue(refs.remove(id))
                }
            }
            if (choice == null) {
                assertFailsWith<IllegalArgumentException> { persistSshProfile(saved, moved, "", true, null, vault) { error("Unexpected save") } }
                assertEquals(saved, data.profiles.single())
                assertEquals(setOf("vault"), refs)
                continue
            }
            assertFailsWith<java.io.IOException> { persistSshProfile(saved, moved, "", true, choice, vault) { throw java.io.IOException() } }
            assertEquals(setOf("vault"), refs)
            persistSshProfile(saved, moved, "", true, choice, vault) { transform -> transform(data).also { data = it } }
            val ref = if (choice == SavedPasswordChoice.KEEP) "vault" else null
            assertEquals(moved.copy(secretRef = ref), data.profiles.single())
            assertEquals(listOfNotNull(ref).toSet(), refs)
        }
    }
}
