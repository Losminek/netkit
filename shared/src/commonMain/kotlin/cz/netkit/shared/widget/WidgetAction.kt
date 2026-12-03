package cz.netkit.shared.widget

/*
 * Taps of the Mobilní síť and Veřejná IP widgets (zadání 55, řez S3). The widget's PendingIntent starts a
 * transparent, not exported activity whose data URI carries only the widget kind, the action and the app widget ID:
 * every widget and action gets its own PendingIntent identity and nothing else travels in the intent.
 */

enum class NetWidgetKind(val id: String) { CELL("cell"), PUBLIC_IP("publicip") }

enum class NetWidgetAction(val id: String) {
    /** Read again in the foreground (mobile: signal without location; public IP: lookup only with it enabled). */
    REFRESH("refresh"),
    /** Public IP only: copy the shown address to the clipboard. */
    COPY("copy"),
}

data class NetWidgetActionData(val kind: NetWidgetKind, val action: NetWidgetAction, val appWidgetId: Int)

private const val NET_WIDGET_PREFIX = "netkit-widget://"

fun netWidgetActionData(kind: NetWidgetKind, action: NetWidgetAction, appWidgetId: Int): String =
    "$NET_WIDGET_PREFIX${kind.id}/${action.id}/$appWidgetId"

/** Strict parse of [netWidgetActionData]; anything else (other scheme, copy on the mobile widget, bad ID) is null. */
fun parseNetWidgetActionData(data: String?): NetWidgetActionData? {
    if (data == null || data.length > 64 || !data.startsWith(NET_WIDGET_PREFIX)) return null
    val parts = data.removePrefix(NET_WIDGET_PREFIX).split('/')
    if (parts.size != 3) return null
    val kind = NetWidgetKind.entries.firstOrNull { it.id == parts[0] } ?: return null
    val action = NetWidgetAction.entries.firstOrNull { it.id == parts[1] } ?: return null
    if (kind == NetWidgetKind.CELL && action == NetWidgetAction.COPY) return null
    val id = parts[2].takeIf { it.isNotEmpty() && it.length <= 10 && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
        ?.takeIf { it > 0 } ?: return null
    return NetWidgetActionData(kind, action, id)
}
