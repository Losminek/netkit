package cz.netkit.app.lan

import androidx.datastore.core.DataStoreFactory
import cz.netkit.shared.lan.MaskInterpretation
import cz.netkit.shared.lan.TargetField
import cz.netkit.shared.lan.ToolTargets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class LanToolPreferencesTest {
    @Test fun corruptFilesAreReplacedWithPersistedDefaults() = runTest {
        val directory = Files.createTempDirectory("netkit-lan-corrupt").toFile()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            for ((index, content) in listOf("", "{", """{"ports":"830","unknown":true}""").withIndex()) {
                val file = directory.resolve("lan-tools-$index.json")
                file.writeText(content)
                val store = DataStoreFactory.create(serializer = LanPreferencesSerializer,
                    corruptionHandler = LanToolStore.corruptionHandler, scope = owner) { file }
                assertEquals(LanToolPreferences(), store.data.first())
                file.inputStream().use { assertEquals(LanToolPreferences(), LanPreferencesSerializer.readFrom(it)) }
            }
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun independentEditsSurviveReopeningToolStore() = runTest {
        val directory = Files.createTempDirectory("netkit-lan-tools").toFile()
        val file = directory.resolve("lan-tools.json")
        val expected = LanToolPreferences(PingFields("4", "0,2", "1464", true), "192.0.2.10 0.0.0.0", "830,8291", MaskInterpretation.WILDCARD)
        var owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun open() = DataStoreFactory.create(serializer = LanPreferencesSerializer, scope = owner) { file }
        try {
            val store = open()
            assertEquals(LanToolPreferences(), store.data.first())
            coroutineScope {
                launch { store.updateData { it.copy(ports = expected.ports) } }
                launch { store.updateData { it.copy(subnetInput = expected.subnetInput, maskInterpretation = expected.maskInterpretation) } }
                launch { store.updateData { it.copy(ping = expected.ping) } }
            }
            owner.coroutineContext.job.cancelAndJoin()
            owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            assertEquals(expected, open().data.first())
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    /** Zadání 48: files written before the target history still load; history and favourites survive reopening. */
    @Test fun targetHistoryIsStoredWithTheToolPreferences() = runTest {
        val directory = Files.createTempDirectory("netkit-lan-targets").toFile()
        val file = directory.resolve("lan-tools.json")
        file.writeText("""{"ports":"830"}""")
        var owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun open() = DataStoreFactory.create(serializer = LanPreferencesSerializer, scope = owner) { file }
        try {
            val store = open()
            assertEquals(LanToolPreferences(ports = "830"), store.data.first())
            val targets = (ToolTargets().remember("192.0.2.1").star("198.51.100.2", "Lab") as cz.netkit.shared.lan.FavoriteChange.Updated).targets
            store.updateData { it.copy(targets = targets) }
            owner.coroutineContext.job.cancelAndJoin()
            owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val reopened = open()
            assertEquals(targets, reopened.data.first().targets)
            LanToolStore.clearTargetHistory(reopened)
            assertEquals(LanToolPreferences(ports = "830", targets = targets.copy(recent = emptyList())), reopened.data.first())
            assertEquals(listOf("198.51.100.2"), reopened.data.first().targets.suggestions(TargetField.HOST).map { it.value })
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun recentToolsAreOptionalAndCanBeRestoredWithoutReopeningADetail() = runTest {
        val older = LanPreferencesSerializer.readFrom("""{"ports":"830"}""".byteInputStream())
        assertEquals(emptyList(), older.recentTools)
        val output = java.io.ByteArrayOutputStream()
        LanPreferencesSerializer.writeTo(older, output)
        kotlin.test.assertFalse("recentTools" in output.toString("UTF-8"))
        output.reset()
        LanPreferencesSerializer.writeTo(older.copy(recentTools = listOf("WEB", "future", "WEB", "MDNS")), output)
        val saved = LanPreferencesSerializer.readFrom(output.toByteArray().inputStream())
        val restored = ToolNavigation().withStoredRecent(saved.recentTools)
        assertEquals(ToolNavigation(false, listOf(LanTool.WEB, LanTool.MDNS)), restored)
        val direct = ToolNavigation().open(LanTool.TRACE).withStoredRecent(saved.recentTools)
        assertEquals(ToolNavigation(true, listOf(LanTool.TRACE, LanTool.WEB, LanTool.MDNS)), direct)
    }

    @Test fun singleTargetToolsShareTheHistoryField() {
        assertEquals(listOf(LanTool.PING, LanTool.TCP_PING, LanTool.TRACE, LanTool.PORTS, LanTool.DNS),
            LanTool.entries.filter { it.targetField == TargetField.HOST })
        assertEquals(mapOf(LanTool.RECORDS to TargetField.DNS_NAME, LanTool.WEB to TargetField.URL, LanTool.RDAP to TargetField.RDAP),
            LanTool.entries.filter { it.diagnostic }.associateWith { it.targetField })
        assertEquals(listOf(LanTool.DISCOVERY, LanTool.MDNS, LanTool.SUBNET, LanTool.MAC_VENDOR, LanTool.NEIGHBORS), LanTool.entries.filter { it.targetField == null })
    }
}
