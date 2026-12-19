package cz.netkit.shared.backup

import cz.netkit.shared.lan.LanInventory
import cz.netkit.shared.lan.mergeInventory
import cz.netkit.shared.lan.FavoriteTarget
import cz.netkit.shared.ssh.*
import cz.netkit.shared.wol.*

data class ConfigurationState(val ssh: SshData, val devices: List<WolDevice>, val tools: BackupTools,
    val favorites: List<FavoriteTarget>, val servers: BackupServers, val settings: BackupSettings,
    val inventory: LanInventory = LanInventory.empty)

data class SectionChanges(val added: Int = 0, val changed: Int = 0, val skipped: Int = 0)
/** [keyless]: aliases of restored key-authenticated profiles that end up without a local key (revize 51, kolo 2). */
data class RestorePlan(val state: ConfigurationState, val changes: Map<BackupSection, SectionChanges>, val forgetSecureOn: Set<String>,
    val keyless: Set<String> = emptySet())

/** Use the same validated import plans as the standalone SSH v2 and WoL controllers. */
fun planRestore(current: ConfigurationState, backup: ValidatedBackup, selected: Set<BackupSection>, newId: () -> String): RestorePlan {
    val file = backup.file
    val changes = mutableMapOf<BackupSection, SectionChanges>()
    var ssh = current.ssh
    var keyless = emptySet<String>()
    if (BackupSection.SSH in selected || BackupSection.SNIPPETS in selected) {
        val restoreProfiles = BackupSection.SSH in selected
        // When only snippets were selected, bind aliases to existing local profiles without editing them.
        val existing = ssh.profiles.groupBy { it.name }
        val rows = if (restoreProfiles) backup.profiles.profiles else backup.profiles.profiles.mapNotNull { row ->
            existing[row.alias]?.singleOrNull()?.takeIf {
                it.host == row.host && it.port == row.port && it.username == row.username
            }?.let { SshImportProfile(it.name, it.host, it.port, it.username) }
        }
        val aliases = rows.map { it.alias }.toSet()
        val snippets = if (BackupSection.SNIPPETS in selected) backup.profiles.snippets.filter {
            it.profile == null || it.profile in aliases
        } else emptyList()
        // A full backup describes direct connections too: drop a local jump link before validating chains (revize 51, kolo 1).
        val transaction = PendingSshProfileImport.prepare(ssh, backup.profiles.copy(profiles = rows, snippets = snippets), newId,
            replaceJumps = restoreProfiles)
        val plan = transaction.plan
        val applied = transaction.apply(ssh)
        if (restoreProfiles) {
            val accepted = (plan.newProfiles + plan.updatedProfiles + plan.unchangedProfiles).associateBy { it.after.id }
            val profiles = applied.profiles.map { profile ->
                val row = accepted[profile.id] ?: return@map profile
                val old = row.before
                val moved = old != null && (old.host != profile.host || old.port != profile.port || old.username != profile.username)
                // A full backup also describes an ungrouped profile (direct connections are planned above).
                profile.copy(group = row.incoming.group, keyRef = profile.keyRef.takeUnless { moved })
            }
            ssh = applied.copy(profiles = profiles)
            // Keys never leave the device: a new or moved key profile needs its key assigned again.
            keyless = profiles.filter { it.id in accepted && it.authentication == SshAuthentication.KEY && it.keyRef == null }
                .map { it.name }.toSet()
            val changed = profiles.count { profile -> accepted[profile.id]?.before?.let { it != profile } == true }
            changes[BackupSection.SSH] = SectionChanges(plan.newProfiles.size, changed, plan.skipped.size)
        } else ssh = ssh.copy(snippets = applied.snippets)
        if (BackupSection.SNIPPETS in selected) {
            val accepted = (plan.newProfiles + plan.updatedProfiles + plan.unchangedProfiles).map { it.after.name }.toSet()
            changes[BackupSection.SNIPPETS] = SectionChanges(plan.newSnippets, plan.updatedSnippets,
                backup.profiles.snippets.count { it.profile != null && it.profile !in accepted })
        }
    }
    for ((section, kind) in listOf(BackupSection.SERIAL to ConsoleKind.SERIAL, BackupSection.TELNET to ConsoleKind.TELNET)) {
        if (section !in selected) continue
        val before = ssh.consoles.associateBy { it.id }
        val incoming = file.consoles.filter { it.kind == kind }
        val accepted = incoming.filter { before[it.id]?.kind in listOf(null, kind) }.associateBy { it.id }
        ssh = ssh.copy(consoles = ssh.consoles.map { accepted[it.id] ?: it } + accepted.values.filter { it.id !in before })
        changes[section] = SectionChanges(accepted.keys.count { it !in before }, accepted.values.count { it.id in before && before[it.id] != it },
            incoming.size - accepted.size)
    }
    if (BackupSection.FORWARDS in selected) {
        val aliases = ssh.profiles.groupBy { it.name }
        val destinations = backup.profiles.profiles.associateBy { it.alias }
        val accepted = file.forwards.mapNotNull { forward ->
            val local = aliases[forward.profile]?.singleOrNull() ?: return@mapNotNull null
            val endpoint = destinations.getValue(forward.profile)
            if (local.host != endpoint.host || local.port != endpoint.port || local.username != endpoint.username) return@mapNotNull null
            local.id to local.copy(localForwards = forward.local, dynamicForwardPort = forward.dynamicPort, dynamicForwardNoAuth = false, tunnelOnly = forward.tunnelOnly)
        }.toMap()
        changes[BackupSection.FORWARDS] = SectionChanges(changed = ssh.profiles.count { it.id in accepted && accepted[it.id] != it },
            skipped = file.forwards.size - accepted.size)
        ssh = ssh.copy(profiles = ssh.profiles.map { accepted[it.id] ?: it })
    }
    if (BackupSection.KNOWN_HOSTS in selected) {
        val pinned = ssh.hostKeys.associateBy { it.endpoint }
        val rejected = ssh.rejectedHostKeys.map { it.endpoint }.toSet()
        val additions = file.knownHosts.filter { it.endpoint !in pinned && it.endpoint !in rejected }
        val conflicts = file.knownHosts.count { it.endpoint in rejected || it.endpoint in pinned && pinned[it.endpoint] != it }
        changes[BackupSection.KNOWN_HOSTS] = SectionChanges(added = additions.size, skipped = conflicts)
        ssh = ssh.copy(hostKeys = ssh.hostKeys + additions)
    }
    require(ssh.valid())
    var devices = current.devices
    var forgetSecureOn = emptySet<String>()
    if (BackupSection.WOL in selected) {
        val before = devices.associateBy { it.id }
        val incoming = backup.devices.map { it.copy(secureOnRequired = it.secureOnRequired || before[it.id]?.secureOnRequired == true) }
        val plan = WolController.prepareImport(devices, incoming)
        devices = plan.devices
        forgetSecureOn = plan.forgetSecureOn
        changes[BackupSection.WOL] = SectionChanges(incoming.count { it.id !in before }, incoming.count { it.id in before && before[it.id] != it })
    }
    fun <T> replace(section: BackupSection, before: T, after: T): T {
        if (section !in selected) return before
        changes[section] = SectionChanges(changed = if (before == after) 0 else 1)
        return after
    }
    val inventory = if (BackupSection.INVENTORY in selected && file.inventory != null) {
        val merged = mergeInventory(current.inventory, file.inventory)
        val before = current.inventory.networks.associateBy { it.id }
        changes[BackupSection.INVENTORY] = SectionChanges(added = merged.networks.count { it.id !in before },
            changed = merged.networks.count { it.id in before && it != before[it.id] })
        merged
    } else current.inventory
    return RestorePlan(ConfigurationState(ssh, devices, replace(BackupSection.TOOLS, current.tools, file.tools),
        replace(BackupSection.FAVORITES, current.favorites, file.favorites),
        replace(BackupSection.SERVERS, current.servers, file.servers),
        replace(BackupSection.SETTINGS, current.settings, file.settings), inventory), changes, forgetSecureOn, keyless)
}
