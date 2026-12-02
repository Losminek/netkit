package cz.netkit.app.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.shared.nav.AppTarget

/**
 * Quick Settings tile "Signál Wi-Fi" (zadání 36 §2.4): a tap only opens Přehled. The tile shows no
 * data (no SSID, RSSI or IP): it is visible on the lock screen and a tile has no foreground location
 * access, so it could not read the SSID reliably anyway (background location is not allowed).
 *
 * Exported only to the system UI: the manifest requires BIND_QUICK_SETTINGS_TILE.
 */
class SignalTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE // an action tile, not a toggle
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // On the lock screen the user unlocks first; the app is never shown over the keyguard.
        if (isLocked) unlockAndRun(::openOverview) else openOverview()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // the Intent variant runs only below API 34
    private fun openOverview() {
        val intent = AppShortcuts.openIntent(this, AppTarget.Signal).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+: only the PendingIntent variant is allowed for targetSdk 34+.
            startActivityAndCollapse(PendingIntent.getActivity(this, REQUEST_OVERVIEW, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object { const val REQUEST_OVERVIEW = 1 }
}
