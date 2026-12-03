package cz.netkit.app.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.shared.settings.AppColorScheme
import cz.netkit.shared.settings.AppSettings
import cz.netkit.shared.settings.ThemeMode
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * App settings (zadání 46 §3): theme, colour scheme and "Čistě černá" (zadání 55 §3) and
 * "keep the display on during measurements".
 * [settings] is `null` until the file has been read once; MainActivity draws the UI only after
 * that, so a forced theme does not flash the system one. An unreadable file yields the defaults.
 * [writeFailed] is set when the last change could not be stored (it still applies in memory).
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore.get(application)
    private val _settings = MutableStateFlow<AppSettings?>(null)
    val settings: StateFlow<AppSettings?> = _settings.asStateFlow()
    private val _writeFailed = MutableStateFlow(false)
    val writeFailed: StateFlow<Boolean> = _writeFailed.asStateFlow()

    init {
        viewModelScope.launch {
            store.data
                .catch { error -> if (error is IOException) emit(AppSettings()) else throw error }
                .collect { _settings.value = it }
        }
    }

    fun setTheme(theme: ThemeMode) = update { it.copy(theme = theme) }

    fun setKeepScreenOn(enabled: Boolean) = update { it.copy(keepScreenOn = enabled) }

    fun setColorScheme(scheme: AppColorScheme) = update { it.copy(colorScheme = scheme) }

    fun setPureBlack(enabled: Boolean) = update { it.copy(pureBlack = enabled) }

    private fun update(transform: (AppSettings) -> AppSettings) {
        // Applied at once in memory; the store catches up (or reports the failure).
        _settings.value = transform(_settings.value ?: AppSettings())
        viewModelScope.launch {
            val written = try {
                withTimeoutOrNull(WRITE_TIMEOUT_MS) { store.updateData(transform) } != null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: IOException) {
                false
            }
            _writeFailed.value = !written
        }
    }

    private companion object {
        const val WRITE_TIMEOUT_MS = 3_000L
    }
}
