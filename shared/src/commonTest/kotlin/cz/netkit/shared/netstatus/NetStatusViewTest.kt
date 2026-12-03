package cz.netkit.shared.netstatus

import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.widget.WidgetSizeClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Zadání 37 AC-003 (model part): small/medium content and the fresh, stale, no-data and SSID states. */
class NetStatusViewTest {
    private val now = 1_800_000_000_000L
    private val full = NetStatusData(
        settings = NetStatusSettings(showSsid = true, showPublicIp = true),
        radio = netStatusRadio(now - 12 * 60_000, 5180, -58, 866, 780, NetStatusRadioSource.FOREGROUND),
        width = NetStatusWidth(now - 13 * 60_000, 5180, 80),
        gateway = NetStatusGateway(now - 12 * 60_000, 2.4),
        speed = NetStatusSpeed(now - 2 * 3_600_000, 412.0, 98.0, 11.0),
        ssid = NetStatusLabel(now - 12 * 60_000, "TestNet-5G"),
        publicIp = NetStatusLabel(now - 3 * 3_600_000, "203.0.113.7"),
    )

    @Test fun mediumFreshShowsEverything() {
        val view = netStatusView(full, now, WidgetSizeClass.LARGE, lockscreen = false)
        assertEquals(NetStatusState.FRESH, view.state)
        assertEquals(-58, view.rssiDbm); assertEquals(36, view.channel); assertEquals(WifiBand.GHZ_5, view.band); assertEquals(80, view.widthMhz)
        assertEquals(cz.netkit.shared.wifi.signalQuality(-58), view.quality)
        assertEquals(SignalQuality.UNKNOWN, netStatusView(NetStatusData(radio = NetStatusRadio(now, wifi = false)), now,
            WidgetSizeClass.LARGE, false).quality)
        assertEquals(866, view.rxLinkMbps); assertEquals(780, view.txLinkMbps)
        assertEquals(NetStatusStamped(2.4, null), view.gatewayMs, "same measurement as the signal: no own time")
        assertEquals(412.0, view.speed?.downloadMbps)
        assertEquals(NetStatusStamped("TestNet-5G", null), view.ssid)
        assertEquals(NetStatusStamped("203.0.113.7", now - 3 * 3_600_000), view.publicIp, "older value shows its own time")
        assertEquals(now - 12 * 60_000, view.radioAtMs)
    }

    /** Zadání 55, H1: the 2.0 model dropped SSID and public IP for every size below 4×2 (200×110 dp). */
    @Test fun everySizeClassGetsSsidAndPublicIp() {
        for (size in WidgetSizeClass.entries) {
            val view = netStatusView(full, now, size, lockscreen = false)
            assertEquals("TestNet-5G", view.ssid?.value, "$size")
            assertEquals("203.0.113.7", view.publicIp?.value, "$size")
            assertEquals(-58, view.rssiDbm); assertEquals(36, view.channel); assertEquals(now - 12 * 60_000, view.radioAtMs)
        }
    }

    @Test fun rowsFollowPriorityAndSize() {
        assertEquals(emptyList(), netStatusRows(netStatusView(full, now, WidgetSizeClass.SMALL, false)))
        assertEquals(listOf(NetStatusRow.GATEWAY, NetStatusRow.PUBLIC_IP), netStatusRows(netStatusView(full, now, WidgetSizeClass.WIDE, false)))
        assertEquals(listOf(NetStatusRow.LINK), netStatusRows(netStatusView(full, now, WidgetSizeClass.SQUARE, false)))
        assertEquals(listOf(NetStatusRow.LINK, NetStatusRow.GATEWAY, NetStatusRow.PUBLIC_IP),
            netStatusRows(netStatusView(full, now, WidgetSizeClass.LARGE, false)))
        assertEquals(listOf(NetStatusRow.LINK, NetStatusRow.GATEWAY, NetStatusRow.PUBLIC_IP, NetStatusRow.SPEED),
            netStatusRows(netStatusView(full, now, WidgetSizeClass.TALL, false)))
        // Missing values free their place for the next row.
        val sparse = full.copy(gateway = null, radio = full.radio!!.copy(rxLinkMbps = null, txLinkMbps = null))
        assertEquals(listOf(NetStatusRow.PUBLIC_IP, NetStatusRow.SPEED), netStatusRows(netStatusView(sparse, now, WidgetSizeClass.LARGE, false)))
        // An enabled but missing public IP keeps its row for the reason.
        val noIp = netStatusView(sparse.copy(publicIp = null), now, WidgetSizeClass.SQUARE, false, NetStatusPrivacy(true, false))
        assertEquals(listOf(NetStatusRow.PUBLIC_IP), netStatusRows(noIp))
    }

    @Test fun withoutWifiTheMobileDataStandsIn() {
        val data = full.copy(radio = NetStatusRadio(now - 60_000, wifi = false), cell = NetStatusCell(now - 30_000, "Operator", "NR_NSA", -97, -11, 14))
        val view = netStatusView(data, now, WidgetSizeClass.LARGE, false)
        assertEquals(cz.netkit.shared.cellular.CellRat.NR_NSA, view.cell?.rat)
        assertEquals(cz.netkit.shared.cellular.CellQuality.FAIR, view.cell?.quality)
        assertEquals(cz.netkit.shared.widget.WidgetTone.FAIR, view.tone)
        assertNull(view.ssid, "no SSID without Wi-Fi"); assertNull(view.gatewayMs)
        assertEquals(listOf(NetStatusRow.CELL_DETAIL, NetStatusRow.PUBLIC_IP, NetStatusRow.SPEED), netStatusRows(view))
        assertEquals(listOf(NetStatusRow.CELL_DETAIL), netStatusRows(view.copy(size = WidgetSizeClass.SQUARE)))
        // With Wi-Fi the mobile part is not shown.
        assertNull(netStatusView(data.copy(radio = full.radio), now, WidgetSizeClass.LARGE, false).cell)
    }

    @Test fun hintsExplainMissingValues() {
        val empty = full.copy(ssid = null, publicIp = null)
        assertEquals(listOf(NetStatusHint.SSID_NEEDS_LOCATION, NetStatusHint.IP_LOOKUP_OFF),
            netStatusView(empty, now, WidgetSizeClass.LARGE, false, NetStatusPrivacy(locationGranted = false, publicIpLookupEnabled = false)).hints)
        assertEquals(listOf(NetStatusHint.SSID_NOT_YET, NetStatusHint.IP_NOT_YET),
            netStatusView(empty, now, WidgetSizeClass.SMALL, false, NetStatusPrivacy(true, true)).hints)
        assertEquals(listOf(NetStatusHint.HIDDEN_ON_LOCKSCREEN), netStatusView(full, now, WidgetSizeClass.LARGE, true).hints)
        assertEquals(emptyList(), netStatusView(full, now, WidgetSizeClass.LARGE, false).hints)
        assertEquals(emptyList(), netStatusView(full.copy(settings = NetStatusSettings()), now, WidgetSizeClass.LARGE, true).hints)
    }

    @Test fun ssidOptionOffOrLockScreenHidesSsidAndPublicIp() {
        val off = netStatusView(full.copy(settings = NetStatusSettings()), now, WidgetSizeClass.LARGE, lockscreen = false)
        assertNull(off.ssid); assertNull(off.publicIp)
        val locked = netStatusView(full, now, WidgetSizeClass.LARGE, lockscreen = true)
        assertNull(locked.ssid); assertNull(locked.publicIp)
        assertEquals(-58, locked.rssiDbm)
    }

    @Test fun olderThan24HoursIsStale() {
        val view = netStatusView(full, now + 25 * 3_600_000L, WidgetSizeClass.LARGE, lockscreen = false)
        assertEquals(NetStatusState.STALE, view.state)
        assertEquals(now - 12 * 60_000, view.lastAtMs)
        assertNull(view.rssiDbm); assertNull(view.ssid)
        // Exactly 24 h is still fresh; a time far in the future (clock moved back) is stale.
        assertEquals(NetStatusState.FRESH, netStatusView(full, now - 12 * 60_000 + NET_STATUS_STALE_AFTER_MS, WidgetSizeClass.SMALL, false).state)
        assertEquals(NetStatusState.STALE, netStatusView(full, now - 2 * 3_600_000 - NET_STATUS_FUTURE_TOLERANCE_MS - 1, WidgetSizeClass.SMALL, false).state)
    }

    @Test fun noDataAndSpeedOnly() {
        assertEquals(NetStatusState.NO_DATA, netStatusView(NetStatusData(), now, WidgetSizeClass.LARGE, false).state)
        // SSID alone is not a measurement.
        assertEquals(NetStatusState.NO_DATA, netStatusView(NetStatusData(ssid = full.ssid), now, WidgetSizeClass.LARGE, false).state)
        val speedOnly = netStatusView(NetStatusData(speed = full.speed), now, WidgetSizeClass.LARGE, false)
        assertEquals(NetStatusState.FRESH, speedOnly.state)
        assertNull(speedOnly.wifi); assertNull(speedOnly.radioAtMs)
        assertEquals(412.0, speedOnly.speed?.downloadMbps)
    }

    @Test fun noWifiAndWidthOfAnotherChannel() {
        val noWifi = full.copy(radio = NetStatusRadio(now, wifi = false))
        val view = netStatusView(noWifi, now, WidgetSizeClass.LARGE, false)
        assertEquals(false, view.wifi); assertNull(view.rssiDbm); assertNull(view.channel); assertNull(view.widthMhz); assertNull(view.rxLinkMbps)
        val moved = full.copy(radio = full.radio!!.copy(frequencyMhz = 5500))
        assertNull(netStatusView(moved, now, WidgetSizeClass.LARGE, false).widthMhz, "width belongs to channel 36 only")
    }

    @Test fun refreshMarksTheSource() {
        val refreshed = full.copy(radio = full.radio!!.copy(atMs = now, source = NetStatusRadioSource.WIDGET_REFRESH))
        val view = netStatusView(refreshed, now, WidgetSizeClass.LARGE, false)
        assertEquals(true, view.fromRefresh)
        assertEquals(now, view.mainAtMs)
        assertEquals(now - 12 * 60_000, view.gatewayMs?.ownTimeMs)
        assertEquals(now - 12 * 60_000, view.ssid?.ownTimeMs)
        // Revize S1 (P2): the refresh read the radio but the IP lookup failed: the stored IP keeps its own time.
        assertEquals(now - 3 * 3_600_000, view.publicIp?.ownTimeMs)
    }

    @Test fun refreshWithoutWifiDoesNotRenewTheMobileAge() {
        // Revize S1 (P2): a refresh without Wi-Fi writes a new radio time but does not read the mobile signal; the
        // hour-old mobile value must keep its age and must not say "Obnoveno".
        val cellAt = now - 60 * 60_000
        val data = full.copy(radio = NetStatusRadio(now, wifi = false, source = NetStatusRadioSource.WIDGET_REFRESH),
            cell = NetStatusCell(cellAt, "Operator", "LTE", -101, -12, 8))
        val view = netStatusView(data, now, WidgetSizeClass.LARGE, false)
        assertEquals(cellAt, view.cell?.atMs)
        assertEquals(cellAt, view.mainAtMs)
        assertEquals(now, view.radioAtMs)
        assertEquals(false, view.fromRefresh)
        // With Wi-Fi the radio time is the age, as before.
        assertEquals(full.radio!!.atMs, netStatusView(full, now, WidgetSizeClass.LARGE, false).mainAtMs)
        // Mobile data without any radio part: the mobile time.
        assertEquals(cellAt, netStatusView(data.copy(radio = null), now, WidgetSizeClass.LARGE, false).mainAtMs)
    }
}

class NetStatusRefreshDataTest {
    @Test fun roundTripAndRejects() {
        assertEquals(42, parseNetStatusRefreshData(netStatusRefreshData(42)))
        assertEquals(Int.MAX_VALUE, parseNetStatusRefreshData(netStatusRefreshData(Int.MAX_VALUE)))
        for (bad in listOf(null, "", "netkit-netstatus://refresh/", "netkit-netstatus://refresh/0", "netkit-netstatus://refresh/-1",
            "netkit-netstatus://refresh/2147483648", "netkit-netstatus://refresh/12a", "netkit-netstatus://refresh/1/2",
            "netkit-wol://wake/1", "netkit-netstatus://refresh/99999999999")) assertNull(parseNetStatusRefreshData(bad), bad)
    }
}
