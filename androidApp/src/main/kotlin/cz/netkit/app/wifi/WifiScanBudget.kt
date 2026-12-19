package cz.netkit.app.wifi

import cz.netkit.shared.wifi.WifiAccessIssue

internal const val WIFI_SCAN_LIMIT = 4

internal data class WifiScanBudget(val remaining: Int, val waitSeconds: Long)

/** Own accepted startScan calls only. Advisory: the system's budget is not observable. */
internal class WifiScanWindow(private val nowMs: () -> Long) {
    private val starts = ArrayDeque<Long>()

    @Synchronized fun accepted() {
        prune(nowMs())
        starts.addLast(nowMs())
        // When throttling is disabled we still need only the last four starts.
        while (starts.size > WIFI_SCAN_LIMIT) starts.removeFirst()
    }

    @Synchronized fun budget(): WifiScanBudget {
        val now = nowMs()
        prune(now)
        val wait = if (starts.size < WIFI_SCAN_LIMIT) 0 else ((120_000 - (now - starts.first()) + 999) / 1000).coerceAtLeast(0)
        return WifiScanBudget((WIFI_SCAN_LIMIT - starts.size).coerceAtLeast(0), wait)
    }

    private fun prune(now: Long) {
        while (starts.isNotEmpty() && now - starts.first() >= 120_000) starts.removeFirst()
    }
}

/** The first visit is consumed even if scanning is unavailable. Only a manual action may retry. */
internal class FirstSpectrumVisit {
    private var visited = false

    fun consume() { visited = true }

    fun shouldScan(issue: WifiAccessIssue, remaining: Int): Boolean {
        if (visited) return false
        visited = true
        return issue == WifiAccessIssue.NONE && remaining > 0
    }
}
