package cz.netkit.shared.netstatus

import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.wifi.bandForFrequency
import cz.netkit.shared.wifi.channelForFrequency
import cz.netkit.shared.wifi.signalQuality
import kotlin.math.abs

/** Small = 2×1 (RSSI, channel, age), medium = 4×2 (+ link, gateway, speed test, opt-in SSID / public IP). */
enum class NetStatusWidgetSize { SMALL, MEDIUM }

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
 * @property radioAtMs time of the signal values; the widget shows its age live ("před …") from it.
 * @property lastAtMs newest part (stale state: "naposledy …").
 * @property wifi the radio part says Wi-Fi was connected; `false` = "Bez Wi-Fi"; `null` = no radio part.
 * @property ssid / [publicIp] only with their option on, never on the lock screen.
 */
data class NetStatusView(
    val size: NetStatusWidgetSize,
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
)

/**
 * The widget content for [data] at [nowMs]. On the lock screen ([lockscreen], Android 15+ keyguard host)
 * SSID and public IP are never shown, whatever the options say.
 */
fun netStatusView(data: NetStatusData, nowMs: Long, size: NetStatusWidgetSize, lockscreen: Boolean): NetStatusView {
    val radio = data.radio
    val times = listOfNotNull(radio?.atMs, data.gateway?.atMs, data.speed?.atMs)
    val last = times.maxOrNull() ?: return NetStatusView(size, NetStatusState.NO_DATA)
    val age = nowMs - last
    if (age > NET_STATUS_STALE_AFTER_MS || age < -NET_STATUS_FUTURE_TOLERANCE_MS) {
        return NetStatusView(size, NetStatusState.STALE, radioAtMs = radio?.atMs, lastAtMs = last)
    }
    fun own(atMs: Long): Long? = atMs.takeIf { radio == null || abs(it - radio.atMs) > NET_STATUS_SAME_MEASUREMENT_MS }
    val frequency = radio?.frequencyMhz.takeIf { radio?.wifi == true }
    val base = NetStatusView(
        size = size,
        state = NetStatusState.FRESH,
        radioAtMs = radio?.atMs,
        lastAtMs = last,
        wifi = radio?.wifi,
        fromRefresh = radio?.source == NetStatusRadioSource.WIDGET_REFRESH,
        rssiDbm = radio?.rssiDbm.takeIf { radio?.wifi == true },
        quality = radio?.rssiDbm?.takeIf { radio.wifi }?.let(::signalQuality) ?: SignalQuality.UNKNOWN,
        channel = frequency?.let(::channelForFrequency),
        band = frequency?.let(::bandForFrequency) ?: WifiBand.UNKNOWN,
    )
    if (size == NetStatusWidgetSize.SMALL) return base
    val showPrivate = !lockscreen
    return base.copy(
        widthMhz = data.width?.takeIf { frequency != null && it.frequencyMhz == frequency }?.widthMhz,
        rxLinkMbps = radio?.rxLinkMbps.takeIf { radio?.wifi == true },
        txLinkMbps = radio?.txLinkMbps.takeIf { radio?.wifi == true },
        gatewayMs = data.gateway?.let { NetStatusStamped(it.latencyMs, own(it.atMs)) },
        speed = data.speed,
        ssid = data.ssid?.takeIf { showPrivate && data.settings.showSsid }?.let { NetStatusStamped(it.value, own(it.atMs)) },
        publicIp = data.publicIp?.takeIf { showPrivate && data.settings.showPublicIp }?.let { NetStatusStamped(it.value, own(it.atMs)) },
    )
}
