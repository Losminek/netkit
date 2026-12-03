package cz.netkit.app.backup

import cz.netkit.app.lan.*
import cz.netkit.app.settings.AppSettingsSerializer
import cz.netkit.app.ssh.SshDataSerializer
import cz.netkit.app.wol.DeviceEnvelope
import cz.netkit.app.wol.DeviceSerializer
import cz.netkit.shared.backup.*
import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.*
import cz.netkit.shared.speed.*
import cz.netkit.shared.ssh.*
import cz.netkit.shared.wol.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class BackupRepositoryTest {
    @Test fun transferUsesRealStoreCodecsAndPreservesLocalOnlyData() = runBlocking {
        val root = Files.createTempDirectory("config-transfer").toFile()
        try {
            val source = RestoreFiles(root.resolve("source"), root.resolve("source-private"))
            val target = RestoreFiles(root.resolve("target"), root.resolve("target-private"))
            fun path(files: RestoreFiles, key: ConfigFile) = files.resolve(key).also { it.parentFile!!.mkdirs() }
            val profile = SshProfile("p1", "Lab", "192.0.2.3", username = "operator", secretRef = "source-ref", group = "Rack")
            path(source, ConfigFile.SSH).outputStream().use { SshDataSerializer.writeTo(SshData(profiles = listOf(profile)), it) }
            val device = WolDevice("w1", "Lab", "02:00:00:00:00:01", TargetMode.LIMITED_BROADCAST, createdAt = 1, updatedAt = 1,
                secureOnRequired = true)
            path(source, ConfigFile.WOL).outputStream().use { DeviceSerializer.writeTo(DeviceEnvelope(2, listOf(device)), it) }
            val favorite = FavoriteTarget("192.0.2.4", "Lab")
            path(source, ConfigFile.LAN).outputStream().use { LanPreferencesSerializer.writeTo(
                LanToolPreferences(targets = ToolTargets(listOf("source-history.example.org"), listOf(favorite))), it) }
            path(source, ConfigFile.SPEED).writeText(SpeedStoreCodec.encode(SpeedStoreData(customUrl = "https://example.org/",
                iperfHost = "192.0.2.5", iperfPort = 5202)))
            path(source, ConfigFile.SETTINGS).outputStream().use { AppSettingsSerializer.writeTo(
                AppSettings(theme = ThemeMode.DARK, colorScheme = AppColorScheme.OCEAN, pureBlack = true), it) }

            val record = SpeedRecord(1, SpeedEngine.LIBRESPEED, "local-history")
            path(target, ConfigFile.SPEED).writeText(SpeedStoreCodec.encode(SpeedStoreData(ndt7ConsentMs = 42, records = listOf(record))))
            val localHistory = listOf("destination-history.example.org")
            path(target, ConfigFile.LAN).outputStream().use { LanPreferencesSerializer.writeTo(
                LanToolPreferences(targets = ToolTargets(recent = localHistory)), it) }
            path(target, ConfigFile.SSH).outputStream().use { SshDataSerializer.writeTo(SshData(profiles = listOf(profile.copy(
                id = "target-id", host = "192.0.2.9", secretRef = "target-ref"))), it) }
            val plain = BackupRepository(source) { AppLanguage.EN }.snapshot().export()
            for (excluded in listOf("source-ref", "source-history", "ndt7ConsentMs", "records")) assertFalse(excluded in plain.decodeToString())
            var language = AppLanguage.CS
            val repo = BackupRepository(target) { language }
            val before = repo.snapshot()
            val plan = repo.plan(before, repo.validate(plain), BackupSection.entries.toSet())
            repo.stage(before, plan)
            assertEquals(before.state, repo.snapshot().state)
            val detached = mutableSetOf<String>()
            assertEquals(true, target.activate({ language }, { detached += it }) { language = it })
            val after = repo.snapshot()
            assertEquals(plan.state, after.state)
            assertEquals(setOf("target-ref"), detached)
            assertNull(after.state.ssh.profiles.single().secretRef)
            assertEquals(localHistory, after.lan.targets.recent)
            assertEquals(listOf(record), after.speed.records)
            assertEquals(42L, after.speed.ndt7ConsentMs)
            assertEquals(listOf(device), after.state.devices)
            assertEquals(AppLanguage.EN, language)
            // Colour scheme and Čistě černá (zadání 55 §3) reach the settings file of the target.
            assertEquals(AppSettings(theme = ThemeMode.DARK, colorScheme = AppColorScheme.OCEAN, pureBlack = true), after.appSettings)
        } finally { root.deleteRecursively() }
        Unit
    }
}
