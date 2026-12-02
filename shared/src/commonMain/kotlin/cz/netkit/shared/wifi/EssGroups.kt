package cz.netkit.shared.wifi

/*
 * Zadání 38 §2.2: AP list grouped by SSID (ESS). One group = one exact SSID (case-sensitive,
 * as broadcast); hidden SSIDs are never grouped, each stays a single row — two hidden networks
 * are not evidence of one ESS.
 */

sealed interface EssListEntry {
    /** Stable lazy-list key. */
    val key: String

    /**
     * APs broadcasting [ssid]. [accessPoints] keep the input order (the caller's sort);
     * [bands] ascending by band; [channelsByBand] the primary channels of each band, ascending
     * (a channel number alone is ambiguous across bands: 2.4 GHz 5 ≠ 6 GHz 5; unknown left out);
     * [strongestRssiDbm] the best RSSI of the group.
     */
    data class Group(
        val ssid: String,
        val accessPoints: List<AccessPoint>,
        val bands: List<WifiBand>,
        val channelsByBand: Map<WifiBand, List<Int>>,
        val strongestRssiDbm: Int,
    ) : EssListEntry {
        override val key: String get() = "ess:${ssid.length}:$ssid"
        /** Number of radios (BSSIDs); anonymous observations without a BSSID count once each. */
        val apCount: Int get() = accessPoints.size
        val hasCurrent: Boolean get() = accessPoints.any { it.isCurrent }
    }

    /** A hidden-SSID AP, shown alone. */
    data class Single(val accessPoint: AccessPoint) : EssListEntry {
        override val key: String get() = "single:" + accessPointKey(accessPoint)
    }
}

/**
 * Groups [points] (already filtered and sorted, e.g. [sortedAccessPoints]) by SSID. Entries are
 * ordered by [sort]: SIGNAL strongest group first, NAME by SSID (hidden last), CHANNEL by the
 * lowest band and channel. Ties fall back to the position of the first AP in [points].
 */
fun essListEntries(points: List<AccessPoint>, sort: WifiSort = WifiSort.SIGNAL): List<EssListEntry> {
    val firstIndex = HashMap<String, Int>()
    val entries = mutableListOf<EssListEntry>()
    val grouped = LinkedHashMap<String, MutableList<AccessPoint>>()
    points.forEachIndexed { index, point ->
        val ssid = point.ssid?.takeIf { it.isNotEmpty() }
        if (ssid == null) entries += EssListEntry.Single(point).also { firstIndex[it.key] = index }
        else grouped.getOrPut(ssid) { firstIndex["ess:${ssid.length}:$ssid"] = index; mutableListOf() } += point
    }
    grouped.forEach { (ssid, aps) ->
        entries += EssListEntry.Group(
            ssid = ssid,
            accessPoints = aps,
            bands = aps.map { it.band }.distinct().sortedBy { it.ordinal },
            channelsByBand = aps.map { it.band }.distinct().sortedBy { it.ordinal }.associateWith { band ->
                aps.filter { it.band == band }.mapNotNull { it.channel }.distinct().sorted()
            },
            strongestRssiDbm = aps.maxOf { it.rssiDbm },
        )
    }
    val order = compareBy<EssListEntry> { firstIndex[it.key] ?: Int.MAX_VALUE }
    return entries.sortedWith(when (sort) {
        WifiSort.SIGNAL -> compareByDescending<EssListEntry> { it.strongestRssi() }.then(order)
        WifiSort.NAME -> compareBy<EssListEntry> { it.ssidOrNull() == null }
            .thenBy { it.ssidOrNull().orEmpty().lowercase() }.then(order)
        WifiSort.CHANNEL -> compareBy<EssListEntry> { it.lowestBand() }.thenBy { it.lowestChannel() }.then(order)
    })
}

private fun EssListEntry.strongestRssi(): Int = when (this) {
    is EssListEntry.Group -> strongestRssiDbm
    is EssListEntry.Single -> accessPoint.rssiDbm
}

private fun EssListEntry.ssidOrNull(): String? = (this as? EssListEntry.Group)?.ssid

private fun EssListEntry.lowestBand(): Int = when (this) {
    is EssListEntry.Group -> bands.minOf { it.ordinal }
    is EssListEntry.Single -> accessPoint.band.ordinal
}

private fun EssListEntry.lowestChannel(): Int = when (this) {
    is EssListEntry.Group -> channelsByBand.entries.minByOrNull { it.key.ordinal }?.value?.firstOrNull()
    is EssListEntry.Single -> accessPoint.channel
} ?: Int.MAX_VALUE
