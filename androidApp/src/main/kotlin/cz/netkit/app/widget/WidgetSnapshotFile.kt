package cz.netkit.app.widget

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One small widget snapshot file (zadání 55, S3): app-private `noBackupFilesDir` (outside backups,
 * `allowBackup=false`), atomic replace (temp file + move), serialized by a mutex. [decode] is strict: an unreadable,
 * oversize or foreign file counts as no data. [data] is the last read or written value for the widget composition.
 */
internal class WidgetSnapshotFile<T : Any>(
    private val file: File,
    private val maxBytes: Int,
    private val encode: (T) -> String,
    private val decode: (String) -> T?,
) {
    private val mutex = Mutex()
    private val state = MutableStateFlow<T?>(null)
    private var loaded = false
    val data: StateFlow<T?> = state.asStateFlow()

    suspend fun read(): T? = withContext(Dispatchers.IO) { mutex.withLock { readLocked() } }

    /** Replaces the snapshot by [transform] of the current one; null deletes the file. */
    suspend fun update(transform: (T?) -> T?): T? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val next = transform(readLocked())
            if (next == null) file.delete() else write(next)
            state.value = next
            next
        }
    }

    private fun readLocked(): T? {
        if (loaded) return state.value
        val value = try {
            if (!file.exists() || file.length() > maxBytes) null else decode(file.readText(Charsets.UTF_8))
        } catch (_: IOException) { null }
        loaded = true
        state.value = value
        return value
    }

    private fun write(value: T) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(encode(value), Charsets.UTF_8)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
