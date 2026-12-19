package cz.netkit.app.backup

import cz.netkit.app.lan.*
import cz.netkit.shared.backup.*
import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.AppLanguage
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class InventoryRestoreTest {
    @Test fun selectedSectionSurvivesActivationAndRequiresManualBindingOnOtherPhone() = runBlocking {
        val dir = Files.createTempDirectory("inventory-transfer").toFile()
        try {
            val source = RestoreFiles(dir.resolve("a"), dir.resolve("ap"))
            val target = RestoreFiles(dir.resolve("b"), dir.resolve("bp"))
            val repo = BackupRepository(source) { AppLanguage.SYSTEM }
            val restore = BackupRepository(target) { AppLanguage.SYSTEM }
            val row = InventoryDevice(UUID.randomUUID().toString(), "192.0.2.7", 1, 2, note = "Local label")
            val network = InventoryNetwork(UUID.randomUUID().toString(), "Lab", 2, listOf(row))
            val key = "a".repeat(64)
            val store = LanInventoryStore(source.resolve(ConfigFile.INVENTORY))
            val data = store.update { LanInventory(1, listOf(network), mapOf(network.id to InventoryBinding(key, true, false))) }
            val sourceSnapshot = repo.snapshot()
            assertNull(repo.validate(sourceSnapshot.export(false)).file.inventory)
            val plain = sourceSnapshot.export(true)
            assertFalse(key in plain.decodeToString())
            val incoming = restore.validate(BackupCrypto.open(BackupCrypto.seal(plain, "fixture".toCharArray()), "fixture".toCharArray()))
            val before = restore.snapshot()
            val plan = restore.plan(before, incoming, setOf(BackupSection.INVENTORY))
            restore.stage(before, plan)
            assertTrue(restore.snapshot().state.inventory.networks.isEmpty())
            assertEquals(true, target.activate({ AppLanguage.SYSTEM }) {})
            assertEquals(data.copy(bindings = emptyMap()), restore.snapshot().state.inventory)
            assertNull(restore.snapshot().state.inventory.bound(key))
            val rebind = LanInventoryController(LanInventoryStore(target.resolve(ConfigFile.INVENTORY)),
                kotlinx.coroutines.Dispatchers.Unconfined)
            rebind.enable(key, "Lab", network.id)
            assertEquals(data.copy(bindings = mapOf(network.id to InventoryBinding(key, true, true))), restore.snapshot().state.inventory)
            // Excluding the section never even opens a damaged local inventory.
            source.resolve(ConfigFile.INVENTORY).writeText("{")
            assertEquals(sourceSnapshot.export(false).toList(), repo.snapshot(false).export(false).toList())
            assertFailsWith<InventoryBackupUnavailable> { repo.snapshot(true) }
        } finally { dir.deleteRecursively() }
        Unit
    }
}
