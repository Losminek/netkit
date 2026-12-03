package cz.netkit.shared.widget

import cz.netkit.shared.nav.isValidAppTargetId
import cz.netkit.shared.ssh.ConsoleKind
import cz.netkit.shared.ssh.ConsoleProfile
import cz.netkit.shared.ssh.SshData
import cz.netkit.shared.ssh.SshProfile

/*
 * SSH widget (zadání 55 S4): quick connect to 1–4 chosen terminal profiles (SSH, Telnet, USB console). The widget
 * keeps only the profile ID, its kind and a label per slot ([SshWidgetSlot]) — never the host, user name, port or
 * any secret. A tap opens the SSH tab with the connect confirmation of that profile through the existing whitelisted
 * target (`ssh_profile/<id>`), behind the biometric lock (D20). It never connects by itself.
 */

const val SSH_WIDGET_MAX = 4
/** Label length kept for the home screen (launchers ellipsize anyway). */
const val SSH_WIDGET_LABEL_MAX = 32

enum class SshWidgetKind(val id: String) { SSH("ssh"), TELNET("telnet"), USB("usb") }

data class SshWidgetSlot(val id: String, val kind: SshWidgetKind, val label: String)

/** Slot for a profile of the SSH store (label = profile name, shortened; no host). */
fun sshWidgetSlot(profile: SshProfile) = SshWidgetSlot(profile.id, SshWidgetKind.SSH, cleanSshWidgetLabel(profile.name))
fun sshWidgetSlot(profile: ConsoleProfile) = SshWidgetSlot(profile.id,
    if (profile.kind == ConsoleKind.TELNET) SshWidgetKind.TELNET else SshWidgetKind.USB, cleanSshWidgetLabel(profile.name))

/** One line, no control characters, at most [SSH_WIDGET_LABEL_MAX]. */
fun cleanSshWidgetLabel(name: String): String =
    name.filterNot { it.isISOControl() || it == '\n' || it == '|' }.trim().take(SSH_WIDGET_LABEL_MAX).trim()

/** Stored form: `kind|id|label` per line. Labels never contain `|` or a line break ([cleanSshWidgetLabel]). */
fun encodeSshWidgetSlots(slots: List<SshWidgetSlot>): String =
    slots.take(SSH_WIDGET_MAX).joinToString("\n") { "${it.kind.id}|${it.id}|${cleanSshWidgetLabel(it.label)}" }

/** Strict: invalid lines are dropped, never more than [SSH_WIDGET_MAX], IDs must be local record IDs. */
fun decodeSshWidgetSlots(text: String?): List<SshWidgetSlot> {
    if (text.isNullOrEmpty() || text.length > 1024) return emptyList()
    return text.split('\n').mapNotNull { line ->
        val parts = line.split('|')
        if (parts.size != 3) return@mapNotNull null
        val kind = SshWidgetKind.entries.firstOrNull { it.id == parts[0] } ?: return@mapNotNull null
        parts[1].takeIf(::isValidAppTargetId)?.let { SshWidgetSlot(it, kind, cleanSshWidgetLabel(parts[2])) }
    }.distinctBy { it.kind to it.id }.take(SSH_WIDGET_MAX)
}

/** A slot as drawn: current label of the profile, or [deleted] (the profile is gone: ask to reconfigure). */
data class SshWidgetItem(val slot: SshWidgetSlot, val label: String, val deleted: Boolean)

/**
 * Resolves the slots against the current profiles. [data] null = the store could not be read: the stored labels are
 * shown and nothing is marked deleted (the app decides on the tap; a missing profile opens just the SSH tab).
 */
fun sshWidgetItems(slots: List<SshWidgetSlot>, data: SshData?): List<SshWidgetItem> = slots.map { slot ->
    if (data == null) return@map SshWidgetItem(slot, slot.label, deleted = false)
    val name = when (slot.kind) {
        SshWidgetKind.SSH -> data.profiles.firstOrNull { it.id == slot.id }?.name
        SshWidgetKind.TELNET -> data.consoles.firstOrNull { it.id == slot.id && it.kind == ConsoleKind.TELNET }?.name
        SshWidgetKind.USB -> data.consoles.firstOrNull { it.id == slot.id && it.kind == ConsoleKind.SERIAL }?.name
    }
    SshWidgetItem(slot, name?.let(::cleanSshWidgetLabel)?.ifEmpty { null } ?: slot.label, deleted = name == null)
}

/** Profiles the configuration offers, in the user's list order: SSH profiles and consoles with a valid ID. */
fun sshWidgetChoices(data: SshData): List<SshWidgetSlot> =
    (data.profiles.filter { isValidAppTargetId(it.id) }.map(::sshWidgetSlot) +
        data.consoles.filter { isValidAppTargetId(it.id) }.map(::sshWidgetSlot))
