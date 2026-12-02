package cz.netkit.shared.speed

import cz.netkit.shared.net.NetKind
import kotlin.test.*

class SpeedDataEstimateTest {
    private fun record(kind: NetKind?, down: Double?, up: Double? = null, ts: Long = 1) =
        SpeedRecord(ts, SpeedEngine.LIBRESPEED, "zelina", downloadMbps = down, uploadMbps = up, networkKind = kind)

    @Test fun withoutHistoryIsConservative() {
        assertEquals(SpeedDataEstimate.Approximate(SPEED_DATA_FALLBACK_MB, false), estimateSpeedTestData(SpeedEngine.LIBRESPEED, emptyList(), NetKind.CELLULAR))
        assertEquals(200, SPEED_DATA_FALLBACK_MB)
    }

    @Test fun usesNewestResultOfTheSameKind() {
        // 100 Mbit/s down and 20 up for 10 s each: 125 + 25 = 150 MB, × 1.2 = 180 MB.
        val history = listOf(record(NetKind.WIFI, 900.0, 900.0, 3), record(NetKind.CELLULAR, 100.0, 20.0, 2), record(NetKind.CELLULAR, 5.0, 1.0, 1))
        assertEquals(SpeedDataEstimate.Approximate(180, true), estimateSpeedTestData(SpeedEngine.LIBRESPEED, history, NetKind.CELLULAR))
    }

    @Test fun ndt7UsesTheLongerDownloadCap() {
        // 100 × 15 s + 20 × 10 s = 1700 Mbit = 212.5 MB, × 1.2 = 255 → 260 MB.
        val history = listOf(record(NetKind.CELLULAR, 100.0, 20.0))
        assertEquals(SpeedDataEstimate.Approximate(260, true), estimateSpeedTestData(SpeedEngine.NDT7, history, NetKind.CELLULAR))
    }

    @Test fun unlimitedIperfWarnsEvenWithUsableHistory() {
        val history = listOf(record(NetKind.CELLULAR, 100.0, 20.0))
        for (reverse in listOf(false, true)) {
            val options = Iperf3Options(streams = 8, reverse = reverse)
            for (records in listOf(emptyList(), history)) {
                assertEquals(SpeedDataEstimate.Unlimited,
                    estimateSpeedTestData(SpeedEngine.IPERF3, records, NetKind.CELLULAR, options))
            }
        }
    }

    @Test fun limitedIperfCountsEachStreamForOneDirection() {
        val options = Iperf3Options(streams = 2, seconds = 10, bitsPerSecond = 2_000_000)
        for (reverse in listOf(false, true)) {
            assertEquals(SpeedDataEstimate.PayloadUpperBound(if (reverse) 7 else 5),
                estimateSpeedTestData(SpeedEngine.IPERF3, emptyList(), NetKind.CELLULAR, options.copy(reverse = reverse)))
        }
    }

    @Test fun limitedIperfRoundsUpAndHandlesTheMaximumRate() {
        fun bound(options: Iperf3Options) = estimateSpeedTestData(SpeedEngine.IPERF3, emptyList(), NetKind.WIFI, options)
        val short = Iperf3Options(streams = 2, seconds = 3, reverse = true, bitsPerSecond = 10_000_000)
        assertEquals(11_250_000L, short.payloadLimitBytes)
        assertEquals(SpeedDataEstimate.PayloadUpperBound(12), bound(short))
        assertEquals(SpeedDataEstimate.PayloadUpperBound(1), bound(Iperf3Options(bitsPerSecond = 10_000)))
        val maximum = Iperf3Options(streams = 8, seconds = 30, bitsPerSecond = 1_000_000_000_000)
        assertEquals(SpeedDataEstimate.PayloadUpperBound(30_000_000), bound(maximum))
        assertEquals(SpeedDataEstimate.PayloadUpperBound(34_000_003), bound(maximum.copy(reverse = true)))
    }

    @Test fun privateServerRatesNeverFeedTheMeteredEstimate() {
        val internet = record(NetKind.CELLULAR, 100.0, 20.0)
        val privateServer = internet.copy(engine = SpeedEngine.IPERF3, downloadMbps = 2.0, uploadMbps = null)
        val privateUpload = privateServer.copy(downloadMbps = null, uploadMbps = 1.0)
        for (engine in SpeedEngine.entries) {
            for (reverse in listOf(false, true)) {
                val options = Iperf3Options(reverse = reverse)
                fun estimate(history: List<SpeedRecord>) = estimateSpeedTestData(engine, history, NetKind.CELLULAR, options)
                assertEquals(estimate(emptyList()), estimate(listOf(privateServer, privateUpload)))
                assertEquals(estimate(listOf(internet)), estimate(listOf(privateServer, privateUpload, internet)))
            }
        }
    }

    @Test fun missingUploadCountsAsDownloadAndSmallValuesRoundUp() {
        // 40 × 10 + 40 × 10 = 800 Mbit = 100 MB, × 1.2 = 120 MB.
        assertEquals(SpeedDataEstimate.Approximate(120, true), estimateSpeedTestData(SpeedEngine.LIBRESPEED, listOf(record(NetKind.CELLULAR, 40.0)), NetKind.CELLULAR))
        assertEquals(SpeedDataEstimate.Approximate(10, true), estimateSpeedTestData(SpeedEngine.LIBRESPEED, listOf(record(NetKind.CELLULAR, 0.5, 0.1)), NetKind.CELLULAR))
    }

    @Test fun oldRecordsCountAsWifiAndFailedOnesAreSkipped() {
        val history = listOf(record(NetKind.CELLULAR, null), record(null, 80.0, 80.0))
        assertEquals(SpeedDataEstimate.Approximate(200, false), estimateSpeedTestData(SpeedEngine.LIBRESPEED, history, NetKind.CELLULAR))
        // 80 × 10 × 2 = 1600 Mbit = 200 MB, × 1.2 = 240 MB.
        assertEquals(SpeedDataEstimate.Approximate(240, true), estimateSpeedTestData(SpeedEngine.LIBRESPEED, history, NetKind.WIFI))
    }
}
