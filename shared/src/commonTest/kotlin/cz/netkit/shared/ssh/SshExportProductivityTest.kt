package cz.netkit.shared.ssh

import kotlinx.serialization.json.*
import kotlin.test.*

/** Zadání 41: optional proxyJump and snippets in the v2 exchange file, compatible with v1/v2/legacy files. */
class SshExportProductivityTest {
    private val bastion = SshProfile("b", "Bastion", "192.0.2.1", username = "ops")
    private val inner = SshProfile("i", "Inner", "10.0.0.5", username = "admin", jumpProfileId = "b",
        localForwards = listOf(SshLocalForward(8080, "127.0.0.1", 80)), dynamicForwardPort = 1080)
    private val source = SshData(profiles = listOf(bastion, inner), snippets = listOf(
        SshSnippet("s1", "Verze", "show version"), SshSnippet("s2", "Logy", "tail -n 50 /var/log/messages", sendEnter = false, profileId = "i")))

    private fun ids(): () -> String { var next = 0; return { "new-${next++}" } }
    private fun restore(bytes: ByteArray, current: SshData = SshData()): SshData =
        applySshImportPlan(current, planSshProfileImport(current, decodeSshProfileImport(bytes), null, ids()))

    @Test fun roundtripCarriesJumpAliasAndSnippetsButNotForwards() {
        val bytes = encodeSshProfileExport(source, "netkit-android")
        val root = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        assertEquals(setOf("format", "schema", "source", "profiles", "skipped", "snippets"), root.keys)
        val rows = root.getValue("profiles").jsonArray.map { it.jsonObject }
        assertFalse("proxyJump" in rows[0])
        assertEquals("Bastion", rows[1].getValue("proxyJump").jsonPrimitive.content)
        assertTrue(rows.none { "localForwards" in it || "dynamicForwardPort" in it })
        val restored = restore(bytes)
        val (b, i) = restored.profiles
        assertEquals(b.id, i.jumpProfileId)
        assertEquals(emptyList(), i.localForwards)
        assertEquals(listOf("Verze" to null, "Logy" to i.id), restored.snippets.map { it.name to it.profileId })
        assertEquals(listOf(false, false), restored.snippets.map { it.sendEnter }) // Enter only after the user enables it.
        assertTrue(restored.valid())
    }

    @Test fun fileWithoutNewFieldsIsUnchangedForOlderImporters() {
        val plain = SshData(profiles = listOf(bastion))
        val root = Json.parseToJsonElement(encodeSshProfileExport(plain, "netkit-android").decodeToString()).jsonObject
        assertEquals(setOf("format", "schema", "source", "profiles", "skipped"), root.keys)
        assertEquals(setOf("alias", "host", "port", "username", "authentication", "startupCommand", "keepaliveSeconds"),
            root.getValue("profiles").jsonArray.single().jsonObject.keys)
    }

    @Test fun olderFilesStillImport() {
        val v1 = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"A","host":"192.0.2.9","port":22,"username":"u"}],"skipped":[{"alias":"J","reason":"PROXY_JUMP"}]}"""
        val v2 = """{"format":"netkit-ssh-profiles","schema":2,"source":"netkit-android","profiles":[{"alias":"A","host":"192.0.2.9","port":22,"username":"u","authentication":"PASSWORD","startupCommand":"","keepaliveSeconds":30}],"skipped":[]}"""
        for (text in listOf(v1, v2, LEGACY_SSH_EXPORT)) {
            val decoded = decodeSshProfileImport(text.encodeToByteArray())
            assertEquals(emptyList(), decoded.snippets)
            assertTrue(decoded.profiles.all { it.proxyJump == null })
            assertTrue(restore(text.encodeToByteArray()).valid())
        }
    }

    @Test fun v1FromPcScriptMayCarryProxyJumpButNotSnippets() {
        val v1 = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"jump","host":"192.0.2.1","port":22,"username":"u"},{"alias":"db","host":"10.0.0.9","port":22,"username":"u","proxyJump":"jump"}],"skipped":[]}"""
        val data = restore(v1.encodeToByteArray())
        assertEquals(data.profiles[0].id, data.profiles[1].jumpProfileId)
        val withSnippets = v1.replace("\"skipped\":[]", "\"skipped\":[],\"snippets\":[]")
        assertEquals(SshProfileImportFailure.UNKNOWN_FIELD,
            assertFailsWith<SshProfileImportException> { decodeSshProfileImport(withSnippets.encodeToByteArray()) }.reason)
    }

    @Test fun unresolvedJumpAliasMovesRowToSkippedAndKeepsOthers() {
        val text = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"ok","host":"192.0.2.1","port":22,"username":"u"},{"alias":"db","host":"10.0.0.9","port":22,"username":"u","proxyJump":"nowhere"}],"skipped":[]}"""
        val plan = planSshProfileImport(SshData(), decodeSshProfileImport(text.encodeToByteArray()), null, ids())
        assertEquals(listOf("ok"), plan.newProfiles.map { it.after.name })
        assertEquals(listOf("new-0", "new-1"), plan.generatedIds) // The skipped row also drew an id.
        assertEquals(listOf(SshImportSkipped("db", SshImportSkipReason.PROXY_JUMP)), plan.skipped)
    }

    @Test fun jumpResolvesToExistingLocalProfileByAlias() {
        val current = SshData(profiles = listOf(bastion))
        val text = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"db","host":"10.0.0.9","port":22,"username":"u","proxyJump":"Bastion"}],"skipped":[]}"""
        assertEquals("b", restore(text.encodeToByteArray(), current).profiles.last().jumpProfileId)
    }

    @Test fun cyclesAndOverlongChainsAreSkippedTransitively() {
        val cycle = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"x","host":"192.0.2.1","port":22,"username":"u","proxyJump":"y"},{"alias":"y","host":"192.0.2.2","port":22,"username":"u","proxyJump":"x"},{"alias":"z","host":"192.0.2.3","port":22,"username":"u","proxyJump":"x"}],"skipped":[]}"""
        val plan = planSshProfileImport(SshData(), decodeSshProfileImport(cycle.encodeToByteArray()), null, ids())
        assertEquals(emptyList(), plan.newProfiles)
        assertEquals(setOf("x", "y", "z"), plan.skipped.map { it.alias }.toSet())
        val rows = (0..4).joinToString(",") { i ->
            """{"alias":"h$i","host":"192.0.2.${i + 1}","port":22,"username":"u"""" + (if (i > 0) ""","proxyJump":"h${i - 1}"""" else "") + "}"
        }
        val long = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[$rows],"skipped":[]}"""
        val chained = planSshProfileImport(SshData(), decodeSshProfileImport(long.encodeToByteArray()), null, ids())
        assertEquals(listOf("h0", "h1", "h2", "h3"), chained.newProfiles.map { it.after.name })
        assertEquals(listOf(SshImportSkipped("h4", SshImportSkipReason.PROXY_JUMP)), chained.skipped)
    }

    /** Review of 41 (P2): iOS cannot connect through a jump host, so such rows must not import as direct profiles. */
    @Test fun platformWithoutProxyJumpSkipsJumpRowsInsteadOfConnectingDirectly() {
        val text = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"jump","host":"192.0.2.1","port":22,"username":"u"},{"alias":"db","host":"10.0.0.9","port":22,"username":"u","proxyJump":"jump"}],"skipped":[]}"""
        val plan = planSshProfileImport(SshData(), decodeSshProfileImport(text.encodeToByteArray()), null, supportsProxyJump = false, generateId = ids())
        assertEquals(listOf("jump"), plan.newProfiles.map { it.after.name })
        assertTrue(plan.newProfiles.all { it.after.jumpProfileId == null })
        assertEquals(listOf(SshImportSkipped("db", SshImportSkipReason.PROXY_JUMP)), plan.skipped)
        // An update of a local profile that already has a jump host is skipped too (it would stay unusable or go direct).
        val current = SshData(profiles = listOf(bastion, inner))
        val update = """{"format":"netkit-ssh-profiles","schema":2,"profiles":[{"alias":"Inner","host":"10.0.0.6","port":22,"username":"admin","authentication":"PASSWORD","startupCommand":"","keepaliveSeconds":30}],"skipped":[]}"""
        val skipped = planSshProfileImport(current, decodeSshProfileImport(update.encodeToByteArray()), null, supportsProxyJump = false, generateId = ids())
        assertEquals(emptyList(), skipped.updatedProfiles + skipped.unchangedProfiles)
        assertEquals(listOf(SshImportSkipped("Inner", SshImportSkipReason.PROXY_JUMP)), skipped.skipped)
        // Android keeps the jump link.
        assertEquals("b", planSshProfileImport(current, decodeSshProfileImport(update.encodeToByteArray()), null, ids()).updatedProfiles.single().after.jumpProfileId)
    }

    @Test fun rowWithoutProxyJumpKeepsLocalLink() {
        val current = SshData(profiles = listOf(bastion, inner))
        val text = """{"format":"netkit-ssh-profiles","schema":2,"profiles":[{"alias":"Inner","host":"10.0.0.6","port":22,"username":"admin","authentication":"PASSWORD","startupCommand":"","keepaliveSeconds":30}],"skipped":[]}"""
        val updated = restore(text.encodeToByteArray(), current).profiles.single { it.id == "i" }
        assertEquals("b", updated.jumpProfileId)
        assertEquals(inner.localForwards, updated.localForwards) // Local-only forwards survive an update.
        assertEquals(1080, updated.dynamicForwardPort)
    }

    @Test fun snippetsMergeByNameAndScope() {
        val current = SshData(profiles = listOf(bastion), snippets = listOf(SshSnippet("old", "Verze", "show ver")))
        val bytes = encodeSshProfileExport(source, "netkit-android")
        val plan = planSshProfileImport(current, decodeSshProfileImport(bytes), null, ids())
        assertEquals(1, plan.updatedSnippets)
        assertEquals(1, plan.newSnippets)
        assertEquals(listOf(SshSnippet("old", "Verze", "show ver") to SshSnippet("old", "Verze", "show version", sendEnter = false)),
            plan.snippetChanges.filter { it.before != null }.map { it.before to it.after })
        assertEquals(listOf("new-0", "new-1"), plan.generatedIds) // Inner profile, then its snippet.
        val result = applySshImportPlan(current, plan)
        assertEquals(listOf("old", "new-1"), result.snippets.map { it.id })
        assertEquals("show version", result.snippets[0].text)
        assertFalse(result.snippets[0].sendEnter)
        // Same text from the file keeps the local Enter choice and is not a change.
        val enabled = result.copy(snippets = result.snippets.map { it.copy(sendEnter = true) })
        assertEquals(emptyList(), planSshProfileImport(enabled, decodeSshProfileImport(bytes), null, ids()).snippetChanges)
        assertEquals(0, planSshProfileImport(result, decodeSshProfileImport(bytes), null, ids()).let { it.newSnippets + it.updatedSnippets })
    }

    @Test fun invalidSnippetRowsRejectWholeFile() {
        fun doc(snippets: String) = """{"format":"netkit-ssh-profiles","schema":2,"profiles":[{"alias":"A","host":"192.0.2.9","port":22,"username":"u","authentication":"PASSWORD","startupCommand":"","keepaliveSeconds":30}],"skipped":[],"snippets":$snippets}"""
        fun reason(snippets: String) = assertFailsWith<SshProfileImportException> { decodeSshProfileImport(doc(snippets).encodeToByteArray()) }.reason
        assertEquals(SshProfileImportFailure.INVALID_PROFILE, reason("""[{"name":"n","text":"a\nb","sendEnter":true}]"""))
        assertEquals(SshProfileImportFailure.INVALID_PROFILE, reason("""[{"name":"n","text":"x","sendEnter":true,"profile":"Missing"}]"""))
        assertEquals(SshProfileImportFailure.UNKNOWN_FIELD, reason("""[{"name":"n","text":"x","sendEnter":true,"id":"s"}]"""))
        assertEquals(SshProfileImportFailure.FORMAT, reason("""[{"name":"n","text":"x","sendEnter":"yes"}]"""))
        assertEquals(SshProfileImportFailure.DUPLICATE_ALIAS, reason("""[{"name":"n","text":"x","sendEnter":true},{"name":"n","text":"y","sendEnter":true}]"""))
        val many = (0..SSH_MAX_SNIPPETS).joinToString(",") { """{"name":"n$it","text":"x","sendEnter":true}""" }
        assertEquals(SshProfileImportFailure.LIMIT, reason("[$many]"))
        assertEquals(1, decodeSshProfileImport(doc("""[{"name":"n","text":"x","sendEnter":true,"profile":"A"}]""").encodeToByteArray()).snippets.size)
    }

    @Test fun selfJumpOrInvalidAliasIsInvalidProfile() {
        val self = """{"format":"netkit-ssh-profiles","schema":1,"profiles":[{"alias":"x","host":"192.0.2.1","port":22,"username":"u","proxyJump":"x"}],"skipped":[]}"""
        assertEquals(SshProfileImportFailure.INVALID_PROFILE,
            assertFailsWith<SshProfileImportException> { decodeSshProfileImport(self.encodeToByteArray()) }.reason)
    }

    @Test fun stalePlanDetectsSnippetEdits() {
        val current = SshData(profiles = listOf(bastion))
        val plan = planSshProfileImport(current, decodeSshProfileImport(encodeSshProfileExport(source, "netkit-android")), null, ids())
        val edited = current.copy(snippets = listOf(SshSnippet("x", "n", "x")))
        assertEquals(SshProfileImportFailure.STALE_PLAN, assertFailsWith<SshProfileImportException> { applySshImportPlan(edited, plan) }.reason)
    }
}

class SshLegacyStoreFieldsTest {
    private val base = """{"schema":1,"profiles":[{"id":"x","name":"A","host":"192.0.2.1","port":22,"username":"u","authentication":"PASSWORD","secretRef":null,"keyRef":null,"startupCommand":"","keepaliveSeconds":30ROW}],"hostKeys":[],"keys":[],"rejectedHostKeys":[]ROOT}"""
    private fun decode(row: String, root: String = "") = decodeSshProfileImport(base.replace("ROW", row).replace("ROOT", root).encodeToByteArray())

    @Test fun defaultValuedNewStoreFieldsAreTolerated() {
        assertEquals(1, decode(""","jumpProfileId":null,"localForwards":[],"dynamicForwardPort":null,"dynamicForwardNoAuth":false""", ""","snippets":[]""").profiles.size)
    }

    @Test fun nonDefaultNewStoreFieldsRejectLegacyFile() {
        for (row in listOf(""","jumpProfileId":"y"""", ""","dynamicForwardPort":1080""", ""","dynamicForwardNoAuth":true""", ""","localForwards":[{"localPort":8080,"host":"h","port":80}]"""))
            assertEquals(SshProfileImportFailure.FORMAT, assertFailsWith<SshProfileImportException> { decode(row) }.reason, row)
        assertEquals(SshProfileImportFailure.FORMAT, assertFailsWith<SshProfileImportException> {
            decode("", ""","snippets":[{"id":"s","name":"n","text":"x"}]""") }.reason)
    }
}
