package cz.netkit.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import cz.netkit.shared.ssh.SFTP_MAX_ENTRIES
import cz.netkit.shared.ssh.SFTP_MAX_FILE_BYTES
import cz.netkit.shared.ssh.SftpEntry
import cz.netkit.shared.ssh.SftpEntryKind
import cz.netkit.shared.ssh.SftpFailure
import cz.netkit.shared.ssh.isValidSftpName
import cz.netkit.shared.ssh.sftpChild
import cz.netkit.shared.ssh.sftpFailureForStatus
import cz.netkit.shared.ssh.sftpParentRequest
import cz.netkit.shared.ssh.sortSftpEntries
import java.io.InputStream
import java.io.OutputStream

/** A failed SFTP operation with a fixed reason; the server's message text is never shown or logged. */
class SftpOperationException(val reason: SftpFailure, cause: Throwable? = null) : Exception(reason.name, cause)

/** One listing: server-resolved [path], entries with valid single-element names, [truncated] past the limit. */
data class SftpListing(val path: String, val entries: List<SftpEntry>, val truncated: Boolean, val hidden: Int)

/**
 * Blocking wrapper over one [ChannelSftp] (zadání 42). Not thread-safe: callers serialize calls and run
 * them off the main thread. Rules:
 * - every directory the browser shows is the server's `realpath` answer; `..` is only ever sent to
 *   `realpath` ([parent]), never joined into a path used for an operation;
 * - names from the server are used only when [isValidSftpName] (no `/`, `.`, `..`, control chars);
 * - JSch expands `*` and `?` in most path arguments, so those paths are escaped ([glob]) — otherwise
 *   deleting a file named `*` would delete every file of the directory;
 * - transfers stop at [SFTP_MAX_FILE_BYTES] even when the announced size was smaller or unknown.
 */
class SftpClient(private val channel: ChannelSftp, private val release: (ChannelSftp) -> Unit = { it.disconnect() }) {
    val connected: Boolean get() = channel.isConnected && !channel.isClosed

    fun home(): String = call { channel.realpath(".") }
    fun resolve(path: String): String = call { channel.realpath(path) }
    fun parent(directory: String): String = resolve(sftpParentRequest(directory))

    fun list(directory: String): SftpListing = call {
        val entries = ArrayList<SftpEntry>()
        var truncated = false; var hidden = 0
        channel.ls(glob(directory)) { entry ->
            val name = entry.filename
            if (name == "." || name == "..") return@ls ChannelSftp.LsEntrySelector.CONTINUE
            if (!isValidSftpName(name)) { hidden++; return@ls ChannelSftp.LsEntrySelector.CONTINUE }
            if (entries.size >= SFTP_MAX_ENTRIES) { truncated = true; return@ls ChannelSftp.LsEntrySelector.BREAK }
            entries += entry(name, entry.attrs)
            ChannelSftp.LsEntrySelector.CONTINUE
        }
        SftpListing(directory, sortSftpEntries(entries), truncated, hidden)
    }

    /** Follows a link (server side) and says what it points to; the target path itself comes from `realpath`. */
    fun follow(directory: String, name: String): Pair<String, SftpEntryKind> = call {
        val resolved = channel.realpath(sftpChild(directory, name))
        val attrs = channel.stat(glob(resolved))
        resolved to kind(attrs)
    }

    fun stat(path: String): SftpATTRS = call { channel.stat(glob(path)) }

    /** Copies [path] to [output]; [onProgress] gets bytes done; [cancelled] is checked between chunks. */
    fun download(path: String, output: OutputStream, onProgress: (Long) -> Unit, cancelled: () -> Boolean): Long = call {
        val attrs = channel.stat(glob(path))
        if (!attrs.isReg) throw SftpOperationException(SftpFailure.FAILURE)
        if (attrs.size > SFTP_MAX_FILE_BYTES) throw SftpOperationException(SftpFailure.TOO_LARGE)
        channel.get(glob(path)).use { input -> copy(input, output, onProgress, cancelled) }
    }

    /**
     * Uploads [input] as a new file [name] in [directory]; never overwrites. The data goes to a random
     * temporary name in the same directory first (`.netkit-upload-<random>.part`, only ever created and
     * removed by us), then [publish] gives it the final name without replacing anything. A check-then-write
     * on the final name would race with a file or symlink created meanwhile (TOCTOU). A cancelled or
     * failed upload removes only the temporary file; an existing target is never touched.
     */
    fun upload(directory: String, name: String, input: InputStream, onProgress: (Long) -> Unit, cancelled: () -> Boolean): Long {
        if (!isValidSftpName(name)) throw SftpOperationException(SftpFailure.INVALID_NAME)
        val target = sftpChild(directory, name)
        call { if (exists(target)) throw SftpOperationException(SftpFailure.EXISTS) }
        val temp = sftpChild(directory, temporaryName())
        call { if (exists(temp)) throw SftpOperationException(SftpFailure.FAILURE) }
        try {
            val total = call { channel.put(glob(temp), ChannelSftp.OVERWRITE).use { output -> copy(input, output, onProgress, cancelled) } }
            call { publish(temp, target) } // the finally block removes temp when it still exists
            return total
        } finally {
            // Only our own random temporary name is removed, never the target (gone after a rename).
            if (connected) try { channel.rm(glob(temp)) } catch (_: Exception) { }
        }
    }

    /**
     * Gives [temp] the name [target] without ever replacing an existing [target]:
     * - `hardlink@openssh.com` (link(2) fails with EEXIST); the caller removes the old name;
     * - otherwise plain SSH_FXP_RENAME, which SFTP v3 defines as failing on an existing target —
     *   but only when the server does not offer `posix-rename@openssh.com`, because JSch then sends
     *   that overwriting extension instead of RENAME. Such a server without hardlink is refused.
     * Returns true when [temp] still exists (hardlink) and the caller removes it.
     */
    internal fun publish(temp: String, target: String): Boolean {
        val hardlink = channel.getExtension(HARDLINK) == "1"
        val posixRename = channel.getExtension(POSIX_RENAME) == "1"
        try {
            return when {
                hardlink -> { channel.hardlink(glob(temp), glob(target)); true }
                !posixRename -> { channel.rename(glob(temp), glob(target)); false }
                else -> throw SftpOperationException(SftpFailure.UNSUPPORTED)
            }
        } catch (e: SftpException) {
            if (exists(target)) throw SftpOperationException(SftpFailure.EXISTS, e)
            throw e
        }
    }

    /**
     * Renames one entry; never replaces an existing name (review round 1). Files and links go through
     * [publish]: hardlink + removal of the old name, plain RENAME on a server without posix-rename, else
     * refused as UNSUPPORTED — JSch would send the overwriting posix-rename. (OpenSSH `link(2)` on a
     * symlink links the link itself.) A directory cannot be hard-linked: it is renamed after a check; on a
     * server with posix-rename, rename(2) of a directory can replace only an *empty* directory created
     * in that window (never a file or a non-empty directory) — the documented residual case.
     */
    fun rename(directory: String, from: String, to: String) = call {
        if (!isValidSftpName(to)) throw SftpOperationException(SftpFailure.INVALID_NAME)
        val source = sftpChild(directory, from)
        val target = sftpChild(directory, to)
        if (exists(target)) throw SftpOperationException(SftpFailure.EXISTS)
        if (!channel.lstat(glob(source)).isDir) {
            if (publish(source, target)) channel.rm(glob(source))
        } else {
            try { channel.rename(glob(source), glob(target)) }
            catch (e: SftpException) { if (exists(target)) throw SftpOperationException(SftpFailure.EXISTS, e); throw e }
        }
    }

    /** Deletes one file or link (the link itself, never its target) or one empty directory. */
    fun delete(directory: String, entry: SftpEntry) = call {
        val path = sftpChild(directory, entry.name)
        if (entry.kind == SftpEntryKind.DIRECTORY) channel.rmdir(glob(path)) else channel.rm(glob(path))
    }

    fun mkdir(directory: String, name: String) = call {
        if (!isValidSftpName(name)) throw SftpOperationException(SftpFailure.INVALID_NAME)
        channel.mkdir(sftpChild(directory, name)) // mkdir does not glob: raw path
    }

    /** Closes the channel through its owner (JschConnection.releaseSftp unregisters it). Safe from any thread. */
    fun close() { release(channel) }

    private fun exists(path: String): Boolean = try { channel.lstat(glob(path)); true }
        catch (e: SftpException) { if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) false else throw e }

    private fun copy(input: InputStream, output: OutputStream, onProgress: (Long) -> Unit, cancelled: () -> Boolean): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            if (cancelled()) throw SftpOperationException(SftpFailure.CANCELLED)
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > SFTP_MAX_FILE_BYTES) throw SftpOperationException(SftpFailure.TOO_LARGE)
            output.write(buffer, 0, count)
            onProgress(total)
        }
        output.flush()
        return total
    }

    private inline fun <T> call(block: () -> T): T = try { block() }
        catch (e: SftpOperationException) { throw e }
        catch (e: SftpException) { throw SftpOperationException(if (e.id == 4 && !connected) SftpFailure.CONNECTION else sftpFailureForStatus(e.id), e) }
        catch (e: java.io.IOException) { throw SftpOperationException(SftpFailure.CONNECTION, e) }

    private fun temporaryName(): String {
        val bytes = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        return ".netkit-upload-" + bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) } + ".part"
    }

    companion object {
        const val HARDLINK = "hardlink@openssh.com"
        const val POSIX_RENAME = "posix-rename@openssh.com"

        /** Escapes JSch's glob characters (`\`, `*`, `?`) for methods that expand patterns. */
        fun glob(path: String): String = buildString(path.length) {
            for (char in path) { if (char == '\\' || char == '*' || char == '?') append('\\'); append(char) }
        }

        fun kind(attrs: SftpATTRS): SftpEntryKind = when {
            attrs.isLink -> SftpEntryKind.LINK
            attrs.isDir -> SftpEntryKind.DIRECTORY
            attrs.isReg -> SftpEntryKind.FILE
            else -> SftpEntryKind.OTHER
        }

        fun entry(name: String, attrs: SftpATTRS) = SftpEntry(name, kind(attrs), attrs.size.coerceAtLeast(0), attrs.mTime.toLong() and 0xffffffffL)
    }
}
