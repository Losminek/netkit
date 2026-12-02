package cz.netkit.shared.wifi

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 * Zadání 38 §2.3: export of one Wi-Fi scan as CSV or JSON. The file is written only to a
 * document the user picks (SAF); it contains identifiers of networks around the user (SSID,
 * BSSID), the UI warns before saving. Nothing is sent anywhere.
 */

enum class WifiExportFormat(val extension: String, val mimeType: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json"),
}

/** Format id and version of the JSON documents (scan and walk log). */
const val WIFI_SCAN_EXPORT_FORMAT = "netkit-wifi-scan"
const val WIFI_EXPORT_VERSION = 1

/** One exported AP. Units in the names; null = the value is unknown (empty CSV cell). */
@Serializable
data class WifiScanExportRow(
    /** ISO 8601 UTC time of the AP's own observation (scan timestamp), else of the scan. */
    val time: String,
    val ssid: String?,
    val bssid: String,
    val vendor: String?,
    /** "2.4", "5", "6" or null for an unknown band. */
    val band: String?,
    val channel: Int?,
    val widthMhz: Int?,
    /** Centre frequency as reported by the AP (`centerFreq0`); null when not reported. */
    val centerMhz: Int?,
    /** Second centre of an 80+80 MHz AP. */
    val center2Mhz: Int?,
    val frequencyMhz: Int,
    val rssiDbm: Int,
    /** [WifiSecurity] name. */
    val security: String,
    /** 802.11 amendment letters ("ax", "ac", …). */
    val standard: String?,
    val bssLoadStations: Int?,
    val bssLoadUtilizationPercent: Int?,
    val connected: Boolean,
)

@Serializable
data class WifiScanExportDocument(
    val format: String = WIFI_SCAN_EXPORT_FORMAT,
    val version: Int = WIFI_EXPORT_VERSION,
    val exportedAt: String,
    /** Receipt of the confirmed scan (ISO 8601 UTC); null when the dataset was never confirmed. */
    val scanReceivedAt: String?,
    val accessPoints: List<WifiScanExportRow>,
)

/**
 * Wall-clock time of an `elapsedRealtime` instant, given one simultaneous reading of both clocks
 * ([nowEpochMs], [nowElapsedMs]). Null for an invalid or future elapsed time.
 */
fun elapsedToEpochMs(elapsedMs: Long?, nowEpochMs: Long, nowElapsedMs: Long): Long? =
    elapsedMs?.takeIf { it in 0..nowElapsedMs }?.let { nowEpochMs - (nowElapsedMs - it) }

fun wifiBandLabel(band: WifiBand): String? = when (band) {
    WifiBand.GHZ_2_4 -> "2.4"
    WifiBand.GHZ_5 -> "5"
    WifiBand.GHZ_6 -> "6"
    WifiBand.UNKNOWN -> null
}

/** Rows of [points] in a stable order (band, channel, BSSID). */
fun wifiScanExportRows(points: List<AccessPoint>, nowEpochMs: Long, nowElapsedMs: Long,
                       scanReceivedElapsedMs: Long?): List<WifiScanExportRow> {
    val scanTime = elapsedToEpochMs(scanReceivedElapsedMs, nowEpochMs, nowElapsedMs) ?: nowEpochMs
    return points.sortedWith(compareBy<AccessPoint> { it.band.ordinal }.thenBy { it.channel ?: Int.MAX_VALUE }
        .thenBy { accessPointKey(it) }).map { ap ->
        WifiScanExportRow(
            time = isoUtc(elapsedToEpochMs(ap.seenAtElapsedMs, nowEpochMs, nowElapsedMs) ?: scanTime),
            ssid = ap.ssid,
            bssid = normalizeBssid(ap.bssid).orEmpty(),
            vendor = ap.vendor,
            band = wifiBandLabel(ap.band),
            channel = ap.channel,
            widthMhz = ap.widthMhz,
            centerMhz = ap.centerFrequencyMhz,
            center2Mhz = ap.secondaryCenterFrequencyMhz,
            frequencyMhz = ap.frequencyMhz,
            rssiDbm = ap.rssiDbm,
            security = ap.security.name,
            standard = ap.standard,
            bssLoadStations = ap.stationCount,
            bssLoadUtilizationPercent = ap.channelUtilizationPercent,
            connected = ap.isCurrent,
        )
    }
}

private val exportJson = Json { prettyPrint = true; encodeDefaults = true }

private const val SCAN_CSV_HEADER = "time,ssid,bssid,vendor,band,channel,width_mhz,center_mhz,center2_mhz,frequency_mhz," +
    "rssi_dbm,security,standard,bss_load_stations,bss_load_utilization_percent,connected"

/**
 * Serializes one scan. CSV: RFC 4180 (CRLF-free `\n` line ends, every text cell quoted, quotes
 * doubled, commas and line breaks kept inside the quotes), spreadsheet formulas neutralized
 * ([csvText]); numbers are plain. JSON: [WifiScanExportDocument].
 */
fun exportWifiScan(points: List<AccessPoint>, format: WifiExportFormat, nowEpochMs: Long, nowElapsedMs: Long,
                   scanReceivedElapsedMs: Long?): String {
    val rows = wifiScanExportRows(points, nowEpochMs, nowElapsedMs, scanReceivedElapsedMs)
    return when (format) {
        WifiExportFormat.JSON -> exportJson.encodeToString(WifiScanExportDocument(
            exportedAt = isoUtc(nowEpochMs),
            scanReceivedAt = elapsedToEpochMs(scanReceivedElapsedMs, nowEpochMs, nowElapsedMs)?.let(::isoUtc),
            accessPoints = rows,
        )) + "\n"
        WifiExportFormat.CSV -> buildString {
            append(SCAN_CSV_HEADER).append('\n')
            rows.forEach { row ->
                append(listOf(csvText(row.time), csvText(row.ssid), csvText(row.bssid), csvText(row.vendor), csvText(row.band),
                    csvNumber(row.channel), csvNumber(row.widthMhz), csvNumber(row.centerMhz), csvNumber(row.center2Mhz),
                    csvNumber(row.frequencyMhz), csvNumber(row.rssiDbm), csvText(row.security), csvText(row.standard),
                    csvNumber(row.bssLoadStations), csvNumber(row.bssLoadUtilizationPercent), row.connected.toString())
                    .joinToString(","))
                append('\n')
            }
        }
    }
}

/** Export text of the dataset in [state] at the moment of the call; null when there is no AP to export. */
fun scanExportText(state: WifiAnalyzerState, format: WifiExportFormat, nowEpochMs: Long, nowElapsedMs: Long): String? =
    state.accessPoints.takeIf { it.isNotEmpty() }
        ?.let { exportWifiScan(it, format, nowEpochMs, nowElapsedMs, state.lastUpdatedElapsedMs) }

/** Characters that make a spreadsheet treat a cell as a formula (OWASP CSV injection). */
private val FORMULA_START = setOf('=', '+', '-', '@', '\t', '\r')

/**
 * One quoted CSV text cell; null → empty unquoted cell. SSIDs and vendor names are untrusted:
 * a leading formula character gets a `'` prefix so a spreadsheet shows it as text.
 */
internal fun csvText(value: String?): String {
    if (value == null) return ""
    val safe = if (value.firstOrNull() in FORMULA_START) "'$value" else value
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

internal fun csvNumber(value: Number?): String = value?.toString().orEmpty()

/** `2026-12-01T09:05:03.042Z` for epoch milliseconds (proleptic Gregorian, UTC). */
fun isoUtc(epochMs: Long): String {
    val days = floorDiv(epochMs, 86_400_000L)
    val msOfDay = epochMs - days * 86_400_000L
    // Howard Hinnant, civil_from_days.
    val z = days + 719_468
    val era = floorDiv(z, 146_097)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    fun pad(value: Long, width: Int) = value.toString().padStart(width, '0')
    return "${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}T${pad(msOfDay / 3_600_000, 2)}:" +
        "${pad(msOfDay / 60_000 % 60, 2)}:${pad(msOfDay / 1_000 % 60, 2)}.${pad(msOfDay % 1_000, 3)}Z"
}

private fun floorDiv(a: Long, b: Long): Long = a.floorDiv(b)
