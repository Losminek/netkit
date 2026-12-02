package cz.netkit.app.backup

import cz.netkit.shared.settings.AppLanguage
import java.nio.file.Files
import kotlin.test.*

class RestoreFilesTest {
    private fun fixture(test: (RestoreFiles) -> Unit) {
        val root = Files.createTempDirectory("config-restore").toFile()
        try { test(RestoreFiles(root.resolve("files"), root.resolve("private"))) } finally { root.deleteRecursively() }
    }

    @Test fun switchIsAllOrNothingAndInterruptedLocaleDeliveryIsRetried() = fixture { store ->
        val changes = mapOf(ConfigFile.SSH to byteArrayOf(1), ConfigFile.WOL to byteArrayOf(2))
        store.stage(changes.mapValues { store.stamp(null) }, changes, AppLanguage.SYSTEM, AppLanguage.CS, setOf("w1"))
        assertTrue(changes.keys.none { store.resolve(it).exists() })
        assertNull(store.wolRevocations())
        assertFailsWith<IllegalStateException> { store.activate({ AppLanguage.SYSTEM }) { error("interrupted") } }
        changes.forEach { (key, bytes) -> assertContentEquals(bytes, store.contents(key)) }
        assertTrue(checkNotNull(store.wolRevocations()).readText().contains("w1"))
        var language = AppLanguage.SYSTEM
        assertEquals(true, store.activate({ language }) { language = it })
        assertEquals(AppLanguage.CS, language)
        assertNull(store.activate({ language }) { fail() })
    }

    @Test fun stalePreviewOrEditBeforeColdStartPreservesEveryStore() = fixture { store ->
        val hash = mapOf(ConfigFile.LAN to store.stamp(null), ConfigFile.WOL to store.stamp(null))
        val changes = hash.mapValues { byteArrayOf(3) }
        store.stage(hash, changes, null, null)
        val path = store.resolve(ConfigFile.LAN)
        path.parentFile!!.mkdirs()
        path.writeBytes(byteArrayOf(7))
        assertEquals(false, store.activate({ null }) { fail() })
        assertNull(store.contents(ConfigFile.WOL))
        assertContentEquals(byteArrayOf(7), store.contents(ConfigFile.LAN))
        assertFailsWith<StaleBackupPreview> { store.stage(hash, changes, null, null) }
    }

    @Test fun subsequentPartialActivationKeepsUnselectedGenerationAndPendingVaultRevocations() = fixture { store ->
        fun apply(changes: Map<ConfigFile, ByteArray>, ids: Set<String>) {
            store.stage(changes.mapValues { store.stamp(store.contents(it.key)) }, changes, null, null, ids)
            assertEquals(true, store.activate({ null }) { fail() })
        }
        apply(mapOf(ConfigFile.WOL to byteArrayOf(1), ConfigFile.SSH to byteArrayOf(2)), setOf("one"))
        val ssh = store.resolve(ConfigFile.SSH)
        apply(mapOf(ConfigFile.WOL to byteArrayOf(3)), setOf("two"))
        assertEquals(ssh, store.resolve(ConfigFile.SSH))
        assertContentEquals(byteArrayOf(2), store.contents(ConfigFile.SSH))
        val revoked = checkNotNull(store.wolRevocations()).readText()
        assertTrue("one" in revoked && "two" in revoked)
    }

    @Test fun damagedMapFallsBackToDefaultPathsSetsItAsideAndReportsOnce() {
        for (damage in listOf("{\"id\":", "{\"id\":\"\",\"locations\":{\"SSH\":\"../../files\"}}", "\u0000\u00ff")) {
            val root = Files.createTempDirectory("config-restore").toFile()
            try {
                val store = RestoreFiles(root.resolve("files"), root.resolve("private"))
                val changes = mapOf(ConfigFile.SSH to byteArrayOf(1))
                store.stage(changes.mapValues { store.stamp(null) }, changes, null, null)
                assertEquals(true, store.activate({ null }) { fail() })
                val map = root.resolve("private/configuration-restore/active.json")
                map.writeText(damage)
                // No exception for any store owner; the default path is used and the map is set aside.
                assertEquals(root.resolve("files/datastore/ssh.json"), store.resolve(ConfigFile.SSH))
                assertFalse(map.exists())
                assertEquals(1, map.parentFile!!.listFiles()!!.count { it.name.startsWith("active.corrupt-") })
                assertTrue(store.recoverDamagedMap())
                assertFalse(store.recoverDamagedMap())
                assertNull(store.wolRevocations())
                // A later restore works on top of the default paths.
                store.stage(changes.mapValues { store.stamp(null) }, changes, null, null)
                assertEquals(true, store.activate({ null }) { fail() })
                assertContentEquals(byteArrayOf(1), store.contents(ConfigFile.SSH))
            } finally { root.deleteRecursively() }
        }
    }
}
