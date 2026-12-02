package cz.netkit.app.settings

import cz.netkit.app.backup.ConfigFile
import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import cz.netkit.app.ssh.readBytesBounded
import cz.netkit.shared.settings.APP_SETTINGS_MAX_BYTES
import cz.netkit.shared.settings.AppSettings
import cz.netkit.shared.settings.AppSettingsCodec
import cz.netkit.shared.settings.AppSettingsCorrupt
import java.io.InputStream
import java.io.OutputStream

/** Bounded strict JSON (shared [AppSettingsCodec]); anything unreadable is a DataStore corruption. */
internal object AppSettingsSerializer : Serializer<AppSettings> {
    override val defaultValue = AppSettings()
    override suspend fun readFrom(input: InputStream): AppSettings {
        return try {
            AppSettingsCodec.decode(input.readBytesBounded(APP_SETTINGS_MAX_BYTES).decodeToString())
        } catch (error: IllegalArgumentException) {
            throw CorruptionException("Settings file too large", error)
        } catch (error: AppSettingsCorrupt) {
            throw CorruptionException("Invalid settings", error)
        }
    }
    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        output.write(AppSettingsCodec.encode(t).encodeToByteArray())
    }
}

/**
 * The one DataStore of `filesDir/datastore/settings.json` (zadání 46 §3). App-private like every
 * other app file and outside any backup (`allowBackup=false`). A corrupt file is replaced by defaults.
 */
internal object SettingsStore {
    private var instance: DataStore<AppSettings>? = null

    @Synchronized fun get(context: Context): DataStore<AppSettings> =
        instance ?: DataStoreFactory.create(
            serializer = AppSettingsSerializer,
            corruptionHandler = ReplaceFileCorruptionHandler { AppSettingsSerializer.defaultValue },
            produceFile = { ConfigFile.SETTINGS.resolve(context) },
        ).also { instance = it }
}
