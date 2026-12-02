package cz.netkit.app.settings

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import cz.netkit.shared.settings.APP_SETTINGS_MAX_BYTES
import cz.netkit.shared.settings.AppSettings
import cz.netkit.shared.settings.ThemeMode
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest

class SettingsStoreTest {
    @Test fun corruptOrOversizedFilesFallBackToDefaults() = runTest {
        val directory = Files.createTempDirectory("netkit-settings-corrupt").toFile()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val bad = listOf("", "{", """{"schema":2,"theme":"DARK"}""", """{"schema":1,"theme":"SEPIA"}""",
                """{"schema":1,"pad":"""" + "a".repeat(APP_SETTINGS_MAX_BYTES + 10) + "\"}")
            for ((index, content) in bad.withIndex()) {
                val file = directory.resolve("settings-$index.json")
                file.writeText(content)
                file.inputStream().use { input -> assertFailsWith<CorruptionException> { AppSettingsSerializer.readFrom(input) } }
                val store = DataStoreFactory.create(serializer = AppSettingsSerializer,
                    corruptionHandler = ReplaceFileCorruptionHandler { AppSettings() }, scope = owner) { file }
                assertEquals(AppSettings(), store.data.first())
            }
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test fun changesSurviveReopening() = runTest {
        val directory = Files.createTempDirectory("netkit-settings").toFile()
        val file = directory.resolve("settings.json")
        var owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun open() = DataStoreFactory.create(serializer = AppSettingsSerializer, scope = owner) { file }
        try {
            val store = open()
            assertEquals(AppSettings(), store.data.first())
            store.updateData { it.copy(theme = ThemeMode.DARK, keepScreenOn = false) }
            owner.coroutineContext.job.cancelAndJoin()
            owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            assertEquals(AppSettings(theme = ThemeMode.DARK, keepScreenOn = false), open().data.first())
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }
}
