package cz.netkit.shared.lan

import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolDeviceDraft
import cz.netkit.shared.wol.parseMac
import cz.netkit.shared.wol.parseIpv4

/*
 * Wake-on-LAN from the LAN device detail (zadání 36 §2.7). A saved WoL device whose probe host is the
 * scanned address gets "Wake"; only when no saved device has exactly that address do the host's names
 * count (they come from the network and are not trusted to outrank an address). More candidates are all
 * offered, each button named after its real target, and the user picks. Otherwise "Add to WoL" opens the WoL form with
 * the address, the name and, when NetBIOS reported one, the MAC prefilled. The user confirms by saving;
 * Android 10+ apps cannot read the ARP table, so without NetBIOS the MAC is typed by hand.
 */

/** A saved WoL device the user can wake from the LAN detail; [name] is shown on its button. */
data class LanWolCandidate(val deviceId: String, val name: String)

sealed interface LanWolAction {
    /** Non-empty; one button per candidate. */
    data class Wake(val candidates: List<LanWolCandidate>) : LanWolAction
    data class Add(val draft: WolDeviceDraft) : LanWolAction
}

private fun normalizedHost(value: String) = value.trim().lowercase().removeSuffix(".").removeSuffix(".local")

/**
 * Null for the phone itself; Wake for exact-address matches (both sides parsed as IPv4, no name
 * normalization), else for hostname matches; otherwise Add. Values that look like IPv4 never take part
 * in the name fallback (e.g. a profile `192.0.2.11.local` or a host announcing the name `192.0.2.11`).
 */
fun lanWolAction(device: LanDevice, wolDevices: List<WolDevice>): LanWolAction? {
    if (device.isSelf) return null
    // Canonical dotted form (Ipv4Address has no value equality).
    val address = parseIpv4(device.address)?.toString()
    fun ipLike(value: String) = parseIpv4(value) != null || parseIpv4(normalizedHost(value)) != null
    val byAddress = wolDevices.filter { wol -> address != null && wol.probeHost?.trim()?.let(::parseIpv4)?.toString() == address }
    val names = device.names.map { it.value }.filterNot(::ipLike).map(::normalizedHost).filter { it.isNotEmpty() }.toSet()
    val byName = wolDevices.filter { wol ->
        val host = wol.probeHost?.trim()?.takeIf { it.isNotEmpty() && !ipLike(it) } ?: return@filter false
        normalizedHost(host) in names
    }
    val matches = byAddress.ifEmpty { byName }
    if (matches.isNotEmpty()) return LanWolAction.Wake(matches.map { LanWolCandidate(it.id, it.name) })
    val display = lanDeviceDisplayName(device)
    return LanWolAction.Add(WolDeviceDraft(
        name = (if (display.source != null) display.text else device.address).take(100),
        mac = device.netBiosMac?.let { parseMac(it)?.toString() }.orEmpty(),
        probeHost = device.address,
    ))
}
