package cz.netkit.shared.ssh

sealed interface TerminalProfile {
    val id: String
    val name: String
    val host: String
    val group: String?
}

val TerminalProfile.listKey: String get() = if (this is SshProfile) "ssh:$id" else "console:$id"

fun validProfileGroup(group: String?) = group == null ||
    (group.isNotBlank() && group.length <= 60 && group.none(Char::isISOControl))

internal fun validProfileKeys(keys: List<String>) = keys.size <= 400 && keys.distinct().size == keys.size &&
    keys.all { (it.startsWith("ssh:") || it.startsWith("console:")) && validReference(it.substringAfter(':')) }

enum class ProfileSort { MANUAL, ALPHABETICAL, RECENT }

private fun SshData.manualProfiles(): List<TerminalProfile> {
    val profilesByKey = (consoles + profiles).associateBy { it.listKey }.toMutableMap()
    return profileOrder.mapNotNull(profilesByKey::remove) + profilesByKey.values
}

fun SshData.profileGroups(query: String, sort: ProfileSort): Map<String?, List<TerminalProfile>> {
    val needle = query.trim()
    val matching = manualProfiles().filter { profile ->
        listOfNotNull(profile.name, profile.host, (profile as? SshProfile)?.username, profile.group)
            .any { it.contains(needle, ignoreCase = true) }
    }
    val ordered = when (sort) {
        ProfileSort.MANUAL -> matching
        ProfileSort.ALPHABETICAL -> matching.sortedBy { it.name.lowercase() }
        ProfileSort.RECENT -> {
            val ranks = recentProfiles.withIndex().associate { it.value to it.index }
            matching.sortedBy { ranks[it.listKey] ?: Int.MAX_VALUE }
        }
    }
    return ordered.groupBy { it.group }
}

/** Swap adjacent visible rows within a group. Hidden rows retain their slots. */
fun SshData.swapProfiles(key: String, neighbor: String): SshData {
    val rows = manualProfiles().toMutableList()
    val a = rows.indexOfFirst { it.listKey == key }
    val b = rows.indexOfFirst { it.listKey == neighbor }
    if (a < 0 || b < 0 || rows[a].group != rows[b].group) return this
    val first = rows[a]
    rows[a] = rows[b]
    rows[b] = first
    return copy(profileOrder = rows.map { it.listKey }, profiles = rows.filterIsInstance<SshProfile>(),
        consoles = rows.filterIsInstance<ConsoleProfile>())
}

fun SshData.profileUsed(key: String): SshData {
    if ((profiles + consoles).none { it.listKey == key }) return this
    return copy(recentProfiles = listOf(key) + (recentProfiles - key))
}
