package dev.sargunv.atvremote.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState as PlatformPlaybackState
import android.os.Build
import android.os.IBinder
import dev.sargunv.atvremote.AtvRemoteApplication
import dev.sargunv.atvremote.MainActivity
import dev.sargunv.atvremote.R
import dev.sargunv.atvremote.data.ActiveSessionSnapshot
import dev.sargunv.atvremote.data.ConnectionState
import dev.sargunv.atvremote.data.NowPlayingState
import dev.sargunv.atvremote.data.PlaybackState
import dev.sargunv.atvremote.data.PowerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the media notification and [MediaSession] show. */
private data class MediaModel(
  val deviceName: String,
  val connectionState: ConnectionState,
  val powerState: PowerState,
  val nowPlaying: NowPlayingState,
) {
  constructor(
    snapshot: ActiveSessionSnapshot,
  ) : this(
    deviceName = snapshot.activeDevice?.name ?: "Apple TV",
    connectionState = snapshot.connectionState,
    powerState = snapshot.powerState,
    nowPlaying = snapshot.nowPlaying,
  )
}

/** The keyboard prompt to show, or null for none. */
private data class KeyboardPrompt(val title: String, val text: String)

private fun ActiveSessionSnapshot.keyboardPrompt(): KeyboardPrompt? {
  val session = textInput?.takeUnless { isAppInForeground } ?: return null
  return KeyboardPrompt(
    title = if (session.isCredentialField) "Apple TV Password & Autofill" else "Apple TV Keyboard",
    text =
      listOfNotNull(session.appName, session.prompt ?: session.title, session.primaryDomain)
        .joinToString(" · ")
        .ifBlank { "Tap to type or autofill on Apple TV" },
  )
}

/**
 * Foreground service that mirrors Apple TV Now Playing into Android's lockscreen/shade Media
 * Controls via platform [MediaSession], and posts an iOS-style heads-up "Apple TV Keyboard"
 * notification whenever a text field gains focus on the TV while the app is backgrounded.
 */
class AtvRemoteService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private lateinit var mediaSession: MediaSession
  private lateinit var notificationManager: NotificationManager
  private var artwork: Pair<ByteArray, Bitmap?>? = null

  private val sessionManager
    get() = (application as AtvRemoteApplication).sessionManager

  override fun onCreate() {
    super.onCreate()
    notificationManager = getSystemService(NotificationManager::class.java)
    ensureChannels()

    mediaSession =
      MediaSession(this, "AtvRemoteSession").apply {
        setCallback(
          object : MediaSession.Callback() {
            override fun onPlay() = sessionManager.play()

            override fun onPause() = sessionManager.pause()

            override fun onSkipToNext() = sessionManager.nextTrack()

            override fun onSkipToPrevious() = sessionManager.previousTrack()

            override fun onSeekTo(pos: Long) = sessionManager.seekTo(pos / 1000.0)

            override fun onFastForward() = sessionManager.skipForward(10.0)

            override fun onRewind() = sessionManager.skipBackward(10.0)
          },
        )
        isActive = true
      }

    val initialNotif = buildMediaNotification(MediaModel(sessionManager.state.value))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        NOTIF_ID_MEDIA,
        initialNotif,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
      )
    } else {
      startForeground(NOTIF_ID_MEDIA, initialNotif)
    }

    // The session state changes far more often than these show (Siri levels, app lists), so each
    // collector only reacts to what it displays.
    scope.launch {
      sessionManager.state.map(::MediaModel).distinctUntilChanged().collect { model ->
        updateMediaSession(model)
        notificationManager.notify(NOTIF_ID_MEDIA, buildMediaNotification(model))
      }
    }
    scope.launch {
      sessionManager.deviceStore.settings
        .map { it.backgroundServiceEnabled }
        .distinctUntilChanged()
        .collect { enabled -> if (!enabled) stopSelf() }
    }
    scope.launch {
      sessionManager.state
        .map { it.keyboardPrompt() }
        .distinctUntilChanged()
        .collect(::updateKeyboardNotification)
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_PLAY_PAUSE -> sessionManager.togglePlayPause()
      ACTION_SKIP_BACK -> sessionManager.skipBackward(10.0)
      ACTION_SKIP_FORWARD -> sessionManager.skipForward(10.0)
    }
    return START_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    notificationManager.cancel(NOTIF_ID_KEYBOARD)
    mediaSession.isActive = false
    mediaSession.release()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureChannels() {
    val mediaChannel =
      NotificationChannel(
          CHANNEL_MEDIA,
          getString(R.string.notif_channel_media),
          NotificationManager.IMPORTANCE_LOW,
        )
        .apply { setShowBadge(false) }

    val keyboardChannel =
      NotificationChannel(
          CHANNEL_KEYBOARD,
          getString(R.string.notif_channel_keyboard),
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description = "Alerts when a text or password field opens on Apple TV"
          enableVibration(true)
        }

    notificationManager.createNotificationChannel(mediaChannel)
    notificationManager.createNotificationChannel(keyboardChannel)
  }

  /** Decode artwork only when it changes; Now Playing updates mostly move the position. */
  private fun artworkBitmap(np: NowPlayingState): Bitmap? {
    val bytes = np.artworkBytes?.takeIf { np.hasContent } ?: return null
    artwork?.let { (cached, bitmap) -> if (cached.contentEquals(bytes)) return bitmap }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size).also { artwork = bytes to it }
  }

  private fun updateMediaSession(model: MediaModel) {
    val np = model.nowPlaying
    val active = np.hasContent

    val meta =
      MediaMetadata.Builder()
        .putString(
          MediaMetadata.METADATA_KEY_TITLE,
          if (active) np.title ?: model.deviceName else model.deviceName,
        )
        .putString(
          MediaMetadata.METADATA_KEY_ARTIST,
          if (active) np.artist ?: np.appName ?: model.powerState.name else model.powerState.name,
        )
        .apply {
          if (active) {
            np.album?.let { putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
            np.durationSecs?.let {
              putLong(MediaMetadata.METADATA_KEY_DURATION, (it * 1000.0).toLong())
            }
            artworkBitmap(np)?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
          }
        }
        .build()
    mediaSession.setMetadata(meta)

    val pbState =
      when (np.state) {
        PlaybackState.Playing -> PlatformPlaybackState.STATE_PLAYING
        PlaybackState.Paused -> PlatformPlaybackState.STATE_PAUSED
        PlaybackState.Seeking -> PlatformPlaybackState.STATE_BUFFERING
        PlaybackState.Stopped,
        PlaybackState.Idle -> PlatformPlaybackState.STATE_STOPPED
      }
    // The platform extrapolates from now, so report where playback is now, not when last sampled.
    val positionMs = ((np.interpolatedElapsedSecs() ?: 0.0) * 1000.0).toLong()
    val speed = np.playbackRate ?: if (np.state == PlaybackState.Playing) 1f else 0f

    val actions =
      PlatformPlaybackState.ACTION_PLAY or
        PlatformPlaybackState.ACTION_PAUSE or
        PlatformPlaybackState.ACTION_PLAY_PAUSE or
        PlatformPlaybackState.ACTION_SKIP_TO_NEXT or
        PlatformPlaybackState.ACTION_SKIP_TO_PREVIOUS or
        PlatformPlaybackState.ACTION_SEEK_TO or
        PlatformPlaybackState.ACTION_FAST_FORWARD or
        PlatformPlaybackState.ACTION_REWIND

    mediaSession.setPlaybackState(
      PlatformPlaybackState.Builder()
        .setActions(actions)
        .setState(pbState, positionMs, speed)
        .build(),
    )
  }

  private fun buildMediaNotification(model: MediaModel): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val np = model.nowPlaying
    val active = np.hasContent
    val title = if (active) np.title ?: model.deviceName else model.deviceName
    val subtitle =
      when {
        active && !np.artist.isNullOrBlank() -> np.artist
        active && !np.appName.isNullOrBlank() -> np.appName
        model.connectionState == ConnectionState.Connected -> "Connected · ${model.powerState.name}"
        model.connectionState == ConnectionState.Connecting -> "Connecting…"
        else -> "Disconnected"
      }

    val isPlaying = np.state == PlaybackState.Playing
    val playPauseIcon =
      if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
    val playPauseLabel = if (isPlaying) "Pause" else "Play"

    val builder =
      Notification.Builder(this, CHANNEL_MEDIA)
        .setSmallIcon(R.drawable.ic_tile_remote)
        .setContentTitle(title)
        .setContentText(subtitle)
        .setContentIntent(openIntent)
        .setOngoing(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .addAction(
          Notification.Action.Builder(
              Icon.createWithResource(this, android.R.drawable.ic_media_rew),
              "Back 10s",
              serviceActionPendingIntent(ACTION_SKIP_BACK, 1),
            )
            .build(),
        )
        .addAction(
          Notification.Action.Builder(
              Icon.createWithResource(this, playPauseIcon),
              playPauseLabel,
              serviceActionPendingIntent(ACTION_PLAY_PAUSE, 2),
            )
            .build(),
        )
        .addAction(
          Notification.Action.Builder(
              Icon.createWithResource(this, android.R.drawable.ic_media_ff),
              "Forward 10s",
              serviceActionPendingIntent(ACTION_SKIP_FORWARD, 3),
            )
            .build(),
        )
        .setStyle(
          Notification.MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2),
        )

    artworkBitmap(np)?.let { builder.setLargeIcon(it) }
    return builder.build()
  }

  private fun updateKeyboardNotification(prompt: KeyboardPrompt?) {
    if (prompt == null) {
      notificationManager.cancel(NOTIF_ID_KEYBOARD)
      return
    }

    val openKeyboardIntent =
      PendingIntent.getActivity(
        this,
        10,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
          putExtra(MainActivity.EXTRA_OPEN_KEYBOARD, true)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notif =
      Notification.Builder(this, CHANNEL_KEYBOARD)
        .setSmallIcon(R.drawable.ic_tile_remote)
        .setContentTitle(prompt.title)
        .setContentText(prompt.text)
        .setCategory(Notification.CATEGORY_STATUS)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
        .setContentIntent(openKeyboardIntent)
        .build()

    notificationManager.notify(NOTIF_ID_KEYBOARD, notif)
  }

  private fun serviceActionPendingIntent(action: String, reqCode: Int): PendingIntent =
    PendingIntent.getService(
      this,
      reqCode,
      Intent(this, AtvRemoteService::class.java).setAction(action),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  companion object {
    const val CHANNEL_MEDIA = "atv_media_controls"
    const val CHANNEL_KEYBOARD = "atv_keyboard_prompt"
    const val NOTIF_ID_MEDIA = 1001
    const val NOTIF_ID_KEYBOARD = 1002

    const val ACTION_PLAY_PAUSE = "dev.sargunv.atvremote.action.PLAY_PAUSE"
    const val ACTION_SKIP_BACK = "dev.sargunv.atvremote.action.SKIP_BACK"
    const val ACTION_SKIP_FORWARD = "dev.sargunv.atvremote.action.SKIP_FORWARD"

    fun start(context: Context) {
      val intent = Intent(context, AtvRemoteService::class.java)
      context.startForegroundService(intent)
    }
  }
}
