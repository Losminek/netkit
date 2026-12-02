package cz.netkit.app.wifi

import cz.netkit.shared.wifi.AccessPoint
import cz.netkit.shared.wifi.WalkRecorder
import cz.netkit.shared.wifi.WalkStopReason
import cz.netkit.shared.wifi.WifiAnalyzerState
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.wifi.WifiExportFormat
import cz.netkit.shared.wifi.WifiSecurity
import cz.netkit.shared.wifi.scanExportText
import cz.netkit.shared.wifi.walkExportText
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Codex revize kolo 1: the export flow both ViewModels delegate to — `prepareScanExport` =
 * `ExportSession.prepare(scanExportText(state, …))`, `prepareWalkExport` =
 * `prepare(walkExportText(log, …))`, `save*Export(uri)` = `ExportSession.save(uri)`.
 */
class ExportSessionTest {
    private class FakeStore(var fail: Boolean = false) {
        val written = mutableMapOf<String, String>()
        suspend fun write(document: String, text: String): Boolean { if (fail) return false; written[document] = text; return true }
    }

    private fun ap(ssid: String) = AccessPoint(ssid, "02:00:00:00:38:01", -50, 2412, channel = 1, band = WifiBand.GHZ_2_4,
        widthMhz = 20, security = WifiSecurity.WPA2, standard = "ax", ageMs = 0, locallyAdministered = true)

    @Test fun scanExportWritesTheSnapshotTakenWhenThePickerOpened() = runTest {
        val store = FakeStore()
        val session = ExportSession(store::write)
        var state = WifiAnalyzerState(accessPoints = listOf(ap("Before")), lastUpdatedElapsedMs = 900)
        assertTrue(session.prepare(scanExportText(state, WifiExportFormat.CSV, 1_000, 1_000)))
        state = state.copy(accessPoints = listOf(ap("After"))) // a new scan arrives while the picker is open
        session.save("content://doc/1")
        val text = store.written.getValue("content://doc/1")
        assertTrue("\"Before\"" in text && "After" !in text)
        assertEquals(ExportNotice.SAVED, session.notice.value)
        // The prepared text is consumed: a second picker result without prepare fails, writes nothing.
        session.save("content://doc/2")
        assertEquals(ExportNotice.FAILED, session.notice.value)
        assertFalse("content://doc/2" in store.written)
        assertEquals("After", state.accessPoints.single().ssid)
    }

    @Test fun emptyDatasetDoesNotOpenThePicker() = runTest {
        val session = ExportSession(FakeStore()::write)
        assertNull(scanExportText(WifiAnalyzerState(), WifiExportFormat.JSON, 0, 0))
        assertFalse(session.prepare(scanExportText(WifiAnalyzerState(), WifiExportFormat.JSON, 0, 0)))
        assertNull(session.notice.value)
    }

    @Test fun cancelledPickerWritesNothingAndShowsNoNotice() = runTest {
        val store = FakeStore()
        val session = ExportSession(store::write)
        session.prepare("x")
        session.save(null)
        assertTrue(store.written.isEmpty())
        assertNull(session.notice.value)
        // …and the cancelled text is not reused by a later result.
        session.save("content://doc/late")
        assertEquals(ExportNotice.FAILED, session.notice.value)
    }

    @Test fun writeFailureAndLaunchFailureReportFailedAndPrepareClearsTheOldNotice() = runTest {
        val store = FakeStore(fail = true)
        val session = ExportSession(store::write)
        session.prepare("x")
        session.save("content://doc/1")
        assertEquals(ExportNotice.FAILED, session.notice.value)
        store.fail = false
        assertTrue(session.prepare("y"))
        assertNull(session.notice.value)
        session.launchFailed()
        assertEquals(ExportNotice.FAILED, session.notice.value)
        session.save("content://doc/2") // launch failed: nothing prepared any more
        assertTrue(store.written.isEmpty())
        session.dismiss()
        assertNull(session.notice.value)
    }

    @Test fun walkExportOnlyAfterStop() = runTest {
        val store = FakeStore()
        val session = ExportSession(store::write)
        val recorder = WalkRecorder()
        recorder.start(0, 0)
        recorder.sample(0, -55, "02:00:00:00:38:0a", 36, 866, 780)
        assertFalse(session.prepare(walkExportText(recorder.snapshot(500), WifiExportFormat.CSV)), "still recording")
        recorder.stop(1_000, WalkStopReason.USER)
        assertTrue(session.prepare(walkExportText(recorder.snapshot(1_000), WifiExportFormat.JSON)))
        session.save("content://walk")
        assertTrue("\"netkit-wifi-walk\"" in store.written.getValue("content://walk"))
        assertEquals(ExportNotice.SAVED, session.notice.value)
        session.clear()
        assertNull(session.notice.value)
    }
}
