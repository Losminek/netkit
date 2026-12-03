package cz.netkit.shared.widget

import cz.netkit.shared.net.NetKind
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord

/*
 * Speed widget (zadání 55 S4): the last speed-test result from the local history (↓/↑/ping, server, network kind,
 * age) and a "Spustit test" action. No SSID on the home screen (the history keeps it, the widget does not show it).
 * The action may start a test only through the app's own non-exported launch activity, which hands MainActivity a
 * one-time token ([SpeedAutostartTokens]); MainActivity is exported, so a target from any other app only opens the
 * Speed segment and never starts a test.
 */

/** What the widget draws from the history. [history] = older results for the tall layout (newest first). */
data class SpeedWidgetView(
    val last: SpeedRecord?,
    val history: List<SpeedRecord>,
    /**
     * When [last] was measured (its own timestamp). The widget shows it as an absolute date and time: it has no
     * periodic update, so a relative age ("5 min ago") drawn once would stay wrong (revize S4).
     */
    val measuredAtMs: Long?,
    val partial: Boolean,
    val network: NetKind?,
    val engine: SpeedEngine?,
)

/** How many older results the tall layout lists below the last one. */
const val SPEED_WIDGET_HISTORY = 3

/**
 * [records] newest first (the history order). The last complete-or-partial result with at least one direction;
 * iperf3 runs count too (they are speed tests in the same history).
 */
fun speedWidgetView(records: List<SpeedRecord>, size: WidgetSizeClass): SpeedWidgetView {
    val usable = records.filter { it.downloadMbps != null || it.uploadMbps != null }
    val last = usable.firstOrNull()
    val history = if (size == WidgetSizeClass.TALL) usable.drop(1).take(SPEED_WIDGET_HISTORY) else emptyList()
    return SpeedWidgetView(last, history, last?.timestampMs,
        last?.partial == true, last?.measuredKind, last?.engine)
}

/** Lifetime of an autostart token: the launch activity hands it to MainActivity at once. */
const val SPEED_AUTOSTART_TTL_MS = 15_000L

/**
 * One-time tokens of the widget's "Spustit test" (in memory of the app process only). [issue] is called by the
 * non-exported launch activity with a random value from a secure generator; [consume] by MainActivity accepts
 * a token once and only within [SPEED_AUTOSTART_TTL_MS]. Another app cannot read the process memory, so it cannot
 * present a valid token; a lost token (process death) only means the app opens without starting the test.
 */
class SpeedAutostartTokens(private val ttlMs: Long = SPEED_AUTOSTART_TTL_MS) {
    private var token: String? = null
    private var issuedAt = 0L

    fun issue(value: String, nowMs: Long): String {
        require(value.length in 16..128)
        token = value
        issuedAt = nowMs
        return value
    }

    fun consume(value: String?, nowMs: Long): Boolean {
        val current = token ?: return false
        if (value == null) return false
        val ok = constantTimeEquals(current, value) && nowMs - issuedAt in 0..ttlMs
        // Any presented token ends the current one: no guessing loop against the same value.
        token = null
        return ok
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }
}
