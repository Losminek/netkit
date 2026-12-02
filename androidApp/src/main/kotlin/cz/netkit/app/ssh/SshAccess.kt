package cz.netkit.app.ssh

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import cz.netkit.shared.ssh.SshUnlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Main-thread owner. Only the settings survive process death. The prompt belongs to the visible SSH screen. */
internal class SshAccess(context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("ssh_access", Context.MODE_PRIVATE)
    private fun settings() = SshUnlock(prefs.getBoolean("enabled", false), prefs.getInt("minutes", 5).coerceIn(0, 15))
    private val mutable = MutableStateFlow(settings())
    val state = mutable.asStateFlow()
    private var expiry: Job? = null
    var prompt: ((onSuccess: () -> Unit) -> Unit)? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        // Keep the authentication that authorised the change and re-time it under the new settings.
        val now = SystemClock.elapsedRealtime()
        val stored = settings()
        mutable.value = mutable.value.reconfigure(stored.enabled, stored.minutes, now)
        schedule(now)
    }

    init { prefs.registerOnSharedPreferenceChangeListener(listener) }

    fun protect(fresh: Boolean = false, action: () -> Unit) {
        if (!fresh && mutable.value.canReuse(SystemClock.elapsedRealtime())) action()
        else prompt?.invoke {
            actionAfterAuthentication(action)
        }
    }

    private fun actionAfterAuthentication(action: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        mutable.value = settings().copy(authenticatedAt = now)
        schedule(now)
        action()
    }

    private fun schedule(now: Long) {
        expiry?.cancel()
        expiry = null
        val wait = mutable.value.expiresIn(now) ?: return
        expiry = scope.launch {
            delay(wait)
            refresh()
        }
    }

    fun setEnabled(enabled: Boolean) = protect(fresh = true) { prefs.edit { putBoolean("enabled", enabled) } }
    fun setMinutes(minutes: Int) {
        require(minutes in 0..15)
        protect { prefs.edit { putInt("minutes", minutes) } }
    }
    fun canView() = mutable.value.canView(SystemClock.elapsedRealtime())
    fun refresh() {
        val grant = mutable.value
        if (!grant.canView(SystemClock.elapsedRealtime())) mutable.value = grant.copy(authenticatedAt = null)
    }
    fun leave() {
        if (mutable.value.minutes == 0) mutable.value = mutable.value.copy(authenticatedAt = null)
        else refresh()
    }
    fun close() { prefs.unregisterOnSharedPreferenceChangeListener(listener); prompt = null; expiry?.cancel() }
}
