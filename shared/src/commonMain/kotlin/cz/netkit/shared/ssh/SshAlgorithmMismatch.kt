package cz.netkit.shared.ssh

/*
 * Vlna 6 F5: detail of a failed SSH algorithm negotiation. JSch reports which list had no common entry
 * (`kex`, `server_host_key`, `cipher.c2s`, …), its own proposal and the server's proposal. The server
 * proposal is server-controlled text: only tokens made of algorithm-name characters are kept, each list
 * is capped, and nothing else from the exception (its message) is ever shown or logged.
 * The policy itself ([SshAlgorithms]) is not changed by this code; it only explains the mismatch.
 */

/** Which negotiated list had no common algorithm. */
enum class SshAlgorithmCategory { KEX, HOST_KEY, CIPHER, MAC, COMPRESSION, OTHER }

/** Direction of a per-direction list (cipher, MAC, compression); null for KEX and host key. */
enum class SshAlgorithmDirection { CLIENT_TO_SERVER, SERVER_TO_CLIENT }

data class SshAlgorithmMismatch(
    val category: SshAlgorithmCategory,
    val direction: SshAlgorithmDirection?,
    /** What NetKit permits for this list, in preference order (sanitized). */
    val permitted: List<String>,
    /** What the server offered for this list (sanitized, capped). */
    val serverOffer: List<String>,
    /** Server tokens dropped because they were malformed or over the cap. */
    val serverOmitted: Int = 0,
)

const val SSH_ALGORITHM_LIST_MAX = 40
const val SSH_ALGORITHM_NAME_MAX = 64

private val algorithmName = Regex("[A-Za-z0-9][A-Za-z0-9@._+-]{0,${SSH_ALGORITHM_NAME_MAX - 1}}")

private data class SanitizedList(val names: List<String>, val omitted: Int)

private fun sanitizeAlgorithmList(raw: String?): SanitizedList {
    if (raw.isNullOrEmpty()) return SanitizedList(emptyList(), 0)
    // Bound the work on a hostile proposal before splitting it.
    val tokens = raw.take(SSH_ALGORITHM_LIST_MAX * (SSH_ALGORITHM_NAME_MAX + 1)).split(',')
    val valid = tokens.filter { algorithmName.matches(it) }.distinct()
    val kept = valid.take(SSH_ALGORITHM_LIST_MAX)
    val truncated = if (raw.length > SSH_ALGORITHM_LIST_MAX * (SSH_ALGORITHM_NAME_MAX + 1)) 1 else 0
    return SanitizedList(kept, tokens.count { it.isNotEmpty() } - kept.size + truncated)
}

/**
 * Builds the mismatch detail from JSch's `getAlgorithmName()`, `getJSchProposal()` and
 * `getServerProposal()`. Unknown list names map to [SshAlgorithmCategory.OTHER].
 */
fun sshAlgorithmMismatch(algorithmName: String?, clientProposal: String?, serverProposal: String?): SshAlgorithmMismatch {
    val name = algorithmName.orEmpty()
    val category = when {
        name == "kex" -> SshAlgorithmCategory.KEX
        name == "server_host_key" -> SshAlgorithmCategory.HOST_KEY
        name.startsWith("cipher.") -> SshAlgorithmCategory.CIPHER
        name.startsWith("mac.") -> SshAlgorithmCategory.MAC
        name.startsWith("compression.") -> SshAlgorithmCategory.COMPRESSION
        else -> SshAlgorithmCategory.OTHER
    }
    val direction = when {
        name.endsWith(".c2s") -> SshAlgorithmDirection.CLIENT_TO_SERVER
        name.endsWith(".s2c") -> SshAlgorithmDirection.SERVER_TO_CLIENT
        else -> null
    }
    // JSch may append its internal "ext-info-c"/"kex-strict-c-v00@openssh.com" markers to the KEX list;
    // they are not algorithms the user can act on, so they are not listed as permitted.
    val permitted = sanitizeAlgorithmList(clientProposal).names.filterNot { it.isKexMarker() }
    val server = sanitizeAlgorithmList(serverProposal)
    val serverNames = server.names.filterNot { it.isKexMarker() }
    return SshAlgorithmMismatch(category, direction, permitted, serverNames, server.omitted)
}

private fun String.isKexMarker() = this == "ext-info-c" || this == "ext-info-s" || startsWith("kex-strict-")

/** Labels for [formatSshAlgorithmMismatch]; resolved from Android/iOS resources by the caller. */
data class SshAlgorithmMismatchLabels(
    val title: String,
    val category: (SshAlgorithmCategory) -> String,
    val direction: (SshAlgorithmDirection) -> String,
    val server: String,
    val permitted: String,
    val none: String,
    val omitted: (Int) -> String,
    val policyNote: String,
)

/** Category line, e.g. "Šifra (klient → server)". */
fun sshAlgorithmMismatchHeading(mismatch: SshAlgorithmMismatch, labels: SshAlgorithmMismatchLabels): String =
    labels.category(mismatch.category) + (mismatch.direction?.let { " (" + labels.direction(it) + ")" } ?: "")

/** Plain text for display and the Copy action: category, server offer and the permitted list. */
fun formatSshAlgorithmMismatch(mismatch: SshAlgorithmMismatch, labels: SshAlgorithmMismatchLabels): String = buildString {
    appendLine(labels.title)
    appendLine(sshAlgorithmMismatchHeading(mismatch, labels))
    append(labels.server).append(": ").appendLine(mismatch.serverOffer.joinToString(", ").ifEmpty { labels.none })
    if (mismatch.serverOmitted > 0) appendLine(labels.omitted(mismatch.serverOmitted))
    append(labels.permitted).append(": ").appendLine(mismatch.permitted.joinToString(", ").ifEmpty { labels.none })
    append(labels.policyNote)
}
