package cz.netkit.shared.ssh

import kotlinx.serialization.Serializable

const val SSH_MAX_LOCAL_FORWARDS = 8
const val SSH_MAX_JUMP_HOPS = 3
/** Unprivileged ports only: Android apps cannot bind below 1024 and the listener is local anyway. */
val SSH_FORWARD_LOCAL_PORTS = 1024..65535

/** `-L 127.0.0.1:localPort:host:port`. [host] is resolved by the SSH server, as OpenSSH does. */
@Serializable
data class SshLocalForward(val localPort: Int, val host: String, val port: Int) {
    fun valid(): Boolean = localPort in SSH_FORWARD_LOCAL_PORTS && port in 1..65535 && validForwardHost(host)
    /** `host:port` with brackets for IPv6 literals. */
    val target: String get() = (if (':' in host) "[$host]" else host) + ":$port"
}

internal fun validForwardHost(host: String): Boolean = host.isNotBlank() && host.length <= 253 &&
    host.none { it.isWhitespace() || it.code < 32 || it.code in 127..159 || it in "/\\@?#[]" }

/** Distinct local ports across all rules, including the dynamic SOCKS listener. */
fun validSshForwards(local: List<SshLocalForward>, dynamicPort: Int?): Boolean {
    if (local.size > SSH_MAX_LOCAL_FORWARDS || local.any { !it.valid() }) return false
    if (dynamicPort != null && dynamicPort !in SSH_FORWARD_LOCAL_PORTS) return false
    val ports = local.map { it.localPort } + listOfNotNull(dynamicPort)
    return ports.distinct().size == ports.size
}

enum class SshForwardKind { LOCAL, DYNAMIC }
enum class SshForwardState { ACTIVE, PORT_IN_USE, FAILED }

/** Runtime state of one listener of an open session (never persisted). */
data class SshForwardStatus(val kind: SshForwardKind, val localPort: Int, val target: String?, val state: SshForwardState,
    /** `-D` with authentication: the per-session login to show/copy; null for `-L` or no-auth SOCKS. */
    val credentials: SshSocksCredentials? = null) {
    /** What the user pastes into another app; always loopback. */
    val localAddress: String get() = "127.0.0.1:$localPort"
}

sealed interface SshJumpResolution {
    /** Jump hosts in connection order (first hop first); the target is not included. */
    data class Chain(val hops: List<SshProfile>) : SshJumpResolution
    data class Missing(val profileId: String) : SshJumpResolution
    data object Cycle : SshJumpResolution
    data object TooLong : SshJumpResolution
}

/** Follows jump references from [target]; at most [SSH_MAX_JUMP_HOPS] jump hosts, cycles and dangling ids fail closed. */
fun resolveSshJumpChain(profiles: List<SshProfile>, target: SshProfile): SshJumpResolution {
    val byId = profiles.associateBy { it.id }
    val visited = mutableSetOf(target.id)
    val hops = ArrayDeque<SshProfile>()
    var next = target.jumpProfileId
    while (next != null) {
        if (!visited.add(next)) return SshJumpResolution.Cycle
        val hop = byId[next] ?: return SshJumpResolution.Missing(next)
        if (hops.size == SSH_MAX_JUMP_HOPS) return SshJumpResolution.TooLong
        hops.addFirst(hop)
        next = hop.jumpProfileId
    }
    return SshJumpResolution.Chain(hops.toList())
}

/** Profiles that [profile] may use as its jump host without creating a cycle or an over-long chain. */
fun SshData.jumpCandidates(profile: SshProfile): List<SshProfile> = profiles.filter { candidate ->
    // The target id is visited first, so a chain leading back to the edited profile is a cycle.
    candidate.id != profile.id &&
        resolveSshJumpChain(profiles, profile.copy(jumpProfileId = candidate.id)) is SshJumpResolution.Chain
}
