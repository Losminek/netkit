package cz.netkit.shared.wifi

/*
 * Zadání 38 §2.5: informative 2.4 GHz channel raster by country code (ISO 3166-1 alpha-2, as
 * Android's TelephonyManager.getNetworkCountryIso() gives it). It is a note only: channel health,
 * the heat strip and the recommendations keep their global raster (1, 6, 11) and are not changed.
 * Without a country code, or for a country outside the table, nothing is shown.
 */

enum class WifiRegion { EU, US, JP }

/**
 * Permitted 2.4 GHz channels of a region: [firstChannel]..[lastChannel]; [dsssOnlyChannel] is a
 * channel allowed only for 802.11b (DSSS/CCK), i.e. Japan's channel 14.
 */
data class Regional24Raster(
    val region: WifiRegion,
    val countryCode: String,
    val firstChannel: Int,
    val lastChannel: Int,
    val dsssOnlyChannel: Int? = null,
) {
    /** Channel within the region's raster for OFDM (802.11g/n/ax), i.e. excluding a DSSS-only channel. */
    fun allowsOfdm(channel: Int): Boolean = channel in firstChannel..lastChannel && channel != dsssOnlyChannel
}

/** EU member states (ISO 3166-1 alpha-2; Greece is "GR" in ISO, "EL" is the EU's own code). */
val EU_COUNTRY_CODES: Set<String> = setOf(
    "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE", "IT", "LV", "LT", "LU",
    "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE",
)

/**
 * Maps a country code (any case, surrounding blanks ignored) to the informative 2.4 GHz raster:
 * EU 1–13, US 1–11, JP 1–14 (14 802.11b only). Null for a blank, malformed or other country.
 */
fun regional24Raster(countryCode: String?): Regional24Raster? {
    val code = countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } } ?: return null
    return when {
        code in EU_COUNTRY_CODES -> Regional24Raster(WifiRegion.EU, code, 1, 13)
        code == "US" -> Regional24Raster(WifiRegion.US, code, 1, 11)
        code == "JP" -> Regional24Raster(WifiRegion.JP, code, 1, 14, dsssOnlyChannel = 14)
        else -> null
    }
}
