package dev.sargunv.atvremote.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.sargunv.atvremote.AtvRemoteApplication
import dev.sargunv.atvremote.MainActivity
import dev.sargunv.atvremote.data.ConnectionState

/**
 * Quick Settings Tile giving instant Control-Center-style access to the Apple TV Remote from
 * anywhere in Android.
 */
class AtvQuickSettingsTile : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    val tile = qsTile ?: return
    val state = (application as? AtvRemoteApplication)?.sessionManager?.state?.value
    val deviceName = state?.activeDevice?.name
    val connected = state?.connectionState == ConnectionState.Connected

    tile.label = deviceName ?: "Apple TV"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle =
        when {
          !state?.nowPlaying?.title.isNullOrBlank() -> state.nowPlaying.title
          connected -> state.powerState.name
          deviceName != null -> "Tap to control"
          else -> "Pair Apple TV"
        }
    }
    tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.updateTile()
  }

  override fun onClick() {
    super.onClick()
    val intent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val pending =
        PendingIntent.getActivity(
          this,
          20,
          intent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      startActivityAndCollapse(pending)
    } else {
      @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
  }
}
