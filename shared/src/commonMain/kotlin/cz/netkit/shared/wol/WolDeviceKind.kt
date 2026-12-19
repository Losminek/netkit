package cz.netkit.shared.wol

import cz.netkit.shared.widget.WidgetTone

/**
 * Device type for the WoL widget icon (zadání 55, D33 §5). The device has no type field; the widget guesses
 * it from the name the owner gave it (whole words, case and Czech diacritics ignored). Unknown = [OTHER].
 * Only the icon depends on it, never the wake itself.
 */
enum class WolDeviceKind { DESKTOP, LAPTOP, SERVER, NAS, TV, CONSOLE, OTHER }

private val KIND_WORDS: List<Pair<WolDeviceKind, Set<String>>> = listOf(
    WolDeviceKind.NAS to setOf("nas", "synology", "xpenology", "qnap", "truenas", "unraid", "diskstation", "storage", "uloziste"),
    WolDeviceKind.SERVER to setOf("server", "srv", "proxmox", "pve", "esxi", "hypervisor", "homelab", "host", "nuc"),
    WolDeviceKind.LAPTOP to setOf("notebook", "laptop", "ntb", "nb", "thinkpad", "latitude", "macbook", "elitebook", "zenbook", "ultrabook"),
    WolDeviceKind.TV to setOf("tv", "televize", "televizor", "shield", "kodi", "htpc", "projektor", "projector"),
    WolDeviceKind.CONSOLE to setOf("xbox", "playstation", "ps4", "ps5", "konzole", "console", "steamdeck"),
    WolDeviceKind.DESKTOP to setOf("pc", "desktop", "pocitac", "pcko", "workstation", "stanice", "imac", "herni", "gaming", "mac"),
)

private val FOLD = mapOf('á' to 'a', 'č' to 'c', 'ď' to 'd', 'é' to 'e', 'ě' to 'e', 'í' to 'i', 'ň' to 'n', 'ó' to 'o',
    'ř' to 'r', 'š' to 's', 'ť' to 't', 'ú' to 'u', 'ů' to 'u', 'ý' to 'y', 'ž' to 'z')

/** Kind guessed from [name]: the first group with a whole-word match (NAS before server before PC). */
fun wolDeviceKind(name: String?): WolDeviceKind {
    if (name.isNullOrBlank()) return WolDeviceKind.OTHER
    val folded = name.take(WOL_WIDGET_NAME_MAX).lowercase().map { FOLD[it] ?: it }.joinToString("")
    val words = folded.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
    // "pc-herni", "kancl-pcko": also the word stems before digits ("srv01", "nas2").
    val stems = words.map { it.trimEnd { c -> c in '0'..'9' } }.filter { it.isNotEmpty() }.toSet()
    val all = words + stems
    return KIND_WORDS.firstOrNull { (_, keys) -> keys.any { it in all } }?.first ?: WolDeviceKind.OTHER
}

/** Colour of the last attempt on the widget: sent = good, running = accent, a failure = error, else neutral. */
fun wolStatusTone(status: WolWidgetStatus): WidgetTone = when (status) {
    WolWidgetStatus.SENT, WolWidgetStatus.SENT_VPN -> WidgetTone.GOOD
    WolWidgetStatus.SENDING -> WidgetTone.ACCENT
    WolWidgetStatus.NO_VPN, WolWidgetStatus.NO_VPN_ROUTE, WolWidgetStatus.NETWORK_LOST,
    WolWidgetStatus.NO_WIFI, WolWidgetStatus.NO_BROADCAST, WolWidgetStatus.FAILED, WolWidgetStatus.SECURE_ON_UNAVAILABLE -> WidgetTone.ERROR
    WolWidgetStatus.DELETED -> WidgetTone.FAIR
    WolWidgetStatus.READY, WolWidgetStatus.UNCONFIGURED -> WidgetTone.NEUTRAL
}
