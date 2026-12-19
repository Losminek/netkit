package cz.netkit.app.ssh

import cz.netkit.shared.ssh.SecretStore
import cz.netkit.shared.ssh.SshAuthentication
import cz.netkit.shared.ssh.SshData
import cz.netkit.shared.ssh.SshProfile
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

enum class SavedPasswordChoice { KEEP, DELETE }

internal fun needsPasswordChoice(previous: SshProfile?, draft: SshProfile, remember: Boolean, password: String): Boolean =
    previous?.secretRef != null && previous.authentication == SshAuthentication.PASSWORD &&
        draft.authentication == SshAuthentication.PASSWORD && remember && password.isEmpty() &&
        (!previous.host.equals(draft.host, ignoreCase = true) || previous.port != draft.port || previous.username != draft.username)

private fun SshData.usesSecret(ref: String): Boolean =
    profiles.any { it.secretRef == ref || it.keyRef == ref } || keys.any { it.id == ref }

/** Caller serializes editor operations. A lost acknowledgement is safe: vault deletion is idempotent. */
internal suspend fun finishPasswordDeletion(data: SshData, secrets: SecretStore,
    update: suspend ((SshData) -> SshData) -> SshData) {
    val ref = data.retiredPasswordRef ?: return
    if (!data.usesSecret(ref)) secrets.delete(ref)
    update { current -> if (current.retiredPasswordRef == ref) current.copy(retiredPasswordRef = null) else current }
}

/** The editor binds consent to the displayed original. Fail closed if storage changed underneath it. */
internal suspend fun persistSshProfile(previous: SshProfile?, draft: SshProfile, password: String, remember: Boolean,
    choice: SavedPasswordChoice?, secrets: SecretStore, update: suspend ((SshData) -> SshData) -> SshData): Boolean {
    require(draft.valid())
    val needsChoice = needsPasswordChoice(previous, draft, remember, password)
    require(!needsChoice || choice != null)
    val keepInVault = draft.authentication == SshAuthentication.PASSWORD && remember
    val newRef = if (keepInVault && password.isNotEmpty()) UUID.randomUUID().toString() else null
    val ref = when {
        !keepInVault || needsChoice && choice == SavedPasswordChoice.DELETE -> null
        newRef != null -> newRef
        else -> previous?.secretRef
    }
    // Complete the local write/cleanup pair even if the editor or its scope closes.
    return withContext(NonCancellable) {
        if (newRef != null) {
            val bytes = password.encodeToByteArray()
            try { secrets.put(newRef, bytes) } finally { bytes.fill(0) }
        }
        val saved = draft.copy(secretRef = ref)
        val data = try {
            update { data ->
                check(data.profiles.find { it.id == draft.id } == previous)
                check(data.retiredPasswordRef == null)
                val updated = data.copy(profiles = if (previous == null) data.profiles + saved
                    else data.profiles.map { if (it.id == saved.id) saved else it })
                updated.copy(retiredPasswordRef = previous?.secretRef?.takeUnless(updated::usesSecret))
            }
        } catch (e: Exception) {
            newRef?.let { secrets.delete(it) }
            throw e
        }
        try {
            finishPasswordDeletion(data, secrets, update)
            true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false } // The profile is saved. Its receipt survives for the next cleanup.
    }
}
