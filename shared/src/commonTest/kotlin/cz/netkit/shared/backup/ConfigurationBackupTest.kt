package cz.netkit.shared.backup

import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.*
import cz.netkit.shared.ssh.*
import cz.netkit.shared.wol.*
import kotlin.test.*
import kotlinx.serialization.json.*

class ConfigurationBackupTest {
    private val tools = BackupTools("", "1", "16", true, "192.0.2.0/24", "22,443", MaskInterpretation.NETMASK)
    private val servers = BackupServers("https://example.org/", "192.0.2.9", 5202)
    private val settings = BackupSettings(ThemeMode.DARK, AppLanguage.EN, false)
    private val endpoint = SshProfile("p1", "Switch", "192.0.2.1", username = "operator", group = "Rack",
        secretRef = "local-vault-marker", keyRef = "local-identity-marker",
        localForwards = listOf(SshLocalForward(4444, "192.0.2.8", 443)), dynamicForwardPort = 1080, dynamicForwardNoAuth = true)
    private val host = TrustedHostKey(endpoint.endpoint, "ssh-ed25519", "YWJj", "SHA256:fixture")
    private val ssh = SshData(profiles = listOf(endpoint, SshProfile("p2", "Jumped", "192.0.2.2", username = "operator", jumpProfileId = "p1")),
        hostKeys = listOf(host), keys = listOf(SshKeyInfo("local-identity-marker", "fixture", "local-public-material")),
        snippets = listOf(SshSnippet("s1", "Status", "show version", profileId = "p1")),
        consoles = listOf(ConsoleProfile("c1", "Rack console", ConsoleKind.SERIAL, serial = SerialSettings.mikrotik, group = "Rack"),
            ConsoleProfile("c2", "Console", ConsoleKind.TELNET, "192.0.2.4", skipTelnetWarning = true, group = "Test")))
    private val device = WolDevice("w1", "Lab", "02:00:00:00:00:01", TargetMode.LIMITED_BROADCAST, createdAt = 1, updatedAt = 2,
        secureOnRequired = true)
    private val favorite = FavoriteTarget("https://example.org/status", "Status")
    private val file = configurationBackup(ssh, listOf(device), tools, listOf(favorite.copy(value = favorite.value + "?q=omit-query")),
        servers, settings)
    private val empty = ConfigurationState(SshData(), emptyList(), tools.copy(df = false), emptyList(),
        BackupServers(null, "", 5201), BackupSettings(ThemeMode.SYSTEM, AppLanguage.SYSTEM, true))
    private fun plan(selected: Set<BackupSection> = BackupSection.entries.toSet(), current: ConfigurationState = empty): RestorePlan {
        var next = 0
        return planRestore(current, decodeBackup(encodeBackup(file)), selected) { "generated-${next++}" }
    }

    @Test fun onlyForwardBackupTransfersTunnelModeAndNoImportTransfersLegacyPermission() {
        val special = endpoint.copy(legacyAlgorithms = true, tunnelOnly = true)
        val data = SshData(profiles = listOf(special))
        val export = encodeSshProfileExport(data, "test").decodeToString()
        assertFalse("legacyAlgorithms" in export || "tunnelOnly" in export)
        val incoming = decodeSshProfileImport(export.encodeToByteArray())
        val imported = PendingSshProfileImport.prepare(SshData(), incoming, { "new" }).apply(SshData()).profiles.single()
        assertFalse(imported.legacyAlgorithms || imported.tunnelOnly)
        assertFalse(PendingSshProfileImport.prepare(data, incoming, { "new" }).apply(data).profiles.single().legacyAlgorithms)
        for (field in listOf("legacyAlgorithms", "tunnelOnly")) {
            val foreign = export.replace("\"alias\":", "\"$field\":true,\"alias\":")
            assertEquals(SshProfileImportFailure.UNKNOWN_FIELD,
                assertFailsWith<SshProfileImportException> { decodeSshProfileImport(foreign.encodeToByteArray()) }.reason)
        }
        val backup = configurationBackup(data, emptyList(), tools, emptyList(), servers, settings)
        val text = encodeBackup(backup).decodeToString()
        assertFalse("legacyAlgorithms" in text)
        assertTrue("\"tunnelOnly\":true" in text)
        assertFails { decodeBackup(text.replace("\"tunnelOnly\":true", "\"tunnelOnly\":true,\"legacyAlgorithms\":true").encodeToByteArray()) }
        val validated = decodeBackup(text.encodeToByteArray())
        val restored = planRestore(empty.copy(ssh = data), validated, setOf(BackupSection.SSH, BackupSection.FORWARDS)) { "new" }
        assertFalse(restored.state.ssh.profiles.single().legacyAlgorithms)
        assertTrue(restored.state.ssh.profiles.single().tunnelOnly)
        val profilesOnly = planRestore(empty, validated, setOf(BackupSection.SSH)) { "new" }.state.ssh
        assertFalse(profilesOnly.profiles.single().tunnelOnly)
        assertFails { encodeBackup(backup.copy(forwards = listOf(ForwardSettings(special.name, emptyList(), null, true)))) }
    }

    @Test fun oldProfilesAndForwardSettingsDefaultToStrictShell() {
        val old = """{"profiles":[{"id":"a","name":"A","host":"localhost","username":"u"}]}"""
        val data = Json.decodeFromString<SshData>(old)
        val profile = data.profiles.single()
        assertTrue(data.valid())
        assertFalse(profile.legacyAlgorithms || profile.tunnelOnly)
        val wire = Json { encodeDefaults = true }
        val defaults = wire.encodeToString(data)
        assertFalse("legacyAlgorithms" in defaults || "tunnelOnly" in defaults)
        val enabled = data.copy(profiles = listOf(profile.copy(tunnelOnly = true, legacyAlgorithms = true, dynamicForwardPort = 1080)))
        assertEquals(enabled, wire.decodeFromString<SshData>(wire.encodeToString(enabled)))
        assertFalse(profile.copy(tunnelOnly = true).valid())
        assertTrue(profile.copy(tunnelOnly = true, dynamicForwardPort = 1080).valid())
        assertFalse("tunnelOnly" in encodeBackup(file).decodeToString())
        assertTrue(decodeBackup(encodeBackup(file)).file.forwards.none { it.tunnelOnly })
    }

    @Test fun serializedTreeExcludesCredentialFieldsAndVaultReferencesInEverySection() {
        val bytes = encodeBackup(file)
        fun visit(element: JsonElement, path: List<String>) {
            when (element) {
                is JsonArray -> element.forEach { visit(it, path) }
                is JsonObject -> element.forEach { (name, value) ->
                    val lower = name.lowercase()
                    val allowedPublic = path == listOf("knownHosts") && name == "publicKey"
                    val allowedFlag = path == listOf("wol", "devices") && name == "secureOnRequired"
                    assertTrue(allowedPublic || allowedFlag || listOf("pass", "secret", "key", "community", "communities", "secureon",
                        "credential", "token").none { it in lower }, (path + name).joinToString("."))
                    visit(value, path + name)
                }
                else -> Unit
            }
        }
        visit(backupDocument(bytes, BACKUP_BYTES), emptyList())
        for (marker in listOf("local-vault-marker", "local-identity-marker", "local-public-material", "omit-query"))
            assertFalse(marker in bytes.decodeToString())
        assertEquals(file, decodeBackup(bytes).file)
    }

    @Test fun recognizableInlineCredentialsCannotBeWrittenEvenToEncryptedBackup() {
        for (command in listOf("snmp-server community fixture", "token=fixture", "Authorization: Bearer fixture")) {
            val withCommand = configurationBackup(ssh.copy(snippets = listOf(SshSnippet("s1", "Lab", command))),
                emptyList(), tools, emptyList(), servers, settings)
            assertFailsWith<BackupContainsCredential> { encodeBackup(withCommand) }
        }
    }

    @Test fun aHalfEditedToolDraftDoesNotBlockTheBackupOfOtherSections() {
        // Revize 69 V5: the ping form accepts "1e0" (toDoubleOrNull) and keeps a port list with a letter as a draft.
        val drafts = tools.copy(seconds = "1e0", ports = "22,ssh", count = "5", payload = "x", subnetInput = "10.0.0.0/8 ")
        val restored = decodeBackup(encodeBackup(configurationBackup(ssh, listOf(device), drafts, emptyList(), servers, settings))).file
        assertEquals("1.0", restored.tools.seconds, "a working interval in another notation stays the same number")
        assertEquals(TOOL_DEFAULT_PORTS, restored.tools.ports, "the form default, not an empty field the restore cannot run")
        assertEquals(TOOL_DEFAULT_PING_PAYLOAD, restored.tools.payload)
        assertEquals(TOOL_DEFAULT_PING_SECONDS, tools.copy(seconds = "abc").portable().seconds)
        assertEquals(TOOL_DEFAULT_PING_SECONDS, tools.copy(seconds = "1e-9").portable().seconds, "1.0E-9 is no form value")
        assertEquals("5", restored.tools.count, "a valid draft stays as typed")
        assertEquals("10.0.0.0/8 ", restored.tools.subnetInput)
        assertEquals(1, restored.wol.toString().split("02:00:00:00:00:01").size - 1, "the other sections are still there")
        assertEquals(tools, tools.portable(), "valid tool values are unchanged")
    }

    @Test fun allSectionsRoundTripThroughTheImportRules() {
        val result = plan()
        val out = result.state
        assertEquals(BackupSection.entries.toSet() - BackupSection.INVENTORY, result.changes.keys)
        val profile = out.ssh.profiles.first()
        assertEquals("Rack", profile.group)
        assertNull(profile.keyRef); assertNull(profile.secretRef)
        assertEquals(profile.id, out.ssh.profiles.last().jumpProfileId)
        assertEquals(endpoint.localForwards, profile.localForwards)
        assertEquals(1080, profile.dynamicForwardPort)
        assertFalse(profile.dynamicForwardNoAuth)
        assertEquals(ssh.consoles.map { it.copy(skipTelnetWarning = false) }, out.ssh.consoles)
        assertEquals(ssh.snippets.single().text, out.ssh.snippets.single().text)
        assertFalse(out.ssh.snippets.single().sendEnter)
        assertEquals(profile.id, out.ssh.snippets.single().profileId)
        assertEquals(ssh.hostKeys, out.ssh.hostKeys)
        assertEquals(listOf(device), out.devices)
        assertEquals(setOf(device.id), result.forgetSecureOn)
        assertEquals(tools, out.tools); assertEquals(listOf(favorite), out.favorites)
        assertEquals(servers, out.servers); assertEquals(settings, out.settings)
        assertEquals(out, plan(current = out).state)
    }

    @Test fun sectionSelectionNeverChangesUnselectedStoresOrPins() {
        assertEquals(empty, plan(emptySet()).state)
        assertEquals(empty.copy(favorites = listOf(favorite)), plan(setOf(BackupSection.FAVORITES)).state)
        val existing = empty.copy(ssh = SshData(profiles = listOf(endpoint.copy(group = "Local"))))
        val snippetsOnly = plan(setOf(BackupSection.SNIPPETS), existing).state.ssh
        assertEquals(existing.ssh.profiles, snippetsOnly.profiles)
        assertEquals(endpoint.id, snippetsOnly.snippets.single().profileId)
        val orphan = plan(setOf(BackupSection.SNIPPETS))
        assertEquals(1, orphan.changes.getValue(BackupSection.SNIPPETS).skipped)
        val conflict = host.copy(publicKey = "ZGVm")
        for (data in listOf(SshData(hostKeys = listOf(conflict)), SshData(rejectedHostKeys = listOf(host)))) {
            val result = plan(setOf(BackupSection.KNOWN_HOSTS), empty.copy(ssh = data))
            assertEquals(data, result.state.ssh)
            assertEquals(1, result.changes.getValue(BackupSection.KNOWN_HOSTS).skipped)
        }
    }

    @Test fun restoringAFullProfileClearsOldGroupJumpAndMovedCredentialBindings() {
        val old = empty.copy(ssh = ssh.copy(profiles = listOf(endpoint.copy(host = "192.0.2.99", group = "Obsolete", jumpProfileId = "p2"),
            ssh.profiles.last().copy(jumpProfileId = null))))
        val direct = configurationBackup(ssh.copy(profiles = listOf(endpoint.copy(group = null), ssh.profiles.last().copy(jumpProfileId = null))),
            emptyList(), tools, emptyList(), servers, settings)
        val restored = planRestore(old, decodeBackup(encodeBackup(direct)), setOf(BackupSection.SSH)) { error("no new profiles") }
        val row = restored.state.ssh.profiles.first()
        assertNull(row.keyRef); assertNull(row.secretRef); assertNull(row.jumpProfileId); assertNull(row.group)
        assertEquals(1, restored.changes.getValue(BackupSection.SSH).changed)
    }

    @Test fun reversedJumpIsPlannedWithoutTheLocalLinkInsteadOfSkippingAsACycle() {
        // Revize 51, kolo 1: locally A -> B; the backup has A direct and B -> A.
        val local = SshData(profiles = listOf(SshProfile("a", "A", "192.0.2.10", username = "operator", jumpProfileId = "b"),
            SshProfile("b", "B", "192.0.2.11", username = "operator")))
        val backup = configurationBackup(SshData(profiles = listOf(SshProfile("x", "A", "192.0.2.10", username = "operator"),
            SshProfile("y", "B", "192.0.2.11", username = "operator", jumpProfileId = "x"))), emptyList(), tools, emptyList(), servers, settings)
        val restored = planRestore(empty.copy(ssh = local), decodeBackup(encodeBackup(backup)), setOf(BackupSection.SSH)) { error("no new profile") }
        val profiles = restored.state.ssh.profiles.associateBy { it.name }
        assertNull(profiles.getValue("A").jumpProfileId)
        assertEquals("a", profiles.getValue("B").jumpProfileId)
        assertEquals(SectionChanges(changed = 2), restored.changes[BackupSection.SSH])
        // Snippets alone never rewrite the local profiles, including their jump links.
        assertEquals(local.profiles, planRestore(empty.copy(ssh = local), decodeBackup(encodeBackup(backup)),
            setOf(BackupSection.SNIPPETS)) { error("no new snippet") }.state.ssh.profiles)
    }

    @Test fun previewListsKeyProfilesThatArriveWithoutALocalKey() {
        // Revize 51, kolo 2: keys never travel in the backup.
        val key = SshKeyInfo("k1", "Lab key", "ssh-ed25519 AAAA lab")
        val keyed = SshProfile("x", "Keyed", "192.0.2.20", username = "operator", authentication = SshAuthentication.KEY, keyRef = "k1")
        val moved = SshProfile("y", "Moved", "192.0.2.21", username = "operator", authentication = SshAuthentication.KEY, keyRef = "k1")
        val backup = decodeBackup(encodeBackup(configurationBackup(SshData(profiles = listOf(keyed, moved,
            SshProfile("z", "Password", "192.0.2.22", username = "operator")), keys = listOf(key)),
            emptyList(), tools, emptyList(), servers, settings)))
        var next = 0
        fun ids() = { "generated-${next++}" }
        // Nothing local: both key profiles are new and keyless; password profiles are never listed.
        assertEquals(setOf("Keyed", "Moved"), planRestore(empty, backup, setOf(BackupSection.SSH), ids()).keyless)
        // Same endpoint keeps the local key; a moved endpoint drops it.
        val local = empty.copy(ssh = SshData(profiles = listOf(keyed.copy(id = "a"), moved.copy(id = "b", host = "192.0.2.99")), keys = listOf(key)))
        assertEquals(setOf("Moved"), planRestore(local, backup, setOf(BackupSection.SSH), ids()).keyless)
        // Profiles not selected are not restored, so nothing is reported.
        assertEquals(emptySet(), planRestore(empty, backup, setOf(BackupSection.WOL), ids()).keyless)
    }

    @Test fun encryptedEnvelopeRejectsForeignVersionsAndUnboundedKdfBeforeDecryption() {
        val bytes = encodeEnvelope("A".repeat(22) + "==", "A".repeat(16), "A".repeat(22) + "==")
        assertTrue(encryptedBackup(bytes))
        assertEquals(BACKUP_ROUNDS, decodeEnvelope(bytes).iterations)
        for ((from, to) in listOf(BACKUP_ENCRYPTED_FORMAT to "future", BACKUP_KDF to "other",
            BACKUP_CIPHER to "other", BACKUP_ROUNDS.toString() to "2147483647"))
            assertFails { decodeEnvelope(bytes.decodeToString().replace(from, to).encodeToByteArray()) }
    }

    @Test fun rejectsTruncationSizeDepthForeignVersionAndInjectedSecrets() {
        val text = encodeBackup(file).decodeToString()
        val samples = listOf(text.dropLast(1), text.replace(BACKUP_FORMAT, "netkit-backup-v2"),
            text.replace("\"username\":", "\"password\":\"fixture\",\"username\":"),
            text.replace("\"secureOnRequired\":", "\"secureOn\":\"fixture\",\"secureOnRequired\":"),
            text.replace("\"knownHosts\":", "\"community\":\"fixture\",\"knownHosts\":"),
            "[".repeat(128) + "]".repeat(128))
        for (input in samples) assertFails { decodeBackup(input.encodeToByteArray()) }
        assertFails { decodeBackup(ByteArray(BACKUP_BYTES + 1)) }
        assertFails { decodeBackup(byteArrayOf(0xc0.toByte())) }
        assertFails { encodeBackup(file.copy(forwards = listOf(ForwardSettings("unknown", emptyList(), null)))) }
        assertFails { encodeBackup(file.copy(servers = servers.copy(iperfPort = 65536))) }
    }

    @Test fun colourSchemeAndPureBlackRoundTripAndOlderBackupsRestoreDefaults() {
        val styled = BackupSettings(ThemeMode.DARK, AppLanguage.EN, false, AppColorScheme.OCEAN, pureBlack = true)
        val bytes = encodeBackup(file.copy(settings = styled))
        val text = bytes.decodeToString()
        assertTrue("\"colorScheme\":\"OCEAN\"" in text && "\"pureBlack\":true" in text, text.takeLast(200))
        assertEquals(styled, decodeBackup(bytes).file.settings)
        // A 2.0 backup has neither field: the restore brings NetKit and Čistě černá off.
        val legacy = text.replace(",\"colorScheme\":\"OCEAN\",\"pureBlack\":true", "")
        assertFalse("colorScheme" in legacy)
        val restored = decodeBackup(legacy.encodeToByteArray()).file.settings
        assertEquals(BackupSettings(ThemeMode.DARK, AppLanguage.EN, false), restored)
        assertEquals(AppColorScheme.NETKIT, restored.colorScheme)
        assertFalse(restored.pureBlack)
        // An unknown future scheme is a foreign file, not a silent default.
        assertFails { decodeBackup(text.replace("\"OCEAN\"", "\"SEPIA\"").encodeToByteArray()) }
    }

    @Test fun settingsMappingKeepsEveryBackedUpField() {
        val stored = AppSettings(theme = ThemeMode.LIGHT, keepScreenOn = false, colorScheme = AppColorScheme.GRAPHITE, pureBlack = true)
        val backup = stored.toBackup(AppLanguage.CS)
        assertEquals(BackupSettings(ThemeMode.LIGHT, AppLanguage.CS, false, AppColorScheme.GRAPHITE, true), backup)
        assertEquals(stored, AppSettings().restoredFrom(backup))
        assertFalse(settingsFileChanges(backup, backup.copy(language = AppLanguage.EN)))
        for (changed in listOf(backup.copy(theme = ThemeMode.DARK), backup.copy(keepScreenOn = true),
            backup.copy(colorScheme = AppColorScheme.ORCHID), backup.copy(pureBlack = false)))
            assertTrue(settingsFileChanges(backup, changed), changed.toString())
    }

    @Test fun settingsSectionRestoresTheColourScheme() {
        val styled = file.copy(settings = settings.copy(colorScheme = AppColorScheme.ORCHID, pureBlack = true))
        val restored = planRestore(empty, decodeBackup(encodeBackup(styled)), setOf(BackupSection.SETTINGS)) { "id" }
        assertEquals(AppColorScheme.ORCHID, restored.state.settings.colorScheme)
        assertTrue(restored.state.settings.pureBlack)
        val untouched = planRestore(empty, decodeBackup(encodeBackup(styled)), setOf(BackupSection.TOOLS)) { "id" }
        assertEquals(empty.settings, untouched.state.settings)
    }
}
