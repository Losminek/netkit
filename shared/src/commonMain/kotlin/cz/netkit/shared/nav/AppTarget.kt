package cz.netkit.shared.nav

/*
 * Navigation targets that may arrive from outside the app (zadání 36 §2.1): launcher shortcuts,
 * pinned shortcuts, the Quick Settings tile, the WoL widget and the SSH session notification (zadání 42). MainActivity is exported, so any
 * app can send these intents; the parser therefore accepts only a fixed whitelist and a bounded
 * local record ID. A target never carries a hostname, MAC, command or password, and opening a
 * target never starts an action by itself (the user still confirms SSH or taps "Wake").
 */

/** Intent action for every external navigation request. */
const val APP_TARGET_ACTION = "cz.netkit.app.action.OPEN"

/** The single string extra with the encoded target, e.g. `spectrum` or `ssh_profile/<id>`. */
const val APP_TARGET_EXTRA = "cz.netkit.app.extra.TARGET"

/** Longest accepted local record ID (UUIDs have 36 characters). */
const val APP_TARGET_ID_MAX = 64

/** Longest accepted encoded target; anything longer is ignored without parsing. */
const val APP_TARGET_MAX = 96

/** Tools of the LAN "Nástroje" segment that a target may open. Names match `LanTool` lowercased. */
enum class AppLanTool(val key: String) { PING("ping"), TRACE("trace"), PORTS("ports"), DNS("dns"), MDNS("mdns"), SUBNET("subnet") }

sealed interface AppTarget {
    /** Přehled (Signal tab). */
    data object Signal : AppTarget
    data object Spectrum : AppTarget
    /**
     * Přehled, segment Rychlost (zadání 55 S4, Speed widget). Only opens the segment: a test starts only with the
     * one-time token of the app's own non-exported launch activity (`SpeedWidgetLaunchActivity`), never from this target.
     */
    data object Speed : AppTarget
    /** SSH tab (session notification, zadání 42); opens the tab only, never a session or profile. */
    data object Ssh : AppTarget
    data class LanTools(val tool: AppLanTool) : AppTarget
    /** Opens the SSH tab with the connect confirmation of this profile; never connects by itself. */
    data class SshProfile(val id: String) : AppTarget
    /**
     * Opens the WoL tab with this device highlighted; never sends a packet by itself. [key] is the opaque
     * `wolDeviceKey` (16 hex digits), not the device ID: an imported ID may look like a hostname or IPv4
     * address, and a key also stops matching when another device later reuses the ID.
     */
    data class WolDevice(val key: String) : AppTarget
}

/** ID of an existing local record: ASCII letters, digits, `-`, `_` and `.`, at most [APP_TARGET_ID_MAX]. */
fun isValidAppTargetId(id: String): Boolean =
    id.length in 1..APP_TARGET_ID_MAX && id != "." && id != ".." &&
        id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' }

/** Opaque WoL device key: exactly 16 lowercase hex digits (see `cz.netkit.shared.wol.wolDeviceKey`). */
fun isWolDeviceKey(value: String): Boolean = value.length == 16 && value.all { it in '0'..'9' || it in 'a'..'f' }

/** Strict parser; null for anything outside the whitelist (the caller then shows the default tab). */
fun parseAppTarget(raw: String?): AppTarget? {
    if (raw == null || raw.isEmpty() || raw.length > APP_TARGET_MAX) return null
    when (raw) {
        "signal" -> return AppTarget.Signal
        "spectrum" -> return AppTarget.Spectrum
        "speed" -> return AppTarget.Speed
        "ssh" -> return AppTarget.Ssh
    }
    val slash = raw.indexOf('/')
    if (slash <= 0 || raw.indexOf('/', slash + 1) >= 0) return null
    val kind = raw.substring(0, slash)
    val value = raw.substring(slash + 1)
    return when (kind) {
        "lan_tools" -> AppLanTool.entries.firstOrNull { it.key == value }?.let(AppTarget::LanTools)
        "ssh_profile" -> value.takeIf(::isValidAppTargetId)?.let(AppTarget::SshProfile)
        "wol_device" -> value.takeIf(::isWolDeviceKey)?.let(AppTarget::WolDevice)
        else -> null
    }
}

/** Inverse of [parseAppTarget]; requires a valid ID (callers check [isValidAppTargetId] first). */
fun AppTarget.encode(): String = when (this) {
    AppTarget.Signal -> "signal"
    AppTarget.Spectrum -> "spectrum"
    AppTarget.Speed -> "speed"
    AppTarget.Ssh -> "ssh"
    is AppTarget.LanTools -> "lan_tools/${tool.key}"
    is AppTarget.SshProfile -> { require(isValidAppTargetId(id)); "ssh_profile/$id" }
    is AppTarget.WolDevice -> { require(isWolDeviceKey(key)); "wol_device/$key" }
}

/**
 * Keeps a record target only when the record still exists; static targets always pass.
 * `null` record lists mean "could not be read" and drop the record target too.
 */
fun resolveAppTarget(target: AppTarget?, sshProfileIds: Collection<String>?, wolDeviceKeys: Collection<String>?): AppTarget? =
    when (target) {
        is AppTarget.SshProfile -> target.takeIf { sshProfileIds?.contains(it.id) == true }
        is AppTarget.WolDevice -> target.takeIf { wolDeviceKeys?.contains(it.key) == true }
        else -> target
    }

/** Shortcut ID of a pinned record shortcut; equal to the encoded target, so it is unique per record. */
fun AppTarget.shortcutId(): String = encode()

/** A pinned shortcut as the launcher reports it. */
data class PinnedShortcut(val id: String, val enabled: Boolean, val label: String)

/** What to change on pinned record shortcuts so they match the stored records. */
data class PinnedShortcutPlan(val disable: List<String>, val enable: List<String>, val relabel: Map<String, String>) {
    val isEmpty: Boolean get() = disable.isEmpty() && enable.isEmpty() && relabel.isEmpty()
}

/** Record kinds that can have pinned shortcuts; [target] is null for a value outside the whitelist. */
enum class AppRecordKind(internal val prefix: String) {
    /** Record value = SSH profile ID (app-generated UUID, also for imported profiles). */
    SSH_PROFILE("ssh_profile/"),
    /** Record value = opaque `wolDeviceKey`, never the device ID. */
    WOL_DEVICE("wol_device/");
    fun target(value: String): AppTarget? = parseAppTarget(prefix + value)
}

/**
 * Syncs pinned shortcuts of one record kind with a successfully read record list: a deleted (or, for
 * WoL, replaced) record disables its shortcut (with a message, the app cannot remove it from the home
 * screen), the same record restored enables it again and a renamed one gets the new label.
 * Shortcuts of other kinds, static shortcuts and values outside the whitelist are left alone.
 * [records] maps record value (see [AppRecordKind]) to its current label.
 */
fun planPinnedShortcutSync(kind: AppRecordKind, pinned: List<PinnedShortcut>, records: Map<String, String>): PinnedShortcutPlan {
    val wanted = records.entries.mapNotNull { (value, label) -> kind.target(value)?.let { it.shortcutId() to label } }.toMap()
    val own = pinned.filter { it.id.startsWith(kind.prefix) && parseAppTarget(it.id) != null }
    return PinnedShortcutPlan(
        disable = own.filter { it.enabled && it.id !in wanted }.map { it.id },
        enable = own.filter { !it.enabled && it.id in wanted }.map { it.id },
        relabel = own.mapNotNull { shortcut -> wanted[shortcut.id]?.takeIf { it != shortcut.label }?.let { shortcut.id to it } }.toMap(),
    )
}

/** The only extras a NetKit shortcut, tile or widget intent may carry. */
fun appTargetExtras(target: AppTarget): Map<String, String> = mapOf(APP_TARGET_EXTRA to target.encode())
