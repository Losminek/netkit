package cz.netkit.shared.netstatus

import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.WifiBand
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
        val view = netStatusView(full, now, NetStatusWidgetSize.MEDIUM, lockscreen = false)
        assertEquals(NetStatusState.FRESH, view.state)
        assertEquals(-58, view.rssiDbm); assertEquals(36, view.channel); assertEquals(WifiBand.GHZ_5, view.band); assertEquals(80, view.widthMhz)
        assertEquals(cz.netkit.shared.wifi.signalQuality(-58), view.quality)
        assertEquals(SignalQuality.UNKNOWN, netStatusView(NetStatusData(radio = NetStatusRadio(now, wifi = false)), now,
            NetStatusWidgetSize.MEDIUM, false).quality)
        assertEquals(866, view.rxLinkMbps); assertEquals(780, view.txLinkMbps)
        assertEquals(NetStatusStamped(2.4, null), view.gatewayMs, "same measurement as the signal: no own time")
        assertEquals(412.0, view.speed?.downloadMbps)
        assertEquals(NetStatusStamped("TestNet-5G", null), view.ssid)
        assertEquals(NetStatusStamped("203.0.113.7", now - 3 * 3_600_000), view.publicIp, "older value shows its own time")
        assertEquals(now - 12 * 60_000, view.radioAtMs)
    }

    @Test fun smallShowsSignalChannelAndAgeOnly() {
        val view = netStatusView(full, now, NetStatusWidgetSize.SMALL, lockscreen = false)
        assertEquals(-58, view.rssiDbm); assertEquals(36, view.channel); assertEquals(now - 12 * 60_000, view.radioAtMs)
        assertNull(view.widthMhz); assertNull(view.rxLinkMbps); assertNull(view.gatewayMs); assertNull(view.speed)
        assertNull(view.ssid); assertNull(view.publicIp)
    }

    @Test fun ssidOptionOffOrLockScreenHidesSsidAndPublicIp() {
        val off = netStatusView(full.copy(settings = NetStatusSettings()), now, NetStatusWidgetSize.MEDIUM, lockscreen = false)
        assertNull(off.ssid); assertNull(off.publicIp)
        val locked = netStatusView(full, now, NetStatusWidgetSize.MEDIUM, lockscreen = true)
        assertNull(locked.ssid); assertNull(locked.publicIp)
        assertEquals(-58, locked.rssiDbm)
    }

    @Test fun olderThan24HoursIsStale() {
        val view = netStatusView(full, now + 25 * 3_600_000L, NetStatusWidgetSize.MEDIUM, lockscreen = false)
        assertEquals(NetStatusState.STALE, view.state)
        assertEquals(now - 12 * 60_000, view.lastAtMs)
        assertNull(view.rssiDbm); assertNull(view.ssid)
        // Exactly 24 h is still fresh; a time far in the future (clock moved back) is stale.
        assertEquals(NetStatusState.FRESH, netStatusView(full, now - 12 * 60_000 + NET_STATUS_STALE_AFTER_MS, NetStatusWidgetSize.SMALL, false).state)
        assertEquals(NetStatusState.STALE, netStatusView(full, now - 2 * 3_600_000 - NET_STATUS_FUTURE_TOLERANCE_MS - 1, NetStatusWidgetSize.SMALL, false).state)
    }

    @Test fun noDataAndSpeedOnly() {
        assertEquals(NetStatusState.NO_DATA, netStatusView(NetStatusData(), now, NetStatusWidgetSize.MEDIUM, false).state)
        // SSID alone is not a measurement.
        assertEquals(NetStatusState.NO_DATA, netStatusView(NetStatusData(ssid = full.ssid), now, NetStatusWidgetSize.MEDIUM, false).state)
        val speedOnly = netStatusView(NetStatusData(speed = full.speed), now, NetStatusWidgetSize.MEDIUM, false)
        assertEquals(NetStatusState.FRESH, speedOnly.state)
        assertNull(speedOnly.wifi); assertNull(speedOnly.radioAtMs)
        assertEquals(412.0, speedOnly.speed?.downloadMbps)
    }

    @Test fun noWifiAndWidthOfAnotherChannel() {
        val noWifi = full.copy(radio = NetStatusRadio(now, wifi = false))
        val view = netStatusView(noWifi, now, NetStatusWidgetSize.MEDIUM, false)
        assertEquals(false, view.wifi); assertNull(view.rssiDbm); assertNull(view.channel); assertNull(view.widthMhz); assertNull(view.rxLinkMbps)
        val moved = full.copy(radio = full.radio!!.copy(frequencyMhz = 5500))
        assertNull(netStatusView(moved, now, NetStatusWidgetSize.MEDIUM, false).widthMhz, "width belongs to channel 36 only")
    }

    @Test fun refreshMarksTheSource() {
        val refreshed = full.copy(radio = full.radio!!.copy(atMs = now, source = NetStatusRadioSource.WIDGET_REFRESH))
        val view = netStatusView(refreshed, now, NetStatusWidgetSize.MEDIUM, false)
        assertEquals(true, view.fromRefresh)
        assertEquals(now - 12 * 60_000, view.gatewayMs?.ownTimeMs)
        assertEquals(now - 12 * 60_000, view.ssid?.ownTimeMs)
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
