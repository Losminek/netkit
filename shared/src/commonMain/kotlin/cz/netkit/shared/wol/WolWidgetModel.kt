package cz.netkit.shared.wol

/*
 * State and content of the WoL home-screen widget (zadání 36 §2.6). Pure model: Android stores it in
 * the widget's Glance preferences and renders [WolWidgetView]. The widget never holds the MAC; it keeps
 * the device ID, the opaque device key ([wolDeviceKey]) and the name shown on the home screen.
 *
 * Concurrency (revize kolo 1 a 2): every state change runs as a transaction over the current
 * preferences (DataStore `updateData`). The drawn "Wake" action carries the device key and the
 * [WolWidgetState.revision] it was drawn with; a tap is accepted only while both still match and it
 * then bumps the revision, so a second callback of the same drawing, a delayed callback of an older
 * drawing or a callback drawn for device A after the user chose B is refused. The accepted tap holds
 * a unique reservation token; the send stops as soon as the token is gone and only the holder writes
 * the result, merged into the current state.
 */

/** [SECURE_ON_UNAVAILABLE]: the device has a SecureOn password that cannot be used; nothing was sent (zadání 39). */
enum class WolWidgetStatus { UNCONFIGURED, READY, SENDING, SENT, NO_WIFI, NO_BROADCAST, FAILED, DELETED, SECURE_ON_UNAVAILABLE, SENT_VPN, NO_VPN, NO_VPN_ROUTE, NETWORK_LOST }

data class WolWidgetState(
    val deviceId: String? = null,
    /** [wolDeviceKey] of the chosen device; a different device that reuses the ID does not match. */
    val deviceKey: String? = null,
    val name: String? = null,
    val status: WolWidgetStatus = WolWidgetStatus.UNCONFIGURED,
    /** Wall-clock time of [status] (send start or result), for "Odesláno HH:MM". */
    val atMillis: Long? = null,
    /** Reservation of the running send; null when no send holds the widget. */
    val sendToken: String? = null,
    /** Bumped by every new choice and every accepted tap; the drawn action carries it. */
    val revision: Long = 0,
    /**
     * [wolDeviceBindingKey] of the device configuration a running send uses (revize 39/4): a change of
     * MAC, target mode, custom target or port while the device key stays the same cancels the reservation.
     */
    val bindingKey: String? = null,
)

/** What the drawn "Wake" action carries (Glance action parameters). */
data class WolWidgetTap(val deviceKey: String, val revision: Long)

/** A SENDING state older than this is a send interrupted by process death; the widget accepts taps again. */
const val WOL_WIDGET_STALE_SENDING_MS = 15_000L

/** Name length kept for the home screen; the card in the app shows the full name. */
const val WOL_WIDGET_NAME_MAX = 40

/**
 * Opaque identity of one saved device: 64-bit FNV-1a over ID, normalized MAC and creation time,
 * as 16 hex digits. External navigation, pinned shortcuts and widgets carry it instead of the ID
 * (an imported ID may look like a hostname or an IPv4 address). A device recreated with the same ID but
 * another MAC or creation time (e.g. CSV re-import `webb-<n>`) gets another key. Identity only, not a secret.
 */
fun wolDeviceKey(device: WolDevice): String {
    val mac = parseMac(device.mac)?.toString() ?: device.mac.uppercase()
    var hash = 0xcbf29ce484222325uL
    for (byte in "${device.id}\n$mac\n${device.createdAt}".encodeToByteArray()) {
        hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    }
    return hash.toString(16).padStart(16, '0')
}

/**
 * Opaque fingerprint of a device's wake configuration: 64-bit FNV-1a over [secureOnBinding] (MAC, target
 * mode, custom target, port), with an extra suffix only for VPN opt-in to preserve existing widget bindings.
 */
fun wolDeviceBindingKey(device: WolDevice): String {
    var hash = 0xcbf29ce484222325uL
    val binding = secureOnBinding(device) + if (device.allowVpn) "|vpn" else ""
    for (byte in binding.encodeToByteArray()) hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    return hash.toString(16).padStart(16, '0')
}

/**
 * Devices by key, without ambiguous keys: a (practically impossible) 64-bit collision must not open,
 * pin or enable a shortcut for an arbitrary one of the colliding devices.
 */
fun uniqueWolDevicesByKey(devices: List<WolDevice>, keyOf: (WolDevice) -> String = ::wolDeviceKey): Map<String, WolDevice> =
    devices.groupBy(keyOf).filterValues { it.size == 1 }.mapValues { it.value.single() }

/** The saved device with [key]; null if none or if the key is ambiguous. */
fun wolDeviceByKey(devices: List<WolDevice>, key: String): WolDevice? = uniqueWolDevicesByKey(devices)[key]

/** State right after the user picked [device] in the configuration activity (drops any running reservation). */
fun configuredWolWidgetState(device: WolDevice, previous: WolWidgetState = WolWidgetState()) =
    WolWidgetState(device.id, wolDeviceKey(device), device.name.take(WOL_WIDGET_NAME_MAX), WolWidgetStatus.READY,
        revision = previous.revision + 1, bindingKey = wolDeviceBindingKey(device))

/** Status shown after a send; a caller timeout (null result) is a failure. */
fun wolWidgetStatus(result: WolWakeResult?): WolWidgetStatus = when (result) {
    is WolWakeResult.Sent -> if (result.network.handle is WolVpnHandle) WolWidgetStatus.SENT_VPN else WolWidgetStatus.SENT
    is WolWakeResult.Failed -> when (result.reason) {
        SendFailure.NO_VPN -> WolWidgetStatus.NO_VPN
        SendFailure.NO_VPN_ROUTE -> WolWidgetStatus.NO_VPN_ROUTE
        SendFailure.NETWORK_LOST -> WolWidgetStatus.NETWORK_LOST
        SendFailure.NO_WIFI -> WolWidgetStatus.NO_WIFI
        SendFailure.NO_BROADCAST -> WolWidgetStatus.NO_BROADCAST
        SendFailure.SECURE_ON_UNAVAILABLE -> WolWidgetStatus.SECURE_ON_UNAVAILABLE
        else -> WolWidgetStatus.FAILED
    }
    null -> WolWidgetStatus.FAILED
}

/** The saved device this widget is bound to, matched by ID **and** key; null if gone or replaced. */
fun boundWolDevice(state: WolWidgetState, devices: List<WolDevice>): WolDevice? {
    val id = state.deviceId ?: return null
    val key = state.deviceKey ?: return null
    return devices.firstOrNull { it.id == id && wolDeviceKey(it) == key }
}

/**
 * After the device list changed: a rename follows the device; a deleted or replaced device (same ID,
 * other key) turns the widget into "deleted, choose again" and drops a running reservation, so that send
 * stops and cannot write its result. It never switches to another device by itself. [devices] must be a
 * successfully read list.
 */
fun syncWolWidgetState(state: WolWidgetState, devices: List<WolDevice>): WolWidgetState {
    if (state.deviceId == null) return state
    val device = boundWolDevice(state, devices)
        ?: return if (state.status == WolWidgetStatus.DELETED && state.sendToken == null) state
            else state.copy(status = WolWidgetStatus.DELETED, atMillis = null, sendToken = null)
    val name = device.name.take(WOL_WIDGET_NAME_MAX)
    val binding = wolDeviceBindingKey(device)
    // Same device, new MAC/target/port (revize 39/4): a running series must not send another packet to
    // the old target; drop the reservation and bump the revision so older drawings are refused too.
    if (state.bindingKey != null && state.bindingKey != binding) {
        val aborted = state.sendToken != null
        return state.copy(name = name, bindingKey = binding, sendToken = null, revision = state.revision + 1,
            status = if (aborted || state.status == WolWidgetStatus.DELETED) WolWidgetStatus.READY else state.status,
            atMillis = if (aborted) null else state.atMillis)
    }
    // A widget configured before binding keys existed adopts the current one (no reservation to cancel then).
    val known = if (state.bindingKey == null) state.copy(bindingKey = binding) else state
    return when {
        // The very same device came back (same ID, MAC and creation time, e.g. an undo by JSON import).
        state.status == WolWidgetStatus.DELETED -> known.copy(name = name, status = WolWidgetStatus.READY, atMillis = null)
        state.name != name -> known.copy(name = name)
        else -> known
    }
}

private fun bound(state: WolWidgetState) = state.deviceId != null && state.deviceKey != null

private fun runningSend(state: WolWidgetState, nowMillis: Long): Boolean =
    state.status == WolWidgetStatus.SENDING && state.sendToken != null &&
        state.atMillis != null && nowMillis - state.atMillis in 0 until WOL_WIDGET_STALE_SENDING_MS

/** The widget is bound to a device and no (non-stale) send holds it. Expiry uses wall-clock time. */
fun canStartWolWidgetWake(state: WolWidgetState, nowMillis: Long): Boolean =
    bound(state) && state.status != WolWidgetStatus.UNCONFIGURED && state.status != WolWidgetStatus.DELETED &&
        !runningSend(state, nowMillis)

/**
 * Transaction step of a tap: reserves the widget for [token] (status SENDING, revision + 1) only when the
 * tap was drawn for the current device and revision and the widget may start; otherwise returns the
 * state unchanged. The caller owns the send only if the stored token equals [token].
 */
fun reserveWolWidgetWake(state: WolWidgetState, tap: WolWidgetTap, nowMillis: Long, token: String): WolWidgetState =
    if (tap.deviceKey == state.deviceKey && tap.revision == state.revision && canStartWolWidgetWake(state, nowMillis))
        state.copy(status = WolWidgetStatus.SENDING, atMillis = nowMillis, sendToken = token, revision = state.revision + 1)
    else state

/**
 * Transaction step after the send: writes [status] into the **current** state only while it still holds
 * [token] for the same device; a newer choice, a deletion or a newer reservation keeps the current state.
 * It bumps the revision again: Glance updates the extras of the button's PendingIntent when it redraws
 * SENDING, so a second tap sent during the send carries that revision and must not start a new series
 * once this one finished (emulator finding, revize kolo 2).
 */
fun completeWolWidgetWake(state: WolWidgetState, token: String, deviceId: String, deviceKey: String,
    status: WolWidgetStatus, nowMillis: Long): WolWidgetState =
    if (state.sendToken == token && state.deviceId == deviceId && state.deviceKey == deviceKey && state.status == WolWidgetStatus.SENDING)
        state.copy(status = status, atMillis = nowMillis, sendToken = null, revision = state.revision + 1)
    else state

/** What the widget shows. [showTime] means "status + HH:MM of [WolWidgetState.atMillis]". */
data class WolWidgetView(
    val title: String?,
    val status: WolWidgetStatus,
    val showTime: Boolean,
    /** Visual only: a tap always reaches the callback, which decides atomically (stale reservations recover). */
    val wakeEnabled: Boolean,
    /** Tap on the title opens the WoL tab with this device; otherwise it opens the configuration. */
    val opensDevice: Boolean,
    val error: Boolean,
    /** Parameters of the drawn "Wake" action; null when no button is drawn. */
    val tap: WolWidgetTap?,
)

fun wolWidgetView(state: WolWidgetState, nowMillis: Long): WolWidgetView {
    val status = when {
        state.deviceId == null -> WolWidgetStatus.UNCONFIGURED
        // A state written before keys existed cannot prove its device: choose again.
        state.deviceKey == null -> WolWidgetStatus.DELETED
        state.status == WolWidgetStatus.SENDING && !runningSend(state, nowMillis) -> WolWidgetStatus.FAILED
        else -> state.status
    }
    val opensDevice = bound(state) && status != WolWidgetStatus.UNCONFIGURED && status != WolWidgetStatus.DELETED
    return WolWidgetView(
        title = state.name.takeIf { state.deviceId != null },
        status = status,
        showTime = (status == WolWidgetStatus.SENT || status == WolWidgetStatus.SENT_VPN) && state.atMillis != null,
        wakeEnabled = canStartWolWidgetWake(state, nowMillis),
        opensDevice = opensDevice,
        error = status in setOf(WolWidgetStatus.NO_VPN, WolWidgetStatus.NO_VPN_ROUTE, WolWidgetStatus.NETWORK_LOST,
            WolWidgetStatus.NO_WIFI, WolWidgetStatus.NO_BROADCAST, WolWidgetStatus.FAILED, WolWidgetStatus.DELETED,
            WolWidgetStatus.SECURE_ON_UNAVAILABLE),
        tap = if (opensDevice) WolWidgetTap(requireNotNull(state.deviceKey), state.revision) else null,
    )
}
