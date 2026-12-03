package cz.netkit.shared.netstatus

import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellSignal
import cz.netkit.shared.cellular.cellQuality
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetTone
import cz.netkit.shared.widget.widgetSecondaryRows
import cz.netkit.shared.widget.widgetTone
import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.wifi.bandForFrequency
import cz.netkit.shared.wifi.channelForFrequency
import cz.netkit.shared.wifi.signalQuality
import kotlin.math.abs


enum class NetStatusState {
    /** Some part is younger than [NET_STATUS_STALE_AFTER_MS]. */
    FRESH,
    /** Everything is older (or its time lies in the future): grey "Open NetKit to measure" with the last time. */
    STALE,
    /** Nothing measured yet. */
    NO_DATA,
}

/** A value and, when it was not measured together with the signal, its own time to show next to it. */
data class NetStatusStamped<T>(val value: T, val ownTimeMs: Long?)

/**
 * Everything one widget drawing shows, decided without Android (zadání 37 §2.3–2.6).
 *
 * @property radioAtMs time of the radio part (Wi-Fi values or "Bez Wi-Fi").
 * @property mainAtMs time of the main value the widget shows its live age ("před …") from: the mobile
 *   measurement when [cell] stands in, else [radioAtMs]. A refresh without Wi-Fi renews only the radio part,
 *   never the mobile value (zadání 55, revize).
 * @property fromRefresh the main value comes from the widget's refresh ("Obnoveno před …"); never for [cell].
 * @property lastAtMs newest part (stale state: "naposledy …").
 * @property wifi the radio part says Wi-Fi was connected; `false` = "Bez Wi-Fi"; `null` = no radio part.
 * @property ssid / [publicIp] only with their option on, never on the lock screen.
 */
data class NetStatusView(
    val size: WidgetSizeClass,
    val state: NetStatusState,
    val radioAtMs: Long? = null,
    val lastAtMs: Long? = null,
    val wifi: Boolean? = null,
    val fromRefresh: Boolean = false,
    val rssiDbm: Int? = null,
    val quality: SignalQuality = SignalQuality.UNKNOWN,
    val channel: Int? = null,
    val band: WifiBand = WifiBand.UNKNOWN,
    val widthMhz: Int? = null,
    val rxLinkMbps: Int? = null,
    val txLinkMbps: Int? = null,
    val gatewayMs: NetStatusStamped<Double>? = null,
    val speed: NetStatusSpeed? = null,
    val ssid: NetStatusStamped<String>? = null,
    val publicIp: NetStatusStamped<String>? = null,
    /** Provider (AS name) of [publicIp], shown with it. */
    val provider: String? = null,
    /** Zadání 55: mobile data when there is no Wi-Fi ([wifi] == false) and Přehled saw the data SIM. */
    val cell: NetStatusCellView? = null,
    /** Why an enabled SSID / public IP is missing (shown instead of the value). */
    val hints: List<NetStatusHint> = emptyList(),
) {
    /** Colour of the main value: Wi-Fi RSSI, or the mobile signal without Wi-Fi. */
    val tone: WidgetTone get() = cell?.let { widgetTone(it.quality) } ?: widgetTone(quality)

    val mainAtMs: Long? get() = cell?.atMs ?: radioAtMs
}

/** Mobile data on the widget: operator, standard, primary value (RSRP / RSSI) and its quality. */
data class NetStatusCellView(
    val atMs: Long,
    val operator: String?,
    val rat: CellRat,
    val dbm: Int?,
    val rsrqDb: Int?,
    val sinrDb: Int?,
    val quality: CellQuality,
)

/** Secondary rows of the widget, in priority order; a layout shows as many as [widgetSecondaryRows] allows. */
enum class NetStatusRow { LINK, GATEWAY, PUBLIC_IP, SPEED, CELL_DETAIL }

/**
 * The rows [view] has values for, in priority order, cut to what the layout class [NetStatusView.size] fits.
 * Band / channel / width are not a row: every layout shows them next to the title. The narrow 4×1 column
 * prefers gateway and public IP; the others start with the link rate. A public IP that is enabled but
 * missing keeps its row for the reason ([NetStatusView.hints]).
 */
fun netStatusRows(view: NetStatusView): List<NetStatusRow> {
    if (view.state != NetStatusState.FRESH) return emptyList()
    val ipHint = view.hints.any { it == NetStatusHint.IP_LOOKUP_OFF || it == NetStatusHint.IP_NOT_YET || it == NetStatusHint.HIDDEN_ON_LOCKSCREEN }
    val present = buildSet {
        if (view.wifi == true) {
            if (view.rxLinkMbps != null || view.txLinkMbps != null) add(NetStatusRow.LINK)
            if (view.gatewayMs != null) add(NetStatusRow.GATEWAY)
        }
        if (view.cell != null && (view.cell.rsrqDb != null || view.cell.sinrDb != null)) add(NetStatusRow.CELL_DETAIL)
        if (view.publicIp != null || ipHint) add(NetStatusRow.PUBLIC_IP)
        if (view.speed != null) add(NetStatusRow.SPEED)
    }
    val order = if (view.size == WidgetSizeClass.WIDE)
        listOf(NetStatusRow.CELL_DETAIL, NetStatusRow.GATEWAY, NetStatusRow.PUBLIC_IP, NetStatusRow.LINK, NetStatusRow.SPEED)
        else listOf(NetStatusRow.CELL_DETAIL, NetStatusRow.LINK, NetStatusRow.GATEWAY, NetStatusRow.PUBLIC_IP, NetStatusRow.SPEED)
    return order.filter { it in present }.take(widgetSecondaryRows(view.size))
}

/**
 * Why an enabled SSID / public IP is not on the widget (zadání 55, H5): the widget says so instead of silently
 * leaving the value out.
 */
enum class NetStatusHint {
    /** SSID option on, but the app lacks precise location (Android redacts the SSID without it). */
    SSID_NEEDS_LOCATION,
    /** SSID option on, permission there, but no SSID measured yet: open Přehled (or tap refresh). */
    SSID_NOT_YET,
    /** Public IP option on, but the lookup is switched off in the app. */
    IP_LOOKUP_OFF,
    /** Public IP option on, lookup on, nothing looked up yet. */
    IP_NOT_YET,
    /** Lock screen host: SSID and public IP are hidden there (D33 §7). */
    HIDDEN_ON_LOCKSCREEN,
}

/**
 * The widget content for [data] at [nowMs]. On the lock screen ([lockscreen], Android 15+ keyguard host)
 * SSID and public IP are never shown, whatever the options say.
 *
 * Zadání 55 (H1): every size class gets SSID and public IP (by the options); which of them fit is the
 * layout's decision ([netStatusRows], the header), not the model's. [privacy] (null = unknown, previews)
 * only explains a missing value ([NetStatusView.hints]).
 */
fun netStatusView(data: NetStatusData, nowMs: Long, size: WidgetSizeClass, lockscreen: Boolean,
                  privacy: NetStatusPrivacy? = null): NetStatusView {
    val radio = data.radio
    val times = listOfNotNull(radio?.atMs, data.gateway?.atMs, data.speed?.atMs, data.cell?.atMs)
    val last = times.maxOrNull() ?: return NetStatusView(size, NetStatusState.NO_DATA)
    val age = nowMs - last
    if (age > NET_STATUS_STALE_AFTER_MS || age < -NET_STATUS_FUTURE_TOLERANCE_MS) {
        return NetStatusView(size, NetStatusState.STALE, radioAtMs = radio?.atMs, lastAtMs = last)
    }
    fun own(atMs: Long): Long? = atMs.takeIf { radio == null || abs(it - radio.atMs) > NET_STATUS_SAME_MEASUREMENT_MS }
    val wifi = radio?.wifi == true
    val frequency = radio?.frequencyMhz.takeIf { wifi }
    // Without Wi-Fi (or before any Wi-Fi reading) the mobile data of the same session stands in (D33 §5).
    val cell = data.cell?.takeIf { !wifi && nowMs - it.atMs in -NET_STATUS_FUTURE_TOLERANCE_MS..NET_STATUS_STALE_AFTER_MS }
        ?.let { c ->
            val rat = CellRat.entries.firstOrNull { it.name == c.rat } ?: CellRat.UNKNOWN
            val lteLike = rat == CellRat.LTE || rat == CellRat.NR_NSA || rat == CellRat.NR_SA
            val signal = c.dbm?.let { CellSignal(if (lteLike) it else null, c.rsrqDb, c.sinrDb, if (lteLike) null else it, null, rat) }
            NetStatusCellView(c.atMs, c.operator, rat, c.dbm, c.rsrqDb, c.sinrDb, cellQuality(signal))
        }
    val showPrivate = !lockscreen
    val ssid = data.ssid?.takeIf { showPrivate && data.settings.showSsid && wifi }?.let { NetStatusStamped(it.value, own(it.atMs)) }
    val ip = data.publicIp?.takeIf { showPrivate && data.settings.showPublicIp }
    val hints = buildList {
        if (lockscreen && (data.settings.showSsid || data.settings.showPublicIp)) add(NetStatusHint.HIDDEN_ON_LOCKSCREEN)
        if (!lockscreen && data.settings.showSsid && wifi && ssid == null)
            add(if (privacy?.locationGranted == false) NetStatusHint.SSID_NEEDS_LOCATION else NetStatusHint.SSID_NOT_YET)
        if (!lockscreen && data.settings.showPublicIp && ip == null)
            add(if (privacy?.publicIpLookupEnabled == false) NetStatusHint.IP_LOOKUP_OFF else NetStatusHint.IP_NOT_YET)
    }
    return NetStatusView(
        size = size,
        state = NetStatusState.FRESH,
        radioAtMs = radio?.atMs,
        lastAtMs = last,
        wifi = radio?.wifi,
        fromRefresh = radio?.source == NetStatusRadioSource.WIDGET_REFRESH && cell == null,
        rssiDbm = radio?.rssiDbm.takeIf { wifi },
        quality = radio?.rssiDbm?.takeIf { wifi }?.let(::signalQuality) ?: SignalQuality.UNKNOWN,
        channel = frequency?.let(::channelForFrequency),
        band = frequency?.let(::bandForFrequency) ?: WifiBand.UNKNOWN,
        widthMhz = data.width?.takeIf { frequency != null && it.frequencyMhz == frequency }?.widthMhz,
        rxLinkMbps = radio?.rxLinkMbps.takeIf { wifi },
        txLinkMbps = radio?.txLinkMbps.takeIf { wifi },
        gatewayMs = data.gateway?.takeIf { wifi }?.let { NetStatusStamped(it.latencyMs, own(it.atMs)) },
        speed = data.speed,
        ssid = ssid,
        publicIp = ip?.let { NetStatusStamped(it.value, own(it.atMs)) },
        provider = ip?.detail,
        cell = cell,
        hints = hints,
    )
}
