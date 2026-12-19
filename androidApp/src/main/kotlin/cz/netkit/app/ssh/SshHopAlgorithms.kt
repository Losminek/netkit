package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SshAlgorithmCategory
import cz.netkit.shared.ssh.SshAlgorithmMismatch
import cz.netkit.shared.ssh.SshAlgorithms
import cz.netkit.shared.ssh.SshProfile

private val extensions = mapOf(
    SshAlgorithmCategory.KEX to listOf("diffie-hellman-group14-sha1", "diffie-hellman-group-exchange-sha1"),
    SshAlgorithmCategory.HOST_KEY to listOf("ssh-rsa"),
    SshAlgorithmCategory.CIPHER to listOf("aes128-cbc", "aes256-cbc"),
    SshAlgorithmCategory.MAC to listOf("hmac-sha1"),
)

internal fun SshAlgorithmMismatch.legacyCouldHelp(): Boolean =
    extensions[category].orEmpty().any { it in serverOffer && it !in permitted }

internal fun hopAlgorithmConfig(hop: SshProfile, savedHostAlgorithm: String?): Map<String, String> {
    fun proposal(strict: List<String>, category: SshAlgorithmCategory) =
        (if (hop.legacyAlgorithms) strict + extensions.getValue(category) else strict).joinToString(",")
    return buildMap {
        put("kex", proposal(SshAlgorithms.kex, SshAlgorithmCategory.KEX))
        put("server_host_key", proposal(SshAlgorithms.hostKeyPreference(savedHostAlgorithm), SshAlgorithmCategory.HOST_KEY))
        put("PubkeyAcceptedAlgorithms", proposal(SshAlgorithms.hostKeys, SshAlgorithmCategory.HOST_KEY))
        for (direction in listOf("c2s", "s2c")) {
            put("cipher.$direction", proposal(SshAlgorithms.ciphers, SshAlgorithmCategory.CIPHER))
            put("mac.$direction", proposal(SshAlgorithms.macs, SshAlgorithmCategory.MAC))
            put("compression.$direction", "none")
        }
    }
}
