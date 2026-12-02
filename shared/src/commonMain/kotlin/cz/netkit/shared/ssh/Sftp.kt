package cz.netkit.shared.ssh

/*
 * SFTP browser rules (zadání 42 §2.3). Names come from the server and are untrusted: a name is used to
 * build a path only when it is a single path element. Moving up or into a symlink is never computed
 * on the phone: the request path (which may contain `..`) is always resolved by the server
 * (`realpath`), and only the server's answer becomes the current directory.
 */

/** Largest file the browser downloads or uploads (2 GiB). */
const val SFTP_MAX_FILE_BYTES: Long = 2L * 1024 * 1024 * 1024

/** Directory listings stop after this many entries (memory bound); the UI says the list is cut. */
const val SFTP_MAX_ENTRIES = 5000

/** Longest accepted name (bytes of a typical POSIX NAME_MAX, counted in chars here). */
const val SFTP_MAX_NAME = 255

enum class SftpEntryKind { DIRECTORY, FILE, LINK, OTHER }

/** One listing row; [name] is the raw server name, already checked by [isValidSftpName]. */
data class SftpEntry(val name: String, val kind: SftpEntryKind, val size: Long, val modifiedEpochSeconds: Long)

/** Why an SFTP operation failed; the UI maps each to a fixed text, never to a server message. */
enum class SftpFailure { NOT_FOUND, PERMISSION, EXISTS, FAILURE, TOO_LARGE, INVALID_NAME, CONNECTION, UNSUPPORTED, CANCELLED }

/** SFTP v3 status codes (draft-ietf-secsh-filexfer-02 §7) to [SftpFailure]. */
fun sftpFailureForStatus(status: Int): SftpFailure = when (status) {
    2 -> SftpFailure.NOT_FOUND          // SSH_FX_NO_SUCH_FILE
    3 -> SftpFailure.PERMISSION         // SSH_FX_PERMISSION_DENIED
    6, 7 -> SftpFailure.CONNECTION      // SSH_FX_NO_CONNECTION, SSH_FX_CONNECTION_LOST
    8 -> SftpFailure.UNSUPPORTED        // SSH_FX_OP_UNSUPPORTED
    else -> SftpFailure.FAILURE         // SSH_FX_FAILURE (e.g. rmdir of a non-empty directory), EOF, bad message
}

/** A single path element: not empty, not `.`/`..`, no `/`, NUL or other control characters. */
fun isValidSftpName(name: String): Boolean =
    name.length in 1..SFTP_MAX_NAME && name != "." && name != ".." && name.none { it == '/' || it.code < 0x20 || it.code == 0x7f }

/** [directory] is a server-resolved absolute path; [name] must pass [isValidSftpName]. */
fun sftpChild(directory: String, name: String): String {
    require(directory.startsWith("/")) { "not absolute" }
    require(isValidSftpName(name)) { "invalid name" }
    return if (directory.endsWith("/")) directory + name else "$directory/$name"
}

/** Request path for "up"; it contains `..` and must only ever be passed to the server's `realpath`. */
fun sftpParentRequest(directory: String): String {
    require(directory.startsWith("/")) { "not absolute" }
    return if (directory.endsWith("/")) "$directory.." else "$directory/.."
}

/** Server names may carry control or bidi characters that disguise the real name on screen. */
fun displaySftpName(name: String): String = buildString {
    for (char in name.take(SFTP_MAX_NAME)) append(
        if (char.code < 0x20 || char.code == 0x7f || char.code in 0x80..0x9f || char.code in 0x202a..0x202e ||
            char.code in 0x2066..0x2069 || char.code == 0x200e || char.code == 0x200f) '?' else char)
}

/** Directories first, then by name ignoring case, then by exact name (stable for case-only differences). */
fun sortSftpEntries(entries: List<SftpEntry>): List<SftpEntry> =
    entries.sortedWith(compareBy<SftpEntry> { if (it.kind == SftpEntryKind.DIRECTORY) 0 else 1 }
        .thenBy { it.name.lowercase() }.thenBy { it.name })

/** A size from the server or the document provider: unknown (null/negative) passes, limit is enforced while copying. */
fun sftpSizeAllowed(size: Long?): Boolean = size == null || size < 0 || size <= SFTP_MAX_FILE_BYTES

/** Progress 0..1 or null when the total is unknown. */
fun sftpProgress(done: Long, total: Long?): Float? =
    if (total == null || total <= 0) null else (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
