package dev.sargunv.atvremote.data

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.atv_ffi.AtvException

data class ActiveSessionSnapshot(
  val activeDevice: SavedAppleTv? = null,
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val connectionError: String? = null,
  val powerState: PowerState = PowerState.Unknown,
  val nowPlaying: NowPlayingState = NowPlayingState(),
  val textInput: TextInputSession? = null,
  val volumeLevel: Float? = null,
  val supportsAbsoluteVolume: Boolean = false,
  val reduceLoudSoundsEnabled: Boolean? = null,
  val lightAppearanceEnabled: Boolean? = null,
  val guideSupported: Boolean = false,
  val siriRemoteInfo: SiriRemoteStatus? = null,
  val siriListening: Boolean = false,
  val siriAudioLevel: Float = 0f,
  val apps: List<AppEntry> = emptyList(),
  val appIcons: Map<String, ByteArray> = emptyMap(),
  val appsLoading: Boolean = false,
  val accounts: List<UserAccountEntry> = emptyList(),
  val upNextItems: List<UpNextEntry> = emptyList(),
  val upNextPaginationToken: String? = null,
  val upNextLoading: Boolean = false,
  val upNextArtwork: Map<String, ByteArray> = emptyMap(),
  val isAppInForeground: Boolean = false,
)

private data class TouchPacket(
  val x: Int,
  val y: Int,
  val phase: TouchPhase,
  val timestampNs: Long?,
)

/** What to stay connected to. A new value (other device or new credentials) reconnects. */
private data class ConnectionTarget(
  val deviceId: String,
  val companionCredentials: String,
  val airplayCredentials: String?,
) {
  constructor(
    device: SavedAppleTv,
  ) : this(device.id, device.companionCredentials, device.airplayCredentials)
}

private sealed interface Connection {
  val device: SavedAppleTv?
  val session: DeviceSession?
    get() = null

  data object Idle : Connection {
    override val device: SavedAppleTv? = null
  }

  data class Connecting(override val device: SavedAppleTv) : Connection

  data class Connected(
    override val device: SavedAppleTv,
    override val session: DeviceSession,
  ) : Connection

  /** Companion dropped. AirPlay keeps serving until the reconnect replaces this session. */
  data class Dropped(
    override val device: SavedAppleTv,
    override val session: DeviceSession,
  ) : Connection

  data class Failed(override val device: SavedAppleTv, val message: String) : Connection
}

/**
 * App-scoped owner of the connection to the active Apple TV.
 *
 * Everything flows one way. The saved selection becomes a [ConnectionTarget]; each target runs one
 * connection flow (connect, serve, reconnect after drops, retry after failures) through
 * `flatMapLatest`, which closes the previous connection before starting the next. The published
 * [state] is derived from the selection and the current [DeviceSession], so data never outlives the
 * connection it came from.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AtvSessionManager(
  val deviceStore: DeviceStore,
  val discovery: AppleTvDiscovery,
  val backend: AtvProtocolBackend,
  val appIconRepository: AppIconRepository? = null,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
  val clientName: String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Remote"

  private val siriVoiceStreamer = SiriVoiceStreamer()
  private val appInForeground = MutableStateFlow(false)
  private val reconnects = MutableStateFlow(0)

  /**
   * Single FIFO queue for `_hidT` touch events so Press -> Hold -> Release packets are guaranteed
   * to cross UniFFI and arrive at tvOS in strict chronological order with monotonic timestamps.
   */
  private val touchChannel = Channel<TouchPacket>(Channel.UNLIMITED)

  private val selection: StateFlow<SavedAppleTv?> =
    combine(deviceStore.savedDevices, deviceStore.settings) { saved, settings ->
        saved.firstOrNull { it.id == settings.activeDeviceId } ?: saved.firstOrNull()
      }
      .stateIn(scope, SharingStarted.Eagerly, null)

  private val connection: StateFlow<Connection> =
    combine(selection.map { it?.let(::ConnectionTarget) }.distinctUntilChanged(), reconnects) {
        target,
        _ ->
        target
      }
      .flatMapLatest { target -> if (target == null) flowOf(Connection.Idle) else connect(target) }
      .stateIn(scope, SharingStarted.Eagerly, Connection.Idle)

  val state: StateFlow<ActiveSessionSnapshot> =
    combine(
        combine(selection, discovery.devices) { device, live -> device?.let { resolve(it, live) } },
        connection.flatMapLatest { conn ->
          (conn.session?.data ?: flowOf(SessionData())).map { conn to it }
        },
        appInForeground,
      ) { device, (conn, data), foreground ->
        snapshot(device, conn, data, foreground)
      }
      .stateIn(scope, SharingStarted.Eagerly, ActiveSessionSnapshot())

  init {
    discovery.start()
    scope.launch {
      for (pkt in touchChannel) {
        val session = liveSession ?: continue
        try {
          session.companion.touch(pkt.x, pkt.y, pkt.phase, pkt.timestampNs)
        } catch (ex: CancellationException) {
          throw ex
        } catch (_: Exception) {}
      }
    }
  }

  /** The connected session for the selected device, if any. */
  private val liveSession: DeviceSession?
    get() =
      (connection.value as? Connection.Connected)
        ?.takeIf { it.device.id == selection.value?.id }
        ?.session

  /** The current session, including one whose Companion link dropped but whose AirPlay lives. */
  private val anySession: DeviceSession?
    get() = connection.value.takeIf { it.device?.id == selection.value?.id }?.session

  private fun connect(target: ConnectionTarget): Flow<Connection> = channelFlow {
    var failures = 0
    while (true) {
      val device = currentDevice(target.deviceId) ?: break
      send(Connection.Connecting(device))

      val port = awaitCompanionPort(device)
      if (port == null) {
        send(Connection.Failed(device, APPLE_TV_NOT_FOUND_MESSAGE))
        awaitRetry(device, ++failures)
        continue
      }

      val companion =
        try {
          backend.connectCompanion(device.host, port, device.companionCredentials, clientName)
        } catch (ex: CancellationException) {
          throw ex
        } catch (ex: Exception) {
          Log.w(TAG, "Companion connect failed", ex)
          send(Connection.Failed(device, ex.connectionErrorMessage()))
          // Rejected credentials only change when the user pairs again, which is a new target.
          if (ex is AtvException.AuthenticationFailed) awaitCancellation()
          awaitRetry(device, ++failures)
          continue
        }
      failures = 0
      serve(device, port, companion) { send(it) }
    }
  }

  /** Serve one Companion connection until it drops, then let AirPlay idle until the reconnect. */
  private suspend fun serve(
    device: SavedAppleTv,
    port: Int,
    companion: CompanionSession,
    publish: suspend (Connection) -> Unit,
  ) {
    val session =
      DeviceSession(companion, currentCoroutineContext(), appIconRepository, siriVoiceStreamer)
    try {
      session.loadInitialState()
      savePort(device, port)
      publish(Connection.Connected(device, session))
      session.refreshAppsAndAccounts()
      device.airplayCredentials
        ?.takeIf { it.isNotBlank() }
        ?.let { creds ->
          session.startAirPlay {
            backend.connectAirPlay(device.host, device.airplayPort, creds, clientName)
          }
        }

      val reason = session.awaitDisconnect()
      Log.w(TAG, "Companion disconnected: $reason")
      publish(Connection.Dropped(device, session))
      // AirPlay keeps serving lock-screen controls until the reconnect.
      delay(RECONNECT_DELAY_MS)
    } finally {
      withContext(NonCancellable) { session.close() }
    }
  }

  /** The selected device with its live mDNS address, if [deviceId] is still selected. */
  private fun currentDevice(deviceId: String): SavedAppleTv? =
    selection.value?.takeIf { it.id == deviceId }?.let { resolve(it, discovery.devices.value) }

  /** The device's Companion port, waiting briefly for mDNS when it isn't known yet. */
  private suspend fun awaitCompanionPort(device: SavedAppleTv): Int? =
    device.companionPort
      ?: withTimeoutOrNull(PORT_WAIT_MS) {
        discovery.devices.map { findLive(device, it)?.companionPort }.filterNotNull().first()
      }

  /** Wait out a backoff, or less if mDNS sees the device come back or change address. */
  private suspend fun awaitRetry(device: SavedAppleTv, failures: Int) {
    val backoff = (RETRY_BASE_MS shl (failures - 1).coerceIn(0, 5)).coerceAtMost(RETRY_MAX_MS)
    val seen = findLive(device, discovery.devices.value)
    withTimeoutOrNull(backoff) {
      discovery.devices.map { findLive(device, it) }.first { it != null && it != seen }
    }
  }

  /** Remember the device's current address without touching the rest of its saved record. */
  private suspend fun savePort(device: SavedAppleTv, port: Int) {
    val saved = selection.value?.takeIf { it.id == device.id } ?: return
    if (saved.companionPort == port && saved.host == device.host) return
    try {
      deviceStore.updateDevice(device.id) { it.copy(host = device.host, companionPort = port) }
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.w(TAG, "Couldn't save the Apple TV's address", ex)
    }
  }

  private fun onLive(block: suspend (DeviceSession) -> Unit) {
    val session = liveSession ?: return
    session.launch { block(session) }
  }

  private fun onAnySession(block: suspend (DeviceSession) -> Unit) {
    val session = anySession ?: return
    session.launch { block(session) }
  }

  fun setAppInForeground(foreground: Boolean) {
    appInForeground.value = foreground
  }

  fun reconnect() {
    reconnects.update { it + 1 }
  }

  fun refreshAppsAndAccounts() {
    liveSession?.refreshAppsAndAccounts()
  }

  fun refreshUpNext(loadMore: Boolean = false) {
    liveSession?.refreshUpNext(loadMore)
  }

  fun playUpNext(item: UpNextEntry) = onLive {
    val comp = it.companion
    if (item.identifier.isNotBlank() && item.playKindCode > 0L) {
      comp.playMedia(identifier = item.identifier, kind = item.playKindCode, url = null)
    } else if (!item.productUrl.isNullOrBlank()) {
      comp.playMedia(identifier = null, kind = null, url = item.productUrl)
    } else {
      comp.playMedia(identifier = item.identifier, kind = 1L, url = null)
    }
  }

  fun markUpNextAsWatched(mediaIdentifier: String) {
    liveSession?.dropUpNextItem(mediaIdentifier)
    onLive { it.companion.markAsWatched(mediaIdentifier) }
  }

  fun removeFromUpNext(mediaIdentifier: String) {
    liveSession?.dropUpNextItem(mediaIdentifier)
    onLive { it.companion.removeFromUpNext(mediaIdentifier) }
  }

  fun pressButton(button: RemoteButton, holdMs: Long = 30L) = onLive {
    it.companion.pressButton(button, holdMs)
  }

  fun hidCommand(down: Boolean, button: RemoteButton) = onLive {
    it.companion.hidCommand(down, button)
  }

  fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long? = null) {
    if (liveSession == null) return
    touchChannel.trySend(TouchPacket(x, y, phase, timestampNs))
  }

  fun click() = onLive { it.companion.click() }

  fun startSiri() {
    liveSession?.startSiri()
  }

  fun stopSiri() {
    anySession?.stopSiri()
  }

  fun togglePower() = onLive {
    if (it.data.value.powerState.isAwake) it.companion.sleep() else it.companion.wake()
  }

  fun wake() = onLive { it.companion.wake() }

  fun sleep() = onLive { it.companion.sleep() }

  fun openControlCenter() {
    pressButton(RemoteButton.Home, holdMs = 800L)
  }

  /**
   * Companion HID PlayPause matches the physical Siri Remote button and works across every app,
   * even when MRP has no active player or an app ignores MRP TogglePlayPause.
   */
  fun togglePlayPause() {
    if (liveSession != null) {
      onLive { it.companion.pressButton(RemoteButton.PlayPause) }
    } else {
      onAnySession { it.airplay?.togglePlayPause() }
    }
  }

  fun play() = onAnySession {
    val ap = it.airplay
    if (ap != null && it.data.value.nowPlaying.hasContent) {
      ap.play()
    } else if (it === liveSession) {
      it.companion.pressButton(RemoteButton.PlayPause)
    }
  }

  fun pause() = onAnySession {
    val ap = it.airplay
    if (ap != null && it.data.value.nowPlaying.hasContent) {
      ap.pause()
    } else if (it === liveSession) {
      it.companion.pressButton(RemoteButton.PlayPause)
    }
  }

  fun nextTrack() = onAnySession { it.airplay?.nextTrack() }

  fun previousTrack() = onAnySession { it.airplay?.previousTrack() }

  fun skipForward(seconds: Double = 10.0) = skipBy(seconds)

  fun skipBackward(seconds: Double = 10.0) = skipBy(-seconds)

  private fun skipBy(seconds: Double) = onAnySession {
    if (it === liveSession) {
      try {
        it.companion.skipBy(seconds)
        return@onAnySession
      } catch (ex: CancellationException) {
        throw ex
      } catch (_: Exception) {}
    }
    val ap = it.airplay ?: return@onAnySession
    if (seconds >= 0) ap.skipForward(seconds.toFloat()) else ap.skipBackward(-seconds.toFloat())
  }

  fun seekTo(seconds: Double) = onAnySession { it.airplay?.seekTo(seconds) }

  fun volumeUp() {
    pressButton(RemoteButton.VolumeUp)
  }

  fun volumeDown() {
    pressButton(RemoteButton.VolumeDown)
  }

  fun setVolume(level: Float) {
    val clamped = level.coerceIn(0f, 1f)
    anySession?.update { it.copy(volumeLevel = clamped) }
    onAnySession {
      val ap = it.airplay
      if (ap != null) {
        try {
          ap.setVolume(clamped)
          return@onAnySession
        } catch (ex: CancellationException) {
          throw ex
        } catch (_: Exception) {}
      }
      if (it === liveSession) it.companion.setVolume(clamped)
    }
  }

  fun setReduceLoudSounds(enabled: Boolean) {
    liveSession?.update { it.copy(reduceLoudSoundsEnabled = enabled) }
    onLive { it.companion.toggleReduceLoudSounds(enabled) }
  }

  fun setSystemAppearanceLight(light: Boolean) {
    liveSession?.update { it.copy(lightAppearanceEnabled = light) }
    onLive { it.companion.toggleSystemAppearance(light) }
  }

  fun triggerScreensaver() {
    pressButton(RemoteButton.Screensaver)
  }

  fun refreshSiriRemoteInfo() = onLive { session ->
    session.companion.fetchSiriRemoteInfo()?.let { info ->
      session.update { it.copy(siriRemoteInfo = info) }
    }
  }

  fun launchApp(bundleIdOrUrl: String) = onLive { it.companion.launchApp(bundleIdOrUrl) }

  fun switchAccount(accountId: String) = onLive { it.companion.switchAccount(accountId) }

  fun refreshTextInput() = onLive { session ->
    val text = session.companion.textInputRefresh()
    session.update { it.copy(textInput = text) }
  }

  fun insertText(text: String) = onLive { session ->
    session.companion.textInputInsert(text)
    session.update { st ->
      st.copy(textInput = st.textInput?.let { it.copy(text = it.text + text) })
    }
  }

  fun deleteBackward(count: Int) {
    if (count <= 0) return
    onLive { session ->
      session.companion.textInputDeleteBackward(count)
      session.update { st ->
        st.copy(
          textInput =
            st.textInput?.let { ti ->
              ti.copy(text = ti.text.substring(0, (ti.text.length - count).coerceAtLeast(0)))
            },
        )
      }
    }
  }

  fun setText(text: String) = onLive { session ->
    session.companion.textInputSet(text)
    session.update { st -> st.copy(textInput = st.textInput?.copy(text = text)) }
  }

  fun clearText() = onLive { session ->
    session.companion.textInputClear()
    session.update { st -> st.copy(textInput = st.textInput?.copy(text = "")) }
  }

  fun submitText() = onLive { it.companion.textInputSubmit() }

  companion object {
    private const val TAG = "AtvSessionManager"
    private const val RECONNECT_DELAY_MS = 2_000L
    private const val PORT_WAIT_MS = 3_000L
    private const val RETRY_BASE_MS = 2_000L
    private const val RETRY_MAX_MS = 60_000L
  }
}

/** Overlay a saved device with its live mDNS address. */
private fun resolve(saved: SavedAppleTv, discovered: List<DiscoveredAppleTv>): SavedAppleTv {
  val live = findLive(saved, discovered) ?: return saved
  return saved.copy(
    host = live.host,
    companionPort = live.companionPort ?: saved.companionPort,
    airplayPort = live.airplayPort ?: saved.airplayPort,
    model = live.model ?: saved.model,
  )
}

private fun findLive(device: SavedAppleTv, discovered: List<DiscoveredAppleTv>) =
  discovered.firstOrNull {
    it.id.equals(device.id, ignoreCase = true) ||
      it.host == device.host ||
      it.name.equals(device.name, ignoreCase = true)
  }

private fun snapshot(
  device: SavedAppleTv?,
  connection: Connection,
  data: SessionData,
  foreground: Boolean,
): ActiveSessionSnapshot {
  // While a switch is closing the previous device, report the new one as connecting.
  val current =
    when {
      connection.device?.id == device?.id -> connection
      device != null -> Connection.Connecting(device)
      else -> Connection.Idle
    }
  val session = if (current === connection) data else SessionData()
  val (connectionState, error) =
    when (current) {
      Connection.Idle -> ConnectionState.Disconnected to null
      is Connection.Connecting -> ConnectionState.Connecting to null
      is Connection.Connected -> ConnectionState.Connected to null
      is Connection.Dropped -> ConnectionState.Disconnected to "Lost connection to Apple TV."
      is Connection.Failed -> ConnectionState.Error to current.message
    }
  return ActiveSessionSnapshot(
    activeDevice = device,
    connectionState = connectionState,
    connectionError = error,
    powerState = session.powerState,
    nowPlaying = session.nowPlaying,
    textInput = session.textInput.takeIf { current is Connection.Connected },
    volumeLevel = session.volumeLevel,
    supportsAbsoluteVolume = session.supportsAbsoluteVolume,
    reduceLoudSoundsEnabled = session.reduceLoudSoundsEnabled,
    lightAppearanceEnabled = session.lightAppearanceEnabled,
    guideSupported = session.guideSupported,
    siriRemoteInfo = session.siriRemoteInfo,
    siriListening = session.siriListening,
    siriAudioLevel = session.siriAudioLevel,
    apps = session.apps,
    appIcons = session.appIcons,
    appsLoading = session.appsLoading,
    accounts = session.accounts,
    upNextItems = session.upNextItems,
    upNextPaginationToken = session.upNextPaginationToken,
    upNextLoading = session.upNextLoading,
    upNextArtwork = session.upNextArtwork,
    isAppInForeground = foreground,
  )
}
