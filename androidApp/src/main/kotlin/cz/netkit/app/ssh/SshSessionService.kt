package cz.netkit.app.ssh

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.ssh.sshServiceWanted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the notification may show: a count and the session (profile) names, never host or address. */
data class SshLiveSessions(val count: Int = 0, val names: List<String?> = emptyList())

/** Decide at connect time, while the actual host is known. Null is localized when the notification is drawn. */
internal fun sessionNotificationName(name: String, host: String): String? {
    val label = name.trim()
    val target = host.trim().trimEnd('.')
    if (label.isEmpty() || (target.isNotEmpty() && label.contains(target, ignoreCase = true))) return null
    // Search inside longer labels as well (prefixes, user@host:port, bracketed or scoped IPv6).
    if (notificationAddress.containsMatchIn(label)) return null
    return label.take(40)
}

// Fail closed for address-shaped labels: dotted quad, compressed IPv6, or full IPv6 groups.
private val notificationAddress = Regex("""(?:[0-9]{1,3}\.){3}[0-9]{1,3}|::|(?:[0-9a-fA-F]{1,4}:){7}""")

/**
 * Process-wide link between [SshViewModel] (owns the connections) and [SshSessionService] (keeps the
 * process in the foreground while a session is live). The service never holds a connection itself.
 */
class SshSessionKeeper(private val context: Context) {
    private val live = MutableStateFlow(SshLiveSessions())
    val sessions: StateFlow<SshLiveSessions> = live.asStateFlow()
    private val foreground = MutableStateFlow(false)
    /** True while the service runs as a foreground service; then the 5-minute background limit is off. */
    val serviceForeground: StateFlow<Boolean> = foreground.asStateFlow()
    @Volatile private var disconnect: (() -> Unit)? = null
    @Volatile private var starting = false

    fun attach(onDisconnectAll: () -> Unit) { disconnect = onDisconnectAll }
    fun detach(onDisconnectAll: () -> Unit) { if (disconnect === onDisconnectAll) disconnect = null }

    /** POST_NOTIFICATIONS (API 33+) granted and notifications not switched off for the app. */
    fun notificationsAllowed(): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * Called on the main thread with every change of live (connecting or connected) sessions. Starts the
     * service while the app is visible (a session starts only from a tap); a refused start (background
     * start restriction, notifications off) leaves the 5-minute fallback.
     */
    fun update(value: SshLiveSessions) {
        live.value = value
        if (sshServiceWanted(value.count, notificationsAllowed()) && !foreground.value && !starting) {
            starting = true
            try { ContextCompat.startForegroundService(context, Intent(context, SshSessionService::class.java)) }
            catch (_: IllegalStateException) { starting = false } // ForegroundServiceStartNotAllowedException (API 31+)
            catch (_: SecurityException) { starting = false }
        }
    }

    internal fun disconnectAll() { disconnect?.invoke() }

    companion object {
        /** Private preferences: whether the once-only POST_NOTIFICATIONS question was already asked. */
        const val PREFS = "ssh_session_service"
        const val PREF_ASKED = "asked"
    }
    internal fun started() { starting = false; foreground.value = true }
    internal fun stopped() { starting = false; foreground.value = false }
}

/**
 * Foreground service of type `specialUse` (docs/bezpecnost.md § SSH na pozadí; Telnet a USB konzole): only a notification and
 * the process priority; it runs from the first live session to the last one and stops itself then.
 * Not exported; its only external entry is the app's own immutable "Odpojit vše" PendingIntent.
 */
class SshSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val keeper get() = (application as NetKitApplication).sshKeeper
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_ALL) {
            keeper.disconnectAll()
            if (!keeper.serviceForeground.value) stopSelf()
            return START_NOT_STICKY
        }
        // startForegroundService() requires startForeground() even when the last session ended meanwhile.
        try {
            createChannel(this)
            val notification = notification(keeper.sessions.value)
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION_ID, notification)
        } catch (_: RuntimeException) {
            // ForegroundServiceStartNotAllowedException / type mismatch: no protection, 5-minute fallback stays.
            keeper.stopped(); stopSelf(); return START_NOT_STICKY
        }
        keeper.started()
        if (!observing) {
            observing = true
            scope.launch {
                keeper.sessions.collect { sessions ->
                    if (sessions.count == 0) { stopForeground(STOP_FOREGROUND_REMOVE); keeper.stopped(); stopSelf() }
                    else redraw(sessions)
                }
            }
        }
        // Process death ends every connection; a restarted service would protect nothing.
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val sessions = keeper.sessions.value
        if (keeper.serviceForeground.value && sessions.count > 0) redraw(sessions)
    }

    private fun redraw(sessions: SshLiveSessions) {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification(sessions))
    }

    override fun onDestroy() { keeper.stopped(); scope.cancel(); super.onDestroy() }

    private fun notification(sessions: SshLiveSessions): Notification {
        val count = sessions.count.coerceAtLeast(1)
        val title = resources.getQuantityString(R.plurals.ssh_notification_title, count, count)
        val open = PendingIntent.getActivity(this, 0,
            AppShortcuts.openIntent(this, AppTarget.Ssh).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val disconnect = PendingIntent.getService(this, 1,
            Intent(this, SshSessionService::class.java).setAction(ACTION_DISCONNECT_ALL), PendingIntent.FLAG_IMMUTABLE)
        // Lock screen: the public version has no names; even the private one has no host or address.
        val public = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_ssh)
            .setContentTitle(getString(R.string.ssh_notification_public))
            .setOngoing(true).build()
        val names = sessions.names.mapIndexed { index, name ->
            name ?: getString(R.string.ssh_notification_session, index + 1)
        }.joinToString(", ").take(200)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_ssh)
            .setContentTitle(title)
            .setContentText(names.ifEmpty { getString(R.string.ssh_notification_text) })
            .setContentIntent(open)
            .addAction(0, getString(R.string.ssh_notification_disconnect_all), disconnect)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "ssh_sessions"
        const val NOTIFICATION_ID = 4201
        const val ACTION_DISCONNECT_ALL = "cz.netkit.app.ssh.action.DISCONNECT_ALL"

        fun createChannel(context: Context, onlyIfPresent: Boolean = false) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (onlyIfPresent && manager.getNotificationChannel(CHANNEL_ID) == null) return
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.ssh_notification_channel),
                NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.ssh_notification_channel_description)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
        }
    }
}
