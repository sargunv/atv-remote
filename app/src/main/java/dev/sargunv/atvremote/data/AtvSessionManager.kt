package dev.sargunv.atvremote.data

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

/**
 * App-scoped orchestrator that owns the live Companion Link + AirPlay 2 / MRP sessions, merges
 * freshly discovered mDNS ports into saved devices, and publishes unified state to the UI,
 * [dev.sargunv.atvremote.service.AtvRemoteService], and Quick Settings tile.
 */
class AtvSessionManager(
  val deviceStore: DeviceStore,
  val discovery: NsdDiscovery,
  val backend: AtvProtocolBackend,
  val appIconRepository: AppIconRepository? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _state = MutableStateFlow(ActiveSessionSnapshot())
  val state: StateFlow<ActiveSessionSnapshot> = _state.asStateFlow()

  /**
   * The live connection to one Apple TV. Published as a single object so a caller never pairs a
   * session with the wrong device while the selection changes.
   */
  private class LiveSession(val deviceId: String, val companion: CompanionSession) {
    @Volatile var airplay: AirPlaySession? = null
    /** False once the Companion link drops; AirPlay may keep serving until the session ends. */
    @Volatile var companionConnected = true
  }

  /**
   * A request to connect to [device], or to disconnect when it's null. [attempt] makes repeat
   * requests distinct.
   */
  private data class ConnectRequest(val device: SavedAppleTv?, val attempt: Long)

  private val connectRequests = MutableStateFlow<ConnectRequest?>(null)
  private val session = MutableStateFlow<LiveSession?>(null)
  private val companion: CompanionSession?
    get() = session.value?.takeIf { it.companionConnected }?.companion

  private val airplay: AirPlaySession?
    get() = session.value?.airplay

  private var siriJob: Job? = null
  private var siriReleaseSignal: CompletableDeferred<Unit>? = null
  private var siriEndpointSignal: CompletableDeferred<Unit>? = null
  @Volatile private var hasAirPlayNowPlaying = false
  private var lastConnectedId: String? = null
  private val siriVoiceStreamer = SiriVoiceStreamer()

  /**
   * Single FIFO queue for `_hidT` touch events so Press -> Hold -> Release packets are guaranteed
   * to cross UniFFI and arrive at tvOS in strict chronological order with monotonic timestamps.
   */
  private val touchChannel = Channel<TouchPacket>(Channel.UNLIMITED)

  val clientName: String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Remote"

  init {
    discovery.start()
    startTouchDispatcher()
    runConnections()
    observeSelection()
  }

  private fun startTouchDispatcher() {
    scope.launch {
      for (pkt in touchChannel) {
        val comp = companion ?: continue
        try {
          comp.touch(pkt.x, pkt.y, pkt.phase, pkt.timestampNs)
        } catch (ex: CancellationException) {
          throw ex
        } catch (_: Exception) {}
      }
    }
  }

  /**
   * Runs one connection at a time. `collectLatest` cancels the current session and waits for it to
   * finish closing before the next request starts, so attempts never overlap.
   */
  private fun runConnections() {
    scope.launch {
      connectRequests.collectLatest { request ->
        val device = request?.device
        when {
          request == null -> Unit
          device == null ->
            _state.update { ActiveSessionSnapshot(isAppInForeground = it.isAppInForeground) }
          else -> runSession(device)
        }
      }
    }
  }

  private fun requestConnect(device: SavedAppleTv?) {
    connectRequests.update { ConnectRequest(device, (it?.attempt ?: 0L) + 1L) }
  }

  private fun observeSelection() {
    scope.launch {
      combine(deviceStore.savedDevices, deviceStore.settings, discovery.devices) {
          saved,
          settings,
          discovered ->
          val selected =
            saved.firstOrNull { it.id == settings.activeDeviceId } ?: saved.firstOrNull()
          val live = selected?.let { dev ->
            discovered.firstOrNull {
              it.id.equals(dev.id, ignoreCase = true) ||
                it.host == dev.host ||
                it.name.equals(dev.name, ignoreCase = true)
            }
          }
          Pair(selected, live)
        }
        .collectLatest { (selected, live) ->
          if (selected == null) {
            lastConnectedId = null
            requestConnect(null)
            return@collectLatest
          }

          val resolved =
            if (live != null) {
              selected.copy(
                host = live.host,
                companionPort = live.companionPort ?: selected.companionPort,
                airplayPort = live.airplayPort ?: selected.airplayPort,
                model = live.model ?: selected.model,
              )
            } else {
              selected
            }

          val prevDevice = _state.value.activeDevice
          val airplayNewlyAdded =
            prevDevice?.id == resolved.id &&
              prevDevice.airplayCredentials.isNullOrBlank() &&
              !resolved.airplayCredentials.isNullOrBlank()

          _state.update { it.copy(activeDevice = resolved) }

          val currentConn = _state.value.connectionState
          val sameDevice = lastConnectedId == resolved.id
          val shouldConnect =
            !sameDevice ||
              airplayNewlyAdded ||
              currentConn == ConnectionState.Disconnected ||
              (currentConn == ConnectionState.Error &&
                live?.companionPort != null &&
                live.companionPort != selected.companionPort)

          // A different device replaces an in-flight attempt; the same one doesn't restart it.
          if (shouldConnect && (!sameDevice || currentConn != ConnectionState.Connecting)) {
            lastConnectedId = resolved.id
            requestConnect(resolved)
          }
        }
    }
  }

  fun setAppInForeground(foreground: Boolean) {
    _state.update { it.copy(isAppInForeground = foreground) }
  }

  fun reconnect() {
    val dev = _state.value.activeDevice ?: return
    requestConnect(dev)
  }

  /** Connect to [initial], reconnecting after drops until a new request cancels this session. */
  private suspend fun runSession(initial: SavedAppleTv) {
    var device = initial
    while (connectAndServe(device)) {
      device = _state.value.activeDevice?.takeIf { it.id == device.id } ?: device
    }
  }

  /**
   * Connect to [device] and serve its events until it disconnects, then wait out the reconnect
   * delay. Returns true after a drop (worth retrying) and false when the connection couldn't be
   * made. Everything opened here is closed here, so a cancelled session can't touch the next one.
   */
  private suspend fun connectAndServe(device: SavedAppleTv): Boolean {
    // The selection observer owns `activeDevice`; a session only reports its own progress.
    _state.update {
      it.copy(connectionState = ConnectionState.Connecting, connectionError = null)
    }

    val port = resolveCompanionPort(device)
    if (port == null) {
      _state.update {
        it.copy(
          connectionState = ConnectionState.Error,
          connectionError = APPLE_TV_NOT_FOUND_MESSAGE,
        )
      }
      return false
    }

    val comp =
      try {
        backend.connectCompanion(
          host = device.host,
          port = port,
          credentials = device.companionCredentials,
          clientName = clientName,
        )
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Companion connect failed", ex)
        _state.update {
          it.copy(
            connectionState = ConnectionState.Error,
            connectionError = ex.connectionErrorMessage(),
          )
        }
        return false
      }

    val live = LiveSession(device.id, comp)
    session.value = live
    try {
      coroutineScope {
        publishInitialCompanionState(comp)

        if (device.companionPort != port) {
          try {
            deviceStore.updateDevice(device.id) {
              it.copy(host = device.host, companionPort = port)
            }
          } catch (_: Exception) {}
        }
        refreshAppsAndAccounts()

        // AirPlay 2 / MRP runs alongside for live Now Playing + artwork + absolute volume.
        val airplayJob =
          device.airplayCredentials
            ?.takeIf { it.isNotBlank() }
            ?.let { creds -> launch { runAirPlay(live, device, creds) } }

        val reason =
          try {
            comp.events
              .onEach(::handleCompanionEvent)
              .firstOrNull { it is CompanionSessionEvent.Disconnected }
              ?.let { (it as CompanionSessionEvent.Disconnected).reason }
          } catch (ex: CancellationException) {
            throw ex
          } catch (ex: Exception) {
            ex.message
          }
        live.companionConnected = false
        Log.w(TAG, "Companion disconnected: $reason")
        _state.update {
          it.copy(
            connectionState = ConnectionState.Disconnected,
            connectionError = "Lost connection to Apple TV.",
            textInput = null,
          )
        }
        // AirPlay keeps serving lock-screen controls until the reconnect; a new selection cancels
        // this wait and closes both.
        delay(RECONNECT_DELAY_MS)
        airplayJob?.cancel()
      }
      return true
    } finally {
      withContext(NonCancellable) {
        session.compareAndSet(live, null)
        cancelSiri()
        hasAirPlayNowPlaying = false
        try {
          live.airplay?.close()
        } catch (_: Exception) {}
        try {
          comp.close()
        } catch (_: Exception) {}
      }
    }
  }

  /** Wait briefly for mDNS if we don't yet know the ephemeral Companion port. */
  private suspend fun resolveCompanionPort(device: SavedAppleTv): Int? {
    device.companionPort?.let {
      return it
    }
    repeat(10) {
      delay(300)
      val found =
        discovery.devices.value.firstOrNull {
          it.host == device.host || it.name.equals(device.name, ignoreCase = true)
        }
      found?.companionPort?.let {
        return it
      }
    }
    return null
  }

  private suspend fun publishInitialCompanionState(comp: CompanionSession) {
    val initialPower = runCatching { comp.powerState() }.getOrDefault(PowerState.Unknown)
    val initialText = runCatching { comp.currentTextInput() }.getOrNull()
    val initialCompanionNp = runCatching { comp.fetchNowPlayingInfo() }.getOrNull()
    val initialGuideSupported = runCatching { comp.fetchSupportedActions() }.getOrDefault(false)
    val initialRemoteInfo = runCatching { comp.fetchSiriRemoteInfo() }.getOrNull()

    _state.update { current ->
      val mergedNp =
        if (!hasAirPlayNowPlaying && initialCompanionNp != null) {
          initialCompanionNp.toFallbackNowPlayingState(current.nowPlaying)
        } else {
          current.nowPlaying
        }
      current.copy(
        connectionState = ConnectionState.Connected,
        connectionError = null,
        powerState = initialPower,
        textInput = initialText,
        nowPlaying = mergedNp,
        // Absolute volume slider is gated strictly by MRP VolumeCapabilities (HomePod /
        // AirPlay speakers), never by Companion _iMC (which reports true for relative-only
        // HDMI-CEC TVs where SetVolume is a no-op).
        supportsAbsoluteVolume = false,
        volumeLevel = null,
        guideSupported = initialGuideSupported,
        siriRemoteInfo = initialRemoteInfo,
      )
    }
  }

  private suspend fun runAirPlay(live: LiveSession, device: SavedAppleTv, credentials: String) {
    try {
      val ap =
        backend.connectAirPlay(
          host = device.host,
          port = device.airplayPort,
          credentials = credentials,
          clientName = clientName,
        )
      live.airplay = ap
      ap.nowPlaying.collect { np ->
        hasAirPlayNowPlaying = true
        _state.update {
          it.copy(
            nowPlaying = np,
            supportsAbsoluteVolume = np.supportsAbsoluteVolume,
            volumeLevel = if (np.supportsAbsoluteVolume) np.volumeLevel else null,
          )
        }
      }
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.w(TAG, "AirPlay/MRP connect failed (non-fatal)", ex)
    }
  }

  private fun handleCompanionEvent(event: CompanionSessionEvent) {
    when (event) {
      is CompanionSessionEvent.PowerStateChanged -> {
        _state.update { it.copy(powerState = event.state) }
      }
      is CompanionSessionEvent.TextInputStarted -> {
        _state.update { it.copy(textInput = event.session) }
      }
      is CompanionSessionEvent.TextInputUpdated -> {
        _state.update { it.copy(textInput = event.session) }
      }
      is CompanionSessionEvent.TextInputStopped -> {
        _state.update { it.copy(textInput = null) }
      }
      is CompanionSessionEvent.SiriEndpoint -> {
        siriEndpointSignal?.complete(Unit)
      }
      is CompanionSessionEvent.NowPlayingUpdated -> {
        val info = event.info
        _state.update { current ->
          val updatedNp =
            if (!hasAirPlayNowPlaying) {
              info.toFallbackNowPlayingState(current.nowPlaying)
            } else {
              current.nowPlaying
            }
          current.copy(nowPlaying = updatedNp)
        }
      }
      is CompanionSessionEvent.SupportedActionsChanged -> {
        _state.update { it.copy(guideSupported = event.guideSupported) }
      }
      is CompanionSessionEvent.SiriRemoteInfoUpdated -> {
        _state.update { it.copy(siriRemoteInfo = event.info) }
      }
      is CompanionSessionEvent.MediaControlFlagsChanged -> Unit
      is CompanionSessionEvent.Disconnected -> Unit
    }
  }

  private fun cancelSiri() {
    siriReleaseSignal?.complete(Unit)
    siriEndpointSignal?.complete(Unit)
    siriReleaseSignal = null
    siriEndpointSignal = null
    siriJob?.cancel()
    siriJob = null
  }

  private inline fun fireAndForget(crossinline block: suspend () -> Unit) {
    scope.launch {
      try {
        block()
      } catch (ex: CancellationException) {
        throw ex
      } catch (_: Exception) {}
    }
  }

  fun refreshAppsAndAccounts() {
    val comp = companion ?: return
    scope.launch {
      _state.update { it.copy(appsLoading = true) }
      val apps = runCatching {
        comp.appList().sortedBy { it.name.lowercase() }
      }
        .getOrDefault(emptyList())
      val accounts = runCatching { comp.accountList() }.getOrDefault(emptyList())
      val immediateIcons =
        apps
          .mapNotNull { app ->
            val bytes = appIconRepository?.peekAppIcon(app) ?: app.iconBytes
            if (bytes != null && bytes.isNotEmpty()) app.bundleId to bytes else null
          }
          .toMap()
      _state.update {
        it.copy(
          apps = apps,
          appIcons = it.appIcons + immediateIcons,
          accounts = accounts,
          appsLoading = false,
        )
      }
      if (apps.isNotEmpty() && appIconRepository != null) {
        val fetched = runCatching {
          appIconRepository.resolveAppIcons(apps)
        }
          .getOrDefault(emptyMap())
        if (fetched.isNotEmpty()) {
          _state.update { it.copy(appIcons = it.appIcons + fetched) }
        }
      }
    }
  }

  fun refreshUpNext(loadMore: Boolean = false) {
    val comp = companion ?: return
    val token = if (loadMore) _state.value.upNextPaginationToken else null
    if (loadMore && token.isNullOrBlank()) return
    scope.launch {
      _state.update { it.copy(upNextLoading = true) }
      val page = runCatching { comp.fetchUpNext(token) }.getOrNull()
      if (page != null) {
        val merged =
          if (loadMore) {
            (_state.value.upNextItems + page.items).distinctBy { it.identifier }
          } else {
            page.items
          }
        _state.update {
          it.copy(
            upNextItems = merged,
            upNextPaginationToken = page.paginationToken,
            upNextLoading = false,
          )
        }
        val repo = appIconRepository
        if (repo != null) {
          for (item in page.items) {
            val tmpl = item.imageUrlTemplate ?: continue
            if (_state.value.upNextArtwork.containsKey(item.identifier)) continue
            launch {
              val bytes = repo.resolveArtworkTemplate(tmpl, width = 480, height = 270)
              if (bytes != null) {
                _state.update { st ->
                  st.copy(upNextArtwork = st.upNextArtwork + (item.identifier to bytes))
                }
              }
            }
          }
        }
      } else {
        _state.update { it.copy(upNextLoading = false) }
      }
    }
  }

  fun playUpNext(item: UpNextEntry) {
    val comp = companion ?: return
    fireAndForget {
      if (item.identifier.isNotBlank() && item.playKindCode > 0L) {
        comp.playMedia(identifier = item.identifier, kind = item.playKindCode, url = null)
      } else if (!item.productUrl.isNullOrBlank()) {
        comp.playMedia(identifier = null, kind = null, url = item.productUrl)
      } else {
        comp.playMedia(identifier = item.identifier, kind = 1L, url = null)
      }
    }
  }

  fun markUpNextAsWatched(mediaIdentifier: String) {
    val comp = companion ?: return
    _state.update { st ->
      st.copy(upNextItems = st.upNextItems.filterNot { it.identifier == mediaIdentifier })
    }
    fireAndForget { comp.markAsWatched(mediaIdentifier) }
  }

  fun removeFromUpNext(mediaIdentifier: String) {
    val comp = companion ?: return
    _state.update { st ->
      st.copy(upNextItems = st.upNextItems.filterNot { it.identifier == mediaIdentifier })
    }
    fireAndForget { comp.removeFromUpNext(mediaIdentifier) }
  }

  fun pressButton(button: RemoteButton, holdMs: Long = 30L) {
    val comp = companion ?: return
    fireAndForget { comp.pressButton(button, holdMs) }
  }

  fun hidCommand(down: Boolean, button: RemoteButton) {
    val comp = companion ?: return
    fireAndForget { comp.hidCommand(down, button) }
  }

  fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long? = null) {
    if (companion == null) return
    touchChannel.trySend(TouchPacket(x, y, phase, timestampNs))
  }

  fun click() {
    val comp = companion ?: return
    fireAndForget { comp.click() }
  }

  /**
   * Push-to-talk Siri voice session following Apple's exact `TVRemoteCore` + `RPSiriSession`
   * sequence:
   * - Press down: `_hidC(Siri, Down)` -> `_siriStart` -> stream `_siA` 16 kHz Opus packets.
   * - Release up: `_hidC(Siri, Up)` FIRST -> `_siriStop` SECOND -> brief trailing audio tail until
   *   `_siriEndpoint` arrives (or 350 ms), then cleanly stop capture & drain queue.
   */
  fun startSiri() {
    val comp = companion ?: return
    if (siriJob?.isActive == true) return
    val releaseDeferred = CompletableDeferred<Unit>()
    val endpointDeferred = CompletableDeferred<Unit>()
    siriReleaseSignal = releaseDeferred
    siriEndpointSignal = endpointDeferred
    _state.update { it.copy(siriListening = true, siriAudioLevel = 0f) }

    siriJob = scope.launch {
      val audioQueue = Channel<Pair<ByteArray, Float>>(capacity = 64)
      var senderJob: Job? = null
      var captureJob: Job? = null
      var sentUpAndStop = false

      suspend fun sendButtonUpAndStop() {
        if (sentUpAndStop) return
        sentUpAndStop = true
        // Apple TV expects HID Siri button release BEFORE `_siriStop` to commit the utterance.
        runCatching { comp.hidCommand(down = false, button = RemoteButton.Siri) }
        runCatching { comp.siriStop() }
      }

      try {
        comp.hidCommand(down = true, button = RemoteButton.Siri)
        comp.siriStart()
        senderJob = launch {
          for ((packet, gain) in audioQueue) {
            runCatching { comp.siriAudio(packet, gain, listOf(packet.size)) }
          }
        }
        captureJob = launch {
          siriVoiceStreamer.stream(
            onPacket = { packet, gain ->
              audioQueue.trySend(packet to gain)
              if (!releaseDeferred.isCompleted) {
                _state.update { it.copy(siriAudioLevel = gain) }
              }
            },
            onMaxDurationReached = { releaseDeferred.complete(Unit) },
          )
        }

        // Wait until either the user releases the Siri button or tvOS sends `_siriEndpoint`.
        kotlinx.coroutines.selects.select<Unit> {
          releaseDeferred.onAwait {}
          endpointDeferred.onAwait {}
        }

        _state.update { it.copy(siriListening = false, siriAudioLevel = 0f) }

        if (!endpointDeferred.isCompleted) {
          // User released button: immediately send `_hidC(Siri, Up)` then `_siriStop`, and allow
          // a short trailing audio window (up to 350 ms or `_siriEndpoint`) so the final word is
          // never clipped.
          withContext(NonCancellable) {
            sendButtonUpAndStop()
            withTimeoutOrNull(SIRI_RELEASE_TAIL_MS) { endpointDeferred.await() }
          }
        } else {
          // tvOS detected end-of-speech on its own: release HID button and stop cleanly.
          withContext(NonCancellable) { sendButtonUpAndStop() }
        }
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Siri session failed", ex)
      } finally {
        captureJob?.cancel()
        audioQueue.close()
        withContext(NonCancellable) {
          // Allow already-queued packets to finish flushing briefly before closing sender.
          withTimeoutOrNull(120L) { senderJob?.join() }
          senderJob?.cancel()
          sendButtonUpAndStop()
          _state.update { it.copy(siriListening = false, siriAudioLevel = 0f) }
        }
        if (siriReleaseSignal === releaseDeferred) siriReleaseSignal = null
        if (siriEndpointSignal === endpointDeferred) siriEndpointSignal = null
      }
    }
  }

  fun stopSiri() {
    _state.update { it.copy(siriListening = false, siriAudioLevel = 0f) }
    siriReleaseSignal?.complete(Unit)
  }

  fun togglePower() {
    val comp = companion ?: return
    val awake = _state.value.powerState.isAwake
    fireAndForget { if (awake) comp.sleep() else comp.wake() }
  }

  fun wake() {
    val comp = companion ?: return
    fireAndForget { comp.wake() }
  }

  fun sleep() {
    val comp = companion ?: return
    fireAndForget { comp.sleep() }
  }

  fun openControlCenter() {
    pressButton(RemoteButton.Home, holdMs = 800L)
  }

  fun togglePlayPause() {
    // Companion HID PlayPause matches the physical Siri Remote button and works across every app,
    // even when MRP has no active player or an app ignores MRP TogglePlayPause.
    val comp = companion
    if (comp != null) {
      fireAndForget { comp.pressButton(RemoteButton.PlayPause) }
    } else {
      fireAndForget { airplay?.togglePlayPause() }
    }
  }

  fun play() {
    fireAndForget {
      val ap = airplay
      if (ap != null && _state.value.nowPlaying.hasContent) {
        ap.play()
      } else {
        companion?.pressButton(RemoteButton.PlayPause)
      }
    }
  }

  fun pause() {
    fireAndForget {
      val ap = airplay
      if (ap != null && _state.value.nowPlaying.hasContent) {
        ap.pause()
      } else {
        companion?.pressButton(RemoteButton.PlayPause)
      }
    }
  }

  fun nextTrack() {
    fireAndForget { airplay?.nextTrack() }
  }

  fun previousTrack() {
    fireAndForget { airplay?.previousTrack() }
  }

  fun skipForward(seconds: Double = 10.0) {
    fireAndForget {
      val comp = companion
      if (comp != null) {
        try {
          comp.skipBy(seconds)
          return@fireAndForget
        } catch (_: Exception) {}
      }
      airplay?.skipForward(seconds.toFloat())
    }
  }

  fun skipBackward(seconds: Double = 10.0) {
    fireAndForget {
      val comp = companion
      if (comp != null) {
        try {
          comp.skipBy(-seconds)
          return@fireAndForget
        } catch (_: Exception) {}
      }
      airplay?.skipBackward(seconds.toFloat())
    }
  }

  fun seekTo(seconds: Double) {
    fireAndForget { airplay?.seekTo(seconds) }
  }

  fun volumeUp() {
    pressButton(RemoteButton.VolumeUp)
  }

  fun volumeDown() {
    pressButton(RemoteButton.VolumeDown)
  }

  fun setVolume(level: Float) {
    val clamped = level.coerceIn(0f, 1f)
    _state.update { it.copy(volumeLevel = clamped) }
    fireAndForget {
      val ap = airplay
      if (ap != null) {
        try {
          ap.setVolume(clamped)
          return@fireAndForget
        } catch (_: Exception) {}
      }
      companion?.setVolume(clamped)
    }
  }

  fun setReduceLoudSounds(enabled: Boolean) {
    val comp = companion ?: return
    _state.update { it.copy(reduceLoudSoundsEnabled = enabled) }
    fireAndForget { comp.toggleReduceLoudSounds(enabled) }
  }

  fun setSystemAppearanceLight(light: Boolean) {
    val comp = companion ?: return
    _state.update { it.copy(lightAppearanceEnabled = light) }
    fireAndForget { comp.toggleSystemAppearance(light) }
  }

  fun triggerScreensaver() {
    pressButton(RemoteButton.Screensaver)
  }

  fun refreshSiriRemoteInfo() {
    val comp = companion ?: return
    scope.launch {
      val info = runCatching { comp.fetchSiriRemoteInfo() }.getOrNull()
      if (info != null) {
        _state.update { it.copy(siriRemoteInfo = info) }
      }
    }
  }

  fun launchApp(bundleIdOrUrl: String) {
    val comp = companion ?: return
    fireAndForget { comp.launchApp(bundleIdOrUrl) }
  }

  /**
   * Make [deviceId] the active Apple TV, wait for its Companion session, and ask tvOS to open [url]
   * in the matching app. Throws when the device can't be reached in time or tvOS rejects the
   * request.
   */
  suspend fun openUrl(deviceId: String, url: String) {
    deviceStore.setActiveDeviceId(deviceId)
    val current = _state.value
    if (current.activeDevice?.id == deviceId && current.connectionState == ConnectionState.Error) {
      reconnect()
    }
    val live =
      withTimeoutOrNull(OPEN_URL_CONNECT_TIMEOUT_MS) {
        session.first { it?.deviceId == deviceId && it.companionConnected }
      }
        ?: throw IllegalStateException(
          _state.value.connectionError ?: APPLE_TV_NOT_FOUND_MESSAGE,
        )
    try {
      live.companion.launchApp(url)
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.w(TAG, "launchApp failed", ex)
      throw IllegalStateException(ex.connectionErrorMessage(), ex)
    }
  }

  fun switchAccount(accountId: String) {
    val comp = companion ?: return
    fireAndForget { comp.switchAccount(accountId) }
  }

  fun refreshTextInput() {
    val comp = companion ?: return
    scope.launch {
      val session = runCatching { comp.textInputRefresh() }.getOrNull()
      _state.update { it.copy(textInput = session) }
    }
  }

  fun insertText(text: String) {
    val comp = companion ?: return
    fireAndForget {
      comp.textInputInsert(text)
      _state.update { st ->
        st.copy(textInput = st.textInput?.let { it.copy(text = it.text + text) })
      }
    }
  }

  fun deleteBackward(count: Int) {
    if (count <= 0) return
    val comp = companion ?: return
    fireAndForget {
      comp.textInputDeleteBackward(count)
      _state.update { st ->
        st.copy(
          textInput =
            st.textInput?.let { ti ->
              val newLen = (ti.text.length - count).coerceAtLeast(0)
              ti.copy(text = ti.text.substring(0, newLen))
            },
        )
      }
    }
  }

  fun setText(text: String) {
    val comp = companion ?: return
    fireAndForget {
      comp.textInputSet(text)
      _state.update { st -> st.copy(textInput = st.textInput?.copy(text = text)) }
    }
  }

  fun clearText() {
    val comp = companion ?: return
    fireAndForget {
      comp.textInputClear()
      _state.update { st -> st.copy(textInput = st.textInput?.copy(text = "")) }
    }
  }

  fun submitText() {
    val comp = companion ?: return
    fireAndForget { comp.textInputSubmit() }
  }

  companion object {
    private const val TAG = "AtvSessionManager"
    private const val SIRI_RELEASE_TAIL_MS = 350L
    private const val OPEN_URL_CONNECT_TIMEOUT_MS = 15_000L
    private const val RECONNECT_DELAY_MS = 2_000L
  }
}

private fun CompanionNowPlayingInfo.toFallbackNowPlayingState(
  previous: NowPlayingState,
): NowPlayingState {
  val mappedState =
    when {
      playbackState == 1L || (playbackRate != null && playbackRate > 0.0) -> PlaybackState.Playing
      playbackState == 2L || (playbackRate != null && playbackRate == 0.0 && title != null) ->
        PlaybackState.Paused
      playbackState == 3L -> PlaybackState.Stopped
      title != null -> PlaybackState.Paused
      else -> PlaybackState.Idle
    }
  val subtitle = buildList {
    if (seasonNumber != null && episodeNumber != null) {
      add("S${seasonNumber} E${episodeNumber}")
    }
    episodeTitle?.takeIf { it.isNotBlank() }?.let(::add)
    if (isEmpty()) {
      genre?.takeIf { it.isNotBlank() }?.let(::add)
    }
  }
    .joinToString(" · ")
    .takeIf { it.isNotBlank() }
  val artwork =
    if (!imageDataIsPlaceholder && imageData != null) imageData else previous.artworkBytes
  return NowPlayingState(
    state = mappedState,
    title = title ?: previous.title,
    artist = subtitle ?: previous.artist,
    album = ratingDescription,
    appId = bundleId ?: playerIdentifier ?: previous.appId,
    appName = previous.appName,
    durationSecs = duration ?: previous.durationSecs,
    elapsedSecs = previous.elapsedSecs,
    elapsedTimestampMs = previous.elapsedTimestampMs,
    playbackRate = playbackRate?.toFloat(),
    artworkBytes = artwork,
    artworkMimeType = previous.artworkMimeType,
    supportsAbsoluteVolume = false,
    volumeLevel = null,
  )
}
