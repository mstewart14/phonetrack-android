package net.eneiluj.nextcloud.phonetrack.android.quicksettings

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import net.eneiluj.nextcloud.phonetrack.android.activity.EditPhoneTrackLogjobActivity

/** A quick settings tile that opens the new log job screen. */
class NewLogjobTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // only used before Android 14
    override fun onClick() {
        val intent = Intent(applicationContext, EditPhoneTrackLogjobActivity::class.java)
            // don't open it twice if it's already open
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // asks to unlock the screen first if it's locked
        unlockAndRun {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // apps targeting Android 14+ must pass a PendingIntent; the Intent form throws
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }
}
