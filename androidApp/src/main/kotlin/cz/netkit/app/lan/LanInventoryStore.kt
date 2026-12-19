package cz.netkit.app.lan

import cz.netkit.app.ssh.readBytesBounded
import cz.netkit.shared.lan.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

private class InvalidInventoryFile(cause: Throwable) : java.io.IOException(cause)

/** Read/modify/publish is one transaction, including recovery's second check of the original. */
internal class LanInventoryStore(resolve: () -> File) {
    constructor(file: File) : this({ file })
    private val file by lazy(resolve)
    private fun syncDirectory() = java.nio.channels.FileChannel.open(file.absoluteFile.parentFile!!.toPath(),
        java.nio.file.StandardOpenOption.READ).use { it.force(true) }

    fun read(): LanInventory = synchronized(lock) {
        if (Files.notExists(file.toPath())) LanInventory.empty
        else try {
            file.inputStream().use { decodeInventory(it.readBytesBounded(INVENTORY_BYTES)) }
        } catch (error: IllegalArgumentException) { throw InvalidInventoryFile(error) }
        catch (error: java.nio.charset.CharacterCodingException) { throw InvalidInventoryFile(error) }
    }

    fun update(change: (LanInventory) -> LanInventory): LanInventory = synchronized(lock) {
        val before = read()
        val after = change(before)
        if (after != before) {
            val bytes = encodeInventory(after)
            val dir = file.absoluteFile.parentFile!!
            check(dir.isDirectory || dir.mkdirs())
            val temporary = File.createTempFile("inventory-", ".tmp", dir)
            try {
                FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                syncDirectory()
            } finally { temporary.delete() }
        }
        after
    }

    fun recover(): LanInventory = synchronized(lock) {
        try { return read() }
        catch (_: InvalidInventoryFile) { /* Only a verified invalid file may be archived. */ }
        Files.move(file.toPath(), file.resolveSibling("lan-inventory-archive-${UUID.randomUUID()}.json").toPath(),
            StandardCopyOption.ATOMIC_MOVE)
        syncDirectory()
        LanInventory.empty
    }

    private companion object { val lock = Any() }
}
