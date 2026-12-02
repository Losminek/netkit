package cz.netkit.shared.wifi

/** Only associated links from the current connection belong in the overview. */
data class MloConnection(val links: List<MloLinkInfo>, val apMldAddress: String?)
enum class MloBand { GHZ_2_4, GHZ_5, GHZ_6, GHZ_60 }
enum class MloState { ACTIVE, IDLE, UNASSOCIATED, UNKNOWN }

data class MloLinkInfo(val id: Int, val band: MloBand?, val channel: Int?, val rssiDbm: Int?,
    val state: MloState, val advertisedWidth: MloWidth?)
enum class MloWidth(val mhz: Int) { W20(20), W40(40), W80(80), W160(160), W80_PLUS_80(160), W320(320) }

/** Platform codes from ScanResult/MloLink. Frequency is derived from this link's band and channel. */
data class AssociatedLink(val id: Int, val band: Int, val channel: Int, val frequencyMhz: Int, val rssi: Int, val state: Int)
data class MloScanWidth(val mld: String, val id: Int, val frequencyMhz: Int, val seenMs: Long, val widthCode: Int)

fun mloConnection(links: List<AssociatedLink>, mld: String?, locationAllowed: Boolean,
    scans: List<MloScanWidth>, nowMs: Long): MloConnection? {
    val address = if (locationAllowed) usableBssid(mld) else null
    val mapped = links.filter { it.id in 0..15 }.distinctBy { it.id }.sortedBy { it.id }.map { link ->
        // Only a recent observation of this MLD, link and channel can describe its advertised width.
        val scan = if (address != null && link.frequencyMhz > 0) scans.filter {
            it.id == link.id && it.frequencyMhz == link.frequencyMhz && it.mld.equals(address, ignoreCase = true) &&
                it.seenMs > 0 && it.seenMs <= nowMs && nowMs - it.seenMs <= WIFI_DATASET_WARNING_MS
        }.maxByOrNull { it.seenMs } else null
        MloLinkInfo(link.id, when (link.band) {
            1 -> MloBand.GHZ_2_4
            2 -> MloBand.GHZ_5
            8 -> MloBand.GHZ_6
            16 -> MloBand.GHZ_60
            else -> null
        }, link.channel.takeIf { it > 0 }, validRssiDbm(link.rssi), when (link.state) {
            3 -> MloState.ACTIVE
            2 -> MloState.IDLE
            1 -> MloState.UNASSOCIATED
            else -> MloState.UNKNOWN
        }, when (scan?.widthCode) {
            0 -> MloWidth.W20
            1 -> MloWidth.W40
            2 -> MloWidth.W80
            3 -> MloWidth.W160
            4 -> MloWidth.W80_PLUS_80
            5 -> MloWidth.W320
            else -> null
        })
    }
    return if (mapped.isEmpty()) null else MloConnection(mapped, address)
}
