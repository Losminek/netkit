package cz.netkit.shared.wol

/*
 * "WoL – více zařízení" widget (zadání 55 S4). Every slot (2–4 devices) is one [WolWidgetState] with the same
 * rules as the single-device widget: reservation, revision, binding key and the whole send sequence
 * ([runWolWidgetWake]) run per slot, so a tap on slot 1 never touches the reservation of slot 2. The drawn "Wake"
 * button of a slot carries widget ID, slot, device key and revision in its data URI.
 */

const val WOL_MULTI_MIN = 2
const val WOL_MULTI_MAX = 4

/**
 * Slots after the user picked [devices] (in their order, at most [WOL_MULTI_MAX]); each slot gets a new revision.
 * [previous] must be the stored records of **all** slots, including cleared ones beyond the old count (they keep
 * their revision, see [nextWolMultiRecords]): otherwise 3→2→3 devices would restart slot 3 at revision 1 and a
 * button drawn before would match again (revize S4).
 */
fun configuredWolMultiState(devices: List<WolDevice>, previous: List<WolWidgetState> = emptyList()): List<WolWidgetState> =
    devices.take(WOL_MULTI_MAX).mapIndexed { slot, device -> configuredWolWidgetState(device, previous.getOrNull(slot) ?: WolWidgetState()) }

/**
 * Records of all [WOL_MULTI_MAX] slots after writing [live] over [stored] (old count [oldCount]): live slots as
 * given, slots that fell out of the count cleared but with revision + 1 (a stale drawing never matches again),
 * the rest unchanged (they still hold the last revision of an earlier configuration).
 */
fun nextWolMultiRecords(stored: List<WolWidgetState>, oldCount: Int, live: List<WolWidgetState>): List<WolWidgetState> =
    List(WOL_MULTI_MAX) { slot ->
        val before = stored.getOrNull(slot) ?: WolWidgetState()
        when {
            slot < live.size -> live[slot]
            slot < oldCount -> WolWidgetState(revision = before.revision + 1)
            else -> before
        }
    }

/** Order of picked device IDs in the configuration: a tap toggles [id]; at most [WOL_MULTI_MAX] stay picked. */
fun toggleWolMultiPick(picked: List<String>, id: String): List<String> = when {
    id in picked -> picked - id
    picked.size >= WOL_MULTI_MAX -> picked
    else -> picked + id
}

/** The configuration may be saved with [WOL_MULTI_MIN]..[WOL_MULTI_MAX] devices. */
fun canSaveWolMulti(picked: List<String>): Boolean = picked.size in WOL_MULTI_MIN..WOL_MULTI_MAX

const val WOL_MULTI_WAKE_SCHEME = "netkit-wol-multi"

/** Data URI of one slot's drawn "Wake" button (one PendingIntent per widget, slot, key and revision). */
fun wolMultiWakeData(appWidgetId: Int, slot: Int, tap: WolWidgetTap): String {
    require(slot in 0 until WOL_MULTI_MAX)
    val single = wolWidgetWakeData(appWidgetId, tap) // validates ID, key and revision
    return single.replaceFirst("$WOL_WIDGET_WAKE_SCHEME://wake/$appWidgetId/", "$WOL_MULTI_WAKE_SCHEME://wake/$appWidgetId/$slot/")
}

private val multiWakeData = Regex("^$WOL_MULTI_WAKE_SCHEME://wake/([0-9]{1,10})/([0-3])/([0-9a-f]{16})/([0-9]{1,19})$")

/** Strict inverse of [wolMultiWakeData]: (appWidgetId, slot, tap); null for anything else. */
fun parseWolMultiWakeData(data: String?): Triple<Int, Int, WolWidgetTap>? {
    val match = multiWakeData.matchEntire(data ?: return null) ?: return null
    val (id, slot, key, revision) = match.destructured
    return Triple(id.toIntOrNull() ?: return null, slot.toInt(), WolWidgetTap(key, revision.toLongOrNull() ?: return null))
}

/** Every slot synced with a successfully read device list ([syncWolWidgetState] per slot). */
fun syncWolMultiState(slots: List<WolWidgetState>, devices: List<WolDevice>): List<WolWidgetState> =
    slots.map { syncWolWidgetState(it, devices) }

/** The widget needs a new configuration: never configured, or a slot's device was deleted or replaced. */
fun wolMultiNeedsReconfiguration(slots: List<WolWidgetState>, nowMillis: Long): Boolean =
    slots.isEmpty() || slots.any { wolWidgetView(it, nowMillis).status.let { s -> s == WolWidgetStatus.UNCONFIGURED || s == WolWidgetStatus.DELETED } }
