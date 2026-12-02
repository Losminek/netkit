package cz.netkit.app.wifi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Outcome of the last export, shown as a banner until the next export or dismissal. */
enum class ExportNotice { SAVED, FAILED }

/**
 * The export state the Wi-Fi and Overview ViewModels share (zadání 38): the text is serialized
 * when the picker opens ([prepare]) and exactly that snapshot is written to the document the
 * picker returns ([save]), even if the scan or the recording changed meanwhile. [D] is the
 * document handle (`Uri` in the app); [write] stores the text and reports success. No Android
 * types, so the flow is unit-tested without a device.
 */
class ExportSession<D>(private val write: suspend (D, String) -> Boolean) {
    private val _notice = MutableStateFlow<ExportNotice?>(null)
    val notice: StateFlow<ExportNotice?> = _notice.asStateFlow()
    private var pending: String? = null

    /** Captures [text] for the next picker result; null = nothing to export (picker must not open). */
    fun prepare(text: String?): Boolean {
        pending = text
        if (text != null) _notice.value = null
        return text != null
    }

    /** The picker could not be started. */
    fun launchFailed() {
        pending = null
        _notice.value = ExportNotice.FAILED
    }

    fun dismiss() { _notice.value = null }

    fun clear() {
        pending = null
        _notice.value = null
    }

    /**
     * Picker result: null [document] = the user cancelled (nothing written, no notice). A result
     * without a prepared text (e.g. after process death) or a failed write → [ExportNotice.FAILED].
     * The prepared text is consumed either way.
     */
    suspend fun save(document: D?) {
        val text = pending
        pending = null
        if (document == null) return
        _notice.value = if (text != null && write(document, text)) ExportNotice.SAVED else ExportNotice.FAILED
    }
}
