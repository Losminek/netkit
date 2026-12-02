package cz.netkit.app.lan

import cz.netkit.app.backup.ConfigFile
import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import cz.netkit.shared.lan.MaskInterpretation
import cz.netkit.shared.lan.ToolTargets
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class LanToolPreferences(
    val ping: PingFields = PingFields(),
    val subnetInput: String? = null,
    val ports: String = "22,80,443,445,3389,8080",
    val maskInterpretation: MaskInterpretation = MaskInterpretation.NETMASK,
    /** Zadání 48: shared history and favourite targets of the single-target tools (only on this device). */
    val targets: ToolTargets = ToolTargets(),
)

internal object LanPreferencesSerializer : Serializer<LanToolPreferences> {
    override val defaultValue = LanToolPreferences()
    override suspend fun readFrom(input: InputStream): LanToolPreferences = try {
        Json.decodeFromString(input.bufferedReader().readText())
    } catch (error: SerializationException) {
        throw CorruptionException("Invalid LAN preferences", error)
    }
    override suspend fun writeTo(t: LanToolPreferences, output: OutputStream) {
        output.write(Json.encodeToString(t).encodeToByteArray())
    }
}

internal object LanToolStore {
    val corruptionHandler = ReplaceFileCorruptionHandler { LanPreferencesSerializer.defaultValue }
    private var instance: DataStore<LanToolPreferences>? = null

    @Synchronized fun get(context: Context): DataStore<LanToolPreferences> =
        instance ?: DataStoreFactory.create(
            serializer = LanPreferencesSerializer,
            corruptionHandler = corruptionHandler,
            produceFile = { ConfigFile.LAN.resolve(context) },
        ).also { instance = it }

    /** "Vymazat historii" outside the tools screen (e.g. Settings): favourites stay. */
    suspend fun clearTargetHistory(store: DataStore<LanToolPreferences>) {
        store.updateData { it.copy(targets = it.targets.clearHistory()) }
    }
}
