package cz.netkit.shared.ssh

import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

const val SSH_PROFILE_IMPORT_LIMIT = 256 * 1024
private const val MAX_IMPORT_ROWS = 200

enum class SshProfileImportFailure {
    SIZE, UTF8, FORMAT, SCHEMA, UNKNOWN_FIELD, DUPLICATE_ALIAS, INVALID_PROFILE, LIMIT,
    INVALID_REFERENCE, DUPLICATE_ID, AMBIGUOUS_ALIAS, INVALID_DATA, STALE_PLAN,
}

class SshProfileImportException(val reason: SshProfileImportFailure) : IllegalArgumentException(reason.name)

enum class SshImportSkipReason { PROXY_JUMP, PROXY_COMMAND, MATCH, WILDCARD, MISSING_HOST, UNSUPPORTED_OPTION }
data class SshImportSkipped(val alias: String, val reason: SshImportSkipReason)
data class SshImportProfile(val alias: String, val host: String, val port: Int, val username: String, val group: String? = null,
    // null means v1: preserve local settings; v2/legacy always carry all three settings.
    val authentication: SshAuthentication? = null, val startupCommand: String = "", val keepaliveSeconds: Int = 30,
    /** ProxyJump as an alias of another profile (this file or already on the device); null keeps the local link. */
    val proxyJump: String? = null)
/** [profile] is an alias of a profile in the same file; null means a global snippet. */
data class SshImportSnippet(val name: String, val text: String, val sendEnter: Boolean, val profile: String? = null)
data class SshProfileImport(val profiles: List<SshImportProfile>, val skipped: List<SshImportSkipped>, val source: String? = null,
    val snippets: List<SshImportSnippet> = emptyList())

/** Source/skipped are preview metadata only, never persisted in SshData. */
data class SshImportEntry(val incoming: SshImportProfile, val before: SshProfile?, val after: SshProfile) {
    val detachedSecretRef: String? get() = before?.secretRef?.takeIf { after.secretRef == null }
}
/** [before] null means a new snippet. Imported snippets never send Enter until the user enables it. */
data class SshSnippetChange(val before: SshSnippet?, val after: SshSnippet)
class SshImportPlan internal constructor(
    internal val baselineProfiles: List<SshProfile>,
    val newProfiles: List<SshImportEntry>,
    val updatedProfiles: List<SshImportEntry>,
    val unchangedProfiles: List<SshImportEntry>,
    val skipped: List<SshImportSkipped>,
    val source: String?,
    internal val baselineSnippets: List<SshSnippet> = emptyList(),
    /** Complete snippet list after the import (local snippets plus added/replaced ones). */
    internal val snippetsAfter: List<SshSnippet> = baselineSnippets,
    val newSnippets: Int = 0,
    val updatedSnippets: Int = 0,
    /** Every added or changed snippet with its previous version (null = new), for an explicit preview. */
    val snippetChanges: List<SshSnippetChange> = emptyList(),
    /**
     * Every id [planSshProfileImport] drew from its generator, in call order. Re-planning the same
     * incoming file against the same (fresh) data draws ids in the same order, so a confirmation can
     * replay exactly these ids (profiles, including rows later skipped for ProxyJump, and snippets).
     */
    val generatedIds: List<String> = emptyList(),
) {
    val detachedSecretRefs: List<String> = updatedProfiles.mapNotNull { it.detachedSecretRef }.distinct()
}

private fun fail(reason: SshProfileImportFailure): Nothing = throw SshProfileImportException(reason)
private fun validAlias(alias: String) = alias.isNotBlank() && alias.length <= 100 &&
    alias.none { it.code < 32 || it.code in 127..159 }
private fun SshImportProfile.profile(id: String) = SshProfile(id, alias, host, port, username, authentication ?: SshAuthentication.PASSWORD,
    startupCommand = startupCommand, keepaliveSeconds = keepaliveSeconds, group = group)
private const val MAX_IMPORT_SNIPPETS = SSH_MAX_SNIPPETS

private fun validateIncoming(incoming: SshProfileImport) {
    if (incoming.profiles.size > MAX_IMPORT_ROWS || incoming.skipped.size > MAX_IMPORT_ROWS) fail(SshProfileImportFailure.LIMIT)
    if ((incoming.source?.length ?: 0) > 64) fail(SshProfileImportFailure.FORMAT)
    val aliases = incoming.profiles.map { it.alias } + incoming.skipped.map { it.alias }
    if (aliases.distinct().size != aliases.size) fail(SshProfileImportFailure.DUPLICATE_ALIAS)
    if (incoming.profiles.any { !validAlias(it.alias) || !it.profile("validation").valid() ||
            it.proxyJump != null && (!validAlias(it.proxyJump) || it.proxyJump == it.alias) } ||
        incoming.skipped.any { !validAlias(it.alias) }) fail(SshProfileImportFailure.INVALID_PROFILE)
    if (incoming.snippets.size > MAX_IMPORT_SNIPPETS) fail(SshProfileImportFailure.LIMIT)
    val profileAliases = incoming.profiles.map { it.alias }.toSet()
    if (incoming.snippets.any { !validSnippetName(it.name) || !validSnippetText(it.text) || it.profile != null && it.profile !in profileAliases })
        fail(SshProfileImportFailure.INVALID_PROFILE)
    val snippetKeys = incoming.snippets.map { it.name to it.profile }
    if (snippetKeys.distinct().size != snippetKeys.size) fail(SshProfileImportFailure.DUPLICATE_ALIAS)
}

private fun JsonObject.allowOnly(fields: Set<String>) {
    if (keys.any { it !in fields }) fail(SshProfileImportFailure.UNKNOWN_FIELD)
}
private fun JsonObject.string(name: String): String = (get(name) as? JsonPrimitive)
    ?.takeIf { it.isString }?.content ?: fail(SshProfileImportFailure.FORMAT)
private fun JsonObject.optionalString(name: String): String? = if (containsKey(name)) string(name) else null
private fun JsonObject.integer(name: String, reason: SshProfileImportFailure): Int = (get(name) as? JsonPrimitive)
    ?.takeUnless { it.isString }?.intOrNull ?: fail(reason)
private fun JsonObject.rows(name: String): JsonArray = get(name) as? JsonArray ?: fail(SshProfileImportFailure.FORMAT)

/** Validate every row, including skipped rows, before exposing anything to the caller. */
fun decodeSshProfileImport(bytes: ByteArray): SshProfileImport {
    if (bytes.size > SSH_PROFILE_IMPORT_LIMIT) fail(SshProfileImportFailure.SIZE)
    val text = try { bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF") }
    catch (_: CharacterCodingException) { fail(SshProfileImportFailure.UTF8) }
    if (jsonNestingDepth(text) > JSON_MAX_DEPTH) fail(SshProfileImportFailure.FORMAT)
    try {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: fail(SshProfileImportFailure.FORMAT)
        if (!root.containsKey("format")) return decodeLegacyProfiles(root).also(::validateIncoming)
        root.allowOnly(setOf("format", "schema", "source", "profiles", "skipped", "snippets"))
        if (root.string("format") != "netkit-ssh-profiles") fail(SshProfileImportFailure.FORMAT)
        val schema = root.integer("schema", SshProfileImportFailure.SCHEMA)
        if (schema !in 1..2) fail(SshProfileImportFailure.SCHEMA)
        // Optional v2 extension (zadání 41); absent in older files, which therefore import unchanged.
        if (schema != 2 && root.containsKey("snippets")) fail(SshProfileImportFailure.UNKNOWN_FIELD)
        val snippets = if (root.containsKey("snippets")) root.rows("snippets") else JsonArray(emptyList())
        if (snippets.size > MAX_IMPORT_SNIPPETS) fail(SshProfileImportFailure.LIMIT)
        val profiles = root.rows("profiles")
        val skipped = root.rows("skipped")
        if (profiles.size > MAX_IMPORT_ROWS || skipped.size > MAX_IMPORT_ROWS) fail(SshProfileImportFailure.LIMIT)
        return SshProfileImport(
            profiles.map { element ->
                val row = element as? JsonObject ?: fail(SshProfileImportFailure.FORMAT)
                row.allowOnly(setOf("alias", "group", "host", "port", "username", "proxyJump") +
                    if (schema == 2) setOf("authentication", "startupCommand", "keepaliveSeconds") else emptySet())
                SshImportProfile(row.string("alias"), row.string("host"),
                    row.integer("port", SshProfileImportFailure.INVALID_PROFILE), row.string("username"), row.optionalString("group"),
                    authentication = if (schema == 2) row.authentication() else null,
                    startupCommand = if (schema == 2) row.string("startupCommand") else "",
                    keepaliveSeconds = if (schema == 2) row.integer("keepaliveSeconds", SshProfileImportFailure.INVALID_PROFILE) else 30,
                    proxyJump = row.optionalString("proxyJump"))
            },
            skipped.map { element ->
                val row = element as? JsonObject ?: fail(SshProfileImportFailure.FORMAT)
                row.allowOnly(setOf("alias", "reason"))
                val reason = row.string("reason")
                SshImportSkipped(row.string("alias"), SshImportSkipReason.entries.find { it.name == reason }
                    ?: fail(SshProfileImportFailure.FORMAT))
            }, root.optionalString("source"),
            snippets.map { element ->
                val row = element as? JsonObject ?: fail(SshProfileImportFailure.FORMAT)
                row.allowOnly(setOf("name", "text", "sendEnter", "profile"))
                val enter = (row["sendEnter"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                    ?: fail(SshProfileImportFailure.FORMAT)
                SshImportSnippet(row.string("name"), row.string("text"), enter, row.optionalString("profile"))
            },
        ).also(::validateIncoming)
    } catch (error: SshProfileImportException) { throw error }
    catch (_: SerializationException) { fail(SshProfileImportFailure.FORMAT) }
    catch (_: IllegalArgumentException) { fail(SshProfileImportFailure.FORMAT) }
}

private fun JsonObject.authentication(): SshAuthentication =
    (get("authentication") as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { value ->
        SshAuthentication.entries.find { it.name == value }
    } ?: fail(SshProfileImportFailure.INVALID_PROFILE)

/** Only the credential-free export of the old serializer, never a device backup. */
private fun decodeLegacyProfiles(root: JsonObject): SshProfileImport {
    // Store fields added later (zadání 41) are tolerated only at their empty defaults: never data to import.
    root.allowOnly(setOf("schema", "profiles", "hostKeys", "keys", "rejectedHostKeys", "snippets"))
    if (!root.containsKey("schema")) fail(SshProfileImportFailure.FORMAT)
    if (root.integer("schema", SshProfileImportFailure.SCHEMA) != 1) fail(SshProfileImportFailure.SCHEMA)
    for (field in listOf("hostKeys", "keys", "rejectedHostKeys")) {
        if (root.rows(field).isNotEmpty()) fail(SshProfileImportFailure.FORMAT)
    }
    if (root.containsKey("snippets") && root.rows("snippets").isNotEmpty()) fail(SshProfileImportFailure.FORMAT)
    val rows = root.rows("profiles")
    if (rows.size > MAX_IMPORT_ROWS) fail(SshProfileImportFailure.LIMIT)
    return SshProfileImport(rows.map { element ->
        val row = element as? JsonObject ?: fail(SshProfileImportFailure.FORMAT)
        row.allowOnly(setOf("id", "name", "host", "port", "username", "authentication",
            "secretRef", "keyRef", "startupCommand", "keepaliveSeconds", "jumpProfileId", "localForwards", "dynamicForwardPort", "dynamicForwardNoAuth"))
        for (field in listOf("secretRef", "keyRef", "jumpProfileId", "dynamicForwardPort")) {
            if (row.containsKey(field) && row[field] != JsonNull) fail(SshProfileImportFailure.FORMAT)
        }
        if (row.containsKey("localForwards") && row.rows("localForwards").isNotEmpty()) fail(SshProfileImportFailure.FORMAT)
        if (row.containsKey("dynamicForwardNoAuth") && (row["dynamicForwardNoAuth"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != false)
            fail(SshProfileImportFailure.FORMAT)
        row.string("id") // Ignore the old identity; the planner generates a new local one.
        SshImportProfile(row.string("name"), row.string("host"),
            row.integer("port", SshProfileImportFailure.INVALID_PROFILE), row.string("username"),
            authentication = row.authentication(), startupCommand = row.string("startupCommand"),
            keepaliveSeconds = row.integer("keepaliveSeconds", SshProfileImportFailure.INVALID_PROFILE))
    }, emptyList())
}

/**
 * Exact alias match. v1 preserves local settings; v2/legacy replace portable settings; a changed endpoint detaches its saved password.
 * ProxyJump aliases resolve against this file first, then unique local names; an unresolved alias, a cycle or a chain over
 * [SSH_MAX_JUMP_HOPS] moves the row to skipped (PROXY_JUMP). A row without proxyJump keeps the local jump link.
 * Without [supportsProxyJump] (iOS: its transport connects only to the target) every row with a proxyJump,
 * or updating a local profile that has a jump host, is skipped as PROXY_JUMP: never a silent direct connection.
 */
fun planSshProfileImport(current: SshData, incoming: SshProfileImport, keyRef: String?, generateId: () -> String): SshImportPlan =
    planSshProfileImport(current, incoming, keyRef, supportsProxyJump = true, generateId = generateId)

/**
 * As above; [supportsProxyJump] = false for a platform whose transport has no jump hosts (iOS).
 * [replaceJumps] = true (configuration restore of whole profiles): a row without proxyJump means a direct
 * connection, so the local jump link is dropped before the chains are validated.
 */
fun planSshProfileImport(current: SshData, incoming: SshProfileImport, keyRef: String?, supportsProxyJump: Boolean,
    generateId: () -> String, replaceJumps: Boolean = false): SshImportPlan {
    if (!current.valid()) fail(SshProfileImportFailure.INVALID_DATA)
    val drawn = mutableListOf<String>()
    @Suppress("NAME_SHADOWING") val generateId: () -> String = { generateId().also { drawn += it } }
    validateIncoming(incoming)
    if (keyRef != null && !validReference(keyRef)) fail(SshProfileImportFailure.INVALID_REFERENCE)
    val byName = current.profiles.groupBy { it.name }
    val ids = current.profiles.map { it.id }.toMutableSet()
    class Row(val incoming: SshImportProfile, val before: SshProfile?, val id: String)
    val rows = incoming.profiles.map { row ->
        val matches = byName[row.alias].orEmpty()
        if (matches.size > 1) fail(SshProfileImportFailure.AMBIGUOUS_ALIAS)
        val before = matches.singleOrNull()
        val id = before?.id ?: generateId().also { id ->
            if (!validReference(id)) fail(SshProfileImportFailure.INVALID_REFERENCE)
            if (!ids.add(id)) fail(SshProfileImportFailure.DUPLICATE_ID)
        }
        Row(row, before, id)
    }
    val aliasIds = byName.filterValues { it.size == 1 }.mapValues { it.value.single().id } + rows.associate { it.incoming.alias to it.id }
    val jumpSkipped = mutableListOf<SshImportSkipped>()
    var entries = rows.mapNotNull { item ->
        val row = item.incoming
        if (!supportsProxyJump && (row.proxyJump != null || item.before?.jumpProfileId != null)) {
            jumpSkipped += SshImportSkipped(row.alias, SshImportSkipReason.PROXY_JUMP); return@mapNotNull null
        }
        val jump = if (row.proxyJump == null) item.before?.jumpProfileId.takeUnless { replaceJumps }
            else aliasIds[row.proxyJump] ?: run { jumpSkipped += SshImportSkipped(row.alias, SshImportSkipReason.PROXY_JUMP); return@mapNotNull null }
        val before = item.before
        val after = if (before == null) row.profile(item.id).copy(
            authentication = row.authentication ?: if (keyRef == null) SshAuthentication.PASSWORD else SshAuthentication.KEY,
            keyRef = keyRef.takeIf { row.authentication == null || row.authentication == SshAuthentication.KEY },
            jumpProfileId = jump)
        else {
            val targetChanged = before.host != row.host || before.port != row.port || before.username != row.username
            val authentication = row.authentication ?: before.authentication
            val authenticationChanged = authentication != before.authentication
            before.copy(legacyAlgorithms = false, group = row.group ?: before.group, host = row.host, port = row.port, username = row.username,
                authentication = authentication,
                startupCommand = if (row.authentication == null) before.startupCommand else row.startupCommand,
                keepaliveSeconds = if (row.authentication == null) before.keepaliveSeconds else row.keepaliveSeconds,
                secretRef = if (targetChanged || authenticationChanged && authentication != SshAuthentication.PASSWORD) null else before.secretRef,
                keyRef = if (authenticationChanged && authentication != SshAuthentication.KEY) null else before.keyRef,
                jumpProfileId = jump)
        }
        SshImportEntry(row, before, after)
    }
    // Dropping a row can break a chain that pointed at it, so validate until stable.
    while (true) {
        val replacements = entries.associate { it.after.id to it.after }
        val result = current.profiles.map { replacements[it.id] ?: it } + entries.filter { it.before == null }.map { it.after }
        val broken = entries.filter { it.incoming.proxyJump != null && resolveSshJumpChain(result, it.after) !is SshJumpResolution.Chain }
        if (broken.isEmpty()) break
        entries = entries - broken.toSet()
        jumpSkipped += broken.map { SshImportSkipped(it.incoming.alias, SshImportSkipReason.PROXY_JUMP) }
    }
    val acceptedIds = entries.associate { it.incoming.alias to it.after.id }
    val snippets = current.snippets.toMutableList()
    val snippetIds = snippets.map { it.id }.toMutableSet()
    val changes = mutableListOf<SshSnippetChange>()
    // A file must not turn a familiar snippet into a different command that one tap sends with Enter:
    // new and text-changed snippets arrive with sendEnter = false; the preview lists old → new text.
    for (snippet in incoming.snippets) {
        val profileId = snippet.profile?.let { acceptedIds[it] }
        if (snippet.profile != null && profileId == null) continue // Its profile was skipped.
        val index = snippets.indexOfFirst { it.name == snippet.name && it.profileId == profileId }
        if (index >= 0) {
            val before = snippets[index]
            if (before.text == snippet.text) continue // Same command: keep the local Enter choice.
            val replaced = before.copy(text = snippet.text, sendEnter = false)
            snippets[index] = replaced; changes += SshSnippetChange(before, replaced)
        } else {
            val id = generateId()
            if (!validReference(id)) fail(SshProfileImportFailure.INVALID_REFERENCE)
            if (!snippetIds.add(id)) fail(SshProfileImportFailure.DUPLICATE_ID)
            val added = SshSnippet(id, snippet.name, snippet.text, sendEnter = false, profileId = profileId)
            snippets += added; changes += SshSnippetChange(null, added)
        }
    }
    if (snippets.size > SSH_MAX_SNIPPETS) fail(SshProfileImportFailure.LIMIT)
    val added = entries.filter { it.before == null }
    val updated = entries.filter { it.before != null && it.before != it.after }
    val unchanged = entries.filter { it.before != null && it.before == it.after }
    return SshImportPlan(current.profiles.toList(), added, updated, unchanged, incoming.skipped.toList() + jumpSkipped, incoming.source,
        current.snippets.toList(), snippets.toList(), changes.count { it.before == null }, changes.count { it.before != null },
        changes.toList(), drawn.toList())
}

/** Compare before applying: never overwrite edits made after the user saw the preview. */
fun applySshImportPlan(current: SshData, plan: SshImportPlan): SshData {
    if (!current.valid()) fail(SshProfileImportFailure.INVALID_DATA)
    if (current.profiles != plan.baselineProfiles || current.snippets != plan.baselineSnippets) fail(SshProfileImportFailure.STALE_PLAN)
    if (current.profiles.size + plan.newProfiles.size > MAX_IMPORT_ROWS) fail(SshProfileImportFailure.LIMIT)
    val replacements = plan.updatedProfiles.associate { it.after.id to it.after }
    val result = current.copy(profiles = current.profiles.map { replacements[it.id] ?: it } + plan.newProfiles.map { it.after },
        snippets = plan.snippetsAfter)
    if (!result.valid()) fail(SshProfileImportFailure.INVALID_DATA)
    return result
}


/** Prepared SSH v2 controller transaction. Preview IDs and credential detachment are shared
 * by the individual importer and the configuration restore. */
class PendingSshProfileImport private constructor(val incoming: SshProfileImport, val plan: SshImportPlan,
    private val replaceJumps: Boolean) {
    companion object {
        fun prepare(current: SshData, incoming: SshProfileImport, generateId: () -> String, replaceJumps: Boolean = false) =
            PendingSshProfileImport(incoming, planSshProfileImport(current, incoming, null, supportsProxyJump = true,
                generateId = generateId, replaceJumps = replaceJumps), replaceJumps)
    }

    fun apply(current: SshData, keyRef: String? = null): SshData {
        val result = applySshImportPlan(current, plan)
        if (keyRef == null) return result
        val ids = plan.generatedIds.iterator()
        val withKey = planSshProfileImport(current, incoming, keyRef, supportsProxyJump = true, generateId = {
            if (ids.hasNext()) ids.next() else throw SshProfileImportException(SshProfileImportFailure.STALE_PLAN)
        }, replaceJumps = replaceJumps)
        return applySshImportPlan(current, withKey)
    }
}
