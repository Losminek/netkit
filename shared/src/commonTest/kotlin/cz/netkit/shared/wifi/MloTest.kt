package cz.netkit.shared.wifi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MloTest {
    private val address = "02:00:00:00:52:ab"
    private val link = AssociatedLink(1, 2, 36, 5180, -55, 3)
    private val scan = MloScanWidth(address.uppercase(), 1, 5180, 1000, 4)
    private fun read(links: List<AssociatedLink> = listOf(link), mld: String? = address.uppercase(),
        allowed: Boolean = true, scans: List<MloScanWidth> = listOf(scan), now: Long = 1100) =
        mloConnection(links, mld, allowed, scans, now)

    @Test fun emptyOrInvalidLinksHideTheCard() {
        assertNull(read(emptyList()))
        assertNull(read(listOf(link.copy(id = -1), link.copy(id = 16))))
    }

    @Test fun stableOrderAndDistinctLinksWithTheirOwnMetrics() {
        val other = link.copy(id = 0, band = 8, channel = 5, frequencyMhz = 5975, state = 2, rssi = -67)
        assertEquals(MloConnection(listOf(
            MloLinkInfo(0, MloBand.GHZ_6, 5, -67, MloState.IDLE, null),
            MloLinkInfo(1, MloBand.GHZ_5, 36, -55, MloState.ACTIVE, MloWidth.W80_PLUS_80)), address),
            read(listOf(link, other, link)))
    }

    @Test fun permissionAndRedactionSuppressAddressAndScanMatch() {
        for (result in listOf(read(allowed = false), read(mld = "02:00:00:00:00:00"), read(mld = null))) {
            assertNull(result!!.apMldAddress)
            assertNull(result.links.single().advertisedWidth)
            assertEquals(-55, result.links.single().rssiDbm)
        }
    }

    @Test fun unknownFieldsRemainUnknown() {
        val invalid = link.copy(band = 99, state = 0, channel = 0, rssi = -127, frequencyMhz = -1)
        assertEquals(MloLinkInfo(1, null, null, null, MloState.UNKNOWN, null), read(listOf(invalid))!!.links.single())
        assertEquals(MloBand.GHZ_2_4, read(listOf(link.copy(band = 1)))!!.links.single().band)
        val unassociated = read(listOf(link.copy(band = 16, state = 1)))!!.links.single()
        assertEquals(MloBand.GHZ_60, unassociated.band)
        assertEquals(MloState.UNASSOCIATED, unassociated.state)
    }

    @Test fun widthRequiresSameMldLinkFrequencyAndRecentTimestamp() {
        for (wrong in listOf(scan.copy(mld = "02:00:00:00:52:cd"), scan.copy(id = 2),
            scan.copy(frequencyMhz = 5200), scan.copy(seenMs = 0), scan.copy(seenMs = 1101), scan.copy(widthCode = 99)))
            assertNull(read(scans = listOf(wrong))!!.links.single().advertisedWidth)
        assertNull(read(now = 1001 + WIFI_DATASET_WARNING_MS)!!.links.single().advertisedWidth)
        assertEquals(MloWidth.W80_PLUS_80, read(now = 1000 + WIFI_DATASET_WARNING_MS)!!.links.single().advertisedWidth)
    }

    @Test fun newestMatchingScanWinsAndAllDocumentedWidthsMap() {
        val expected = listOf(MloWidth.W20, MloWidth.W40, MloWidth.W80, MloWidth.W160, MloWidth.W80_PLUS_80, MloWidth.W320)
        for ((code, width) in expected.withIndex())
            assertEquals(width, read(scans = listOf(scan.copy(widthCode = code, seenMs = 1050), scan))!!.links.single().advertisedWidth)
    }
}
