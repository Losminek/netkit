package cz.netkit.shared.ssh

import kotlinx.serialization.Serializable

const val SSH_MAX_SNIPPETS = 100
const val SSH_SNIPPET_NAME_LIMIT = 60
const val SSH_SNIPPET_TEXT_LIMIT = 4096

/**
 * Saved command for the terminal snippet bar. Not a secret: stored in plain app data and exported.
 * [profileId] null means a global snippet; otherwise it is shown only in sessions of that profile.
 */
@Serializable
data class SshSnippet(
    val id: String,
    val name: String,
    val text: String,
    val sendEnter: Boolean = true,
    val profileId: String? = null,
) {
    fun valid(): Boolean = validReference(id) && validSnippetName(name) && validSnippetText(text) &&
        (profileId == null || validReference(profileId))

    /** Exactly what the terminal receives; one line, Enter only when requested. */
    fun payload(): String = text + if (sendEnter) "\r" else ""
}

internal fun validSnippetName(name: String): Boolean = name.isNotBlank() && name.length <= SSH_SNIPPET_NAME_LIMIT &&
    name.none { it.code < 32 || it.code in 127..159 }

/** A snippet is one command line: control characters (including newline and ESC) are refused, not translated. */
internal fun validSnippetText(text: String): Boolean = text.isNotEmpty() && text.length <= SSH_SNIPPET_TEXT_LIMIT &&
    text.none { it.code < 32 || it.code in 127..159 }

/** Global snippets first, then the profile's own, each in saved order. */
fun SshData.snippetsFor(profileId: String?): List<SshSnippet> =
    snippets.filter { it.profileId == null } + snippets.filter { profileId != null && it.profileId == profileId }

private val secretMarkers = listOf(
    "password", "passwd", "secret", "community", "token", "apikey", "api_key", "api-key",
    "pre-shared", "preshared", "psk", "credential", "heslo", "private-key", "privatekey",
)

/** Heuristic warning only (never blocks): snippet text that looks like it carries a credential. */
fun snippetLooksSecret(text: String): Boolean {
    val lower = text.lowercase()
    return secretMarkers.any { it in lower }
}

/**
 * (name, scope) identifies a snippet in the export and in import merging; a second snippet with the same
 * pair would make the profile export fail (DUPLICATE_ALIAS), so saving one is refused up front.
 */
fun snippetNameTaken(data: SshData, snippet: SshSnippet): Boolean =
    data.snippets.any { it.id != snippet.id && it.name == snippet.name && it.profileId == snippet.profileId }

/** Insert or replace by id, keeping order. Returns null when the result would be invalid, duplicate or over the limit. */
fun upsertSnippet(data: SshData, snippet: SshSnippet): SshData? {
    if (!snippet.valid() || snippetNameTaken(data, snippet)) return null
    if (snippet.profileId != null && data.profiles.none { it.id == snippet.profileId }) return null
    val replaced = data.snippets.any { it.id == snippet.id }
    val list = if (replaced) data.snippets.map { if (it.id == snippet.id) snippet else it } else data.snippets + snippet
    if (list.size > SSH_MAX_SNIPPETS) return null
    return data.copy(snippets = list).takeIf { it.valid() }
}

/** Removing a profile also removes its own snippets and clears jump references to it. */
fun removeSshProfile(data: SshData, id: String): SshData = data.copy(
    profileOrder = data.profileOrder - "ssh:$id",
    recentProfiles = data.recentProfiles - "ssh:$id",
    profiles = data.profiles.filterNot { it.id == id }.map { if (it.jumpProfileId == id) it.copy(jumpProfileId = null) else it },
    snippets = data.snippets.filterNot { it.profileId == id },
)
