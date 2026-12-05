package dev.sargunv.atvremote.data

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ActiveSessionSnapshot(
  val activeDevice: SavedAppleTv? = null,
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val connectionError: String? = null,
  val powerState: PowerState = PowerState.Unknown,
  val nowPlaying: NowPlayingState = NowPlayingState(),
  val textInput: TextInputSession? = null,
  val volumeLevel: Float? = null,
  val supportsAbsoluteVolume: Boolean = false,
  val captionsEnabled: Boolean? = null,
  val siriListening: Boolean = false,
  val siriAudioLevel: Float = 0f,
  val apps: List<AppEntry> = emptyList(),
  val appsLoading: Boolean = false,
  val accounts: List<UserAccountEntry> = emptyList(),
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
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _state = MutableStateFlow(ActiveSessionSnapshot())
  val state: StateFlow<ActiveSessionSnapshot> = _state.asStateFlow()

  private var companion: CompanionSession? = null
  private var airplay: AirPlaySession? = null
  private var connectJob: Job? = null
  private var companionEventsJob: Job? = null
  private var airplayEventsJob: Job? = null
  private var siriJob: Job? = null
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
            disconnectInternal()
            _state.value = ActiveSessionSnapshot(isAppInForeground = _state.value.isAppInForeground)
            lastConnectedId = null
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
          val shouldConnect =
            lastConnectedId != resolved.id ||
              airplayNewlyAdded ||
              currentConn == ConnectionState.Disconnected ||
              (currentConn == ConnectionState.Error &&
                live?.companionPort != null &&
                live.companionPort != selected.companionPort)

          if (shouldConnect && currentConn != ConnectionState.Connecting) {
            lastConnectedId = resolved.id
            connectTo(resolved)
          }
        }
    }
  }

  fun setAppInForeground(foreground: Boolean) {
    _state.update { it.copy(isAppInForeground = foreground) }
  }

  fun reconnect() {
    val dev = _state.value.activeDevice ?: return
    connectTo(dev)
  }

  private fun connectTo(device: SavedAppleTv) {
    connectJob?.cancel()
    connectJob = scope.launch {
      disconnectInternal()
      _state.update {
        it.copy(
          activeDevice = device,
          connectionState = ConnectionState.Connecting,
          connectionError = null,
        )
      }

      // Wait briefly for mDNS if we don't yet know the ephemeral Companion port.
      var port = device.companionPort
      if (port == null) {
        repeat(10) {
          delay(300)
          val found =
            discovery.devices.value.firstOrNull {
              it.host == device.host || it.name.equals(device.name, ignoreCase = true)
            }
          if (found?.companionPort != null) {
            port = found.companionPort
            return@repeat
          }
        }
      }

      val resolvedPort = port
      if (resolvedPort == null) {
        _state.update {
          it.copy(
            connectionState = ConnectionState.Error,
            connectionError =
              "Apple TV port not found via mDNS yet. Make sure both devices are on the same Wi-Fi.",
          )
        }
        return@launch
      }

      try {
        val comp =
          backend.connectCompanion(
            host = device.host,
            port = resolvedPort,
            credentials = device.companionCredentials,
            clientName = clientName,
          )
        companion = comp

        val initialPower = runCatching { comp.powerState() }.getOrDefault(PowerState.Unknown)
        val initialText = runCatching { comp.currentTextInput() }.getOrNull()
        val initialCaptions = runCatching { comp.getCaptionsEnabled() }.getOrNull()

        _state.update {
          it.copy(
            connectionState = ConnectionState.Connected,
            connectionError = null,
            powerState = initialPower,
            textInput = initialText,
            // Absolute volume slider is gated strictly by MRP VolumeCapabilities (HomePod /
            // AirPlay speakers), never by Companion _iMC (which reports true for relative-only
            // HDMI-CEC TVs where SetVolume is a no-op).
            supportsAbsoluteVolume = false,
            volumeLevel = null,
            captionsEnabled = initialCaptions,
          )
        }

        if (device.companionPort != resolvedPort) {
          try {
            deviceStore.saveDevice(device.copy(companionPort = resolvedPort))
          } catch (_: Exception) {}
        }

        listenToCompanionEvents(comp, device)
        refreshAppsAndAccounts()
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Companion connect failed", ex)
        _state.update {
          it.copy(
            connectionState = ConnectionState.Error,
            connectionError = ex.message ?: "Failed to connect to Apple TV",
          )
        }
        return@launch
      }

      // Connect AirPlay 2 / MRP in parallel for live Now Playing + artwork + absolute volume.
      val airplayCreds = device.airplayCredentials
      if (!airplayCreds.isNullOrBlank()) {
        launch {
          try {
            val ap =
              backend.connectAirPlay(
                host = device.host,
                port = device.airplayPort,
                credentials = airplayCreds,
                clientName = clientName,
              )
            airplay = ap
            airplayEventsJob?.cancel()
            airplayEventsJob = scope.launch {
              ap.nowPlaying.collect { np ->
                _state.update {
                  it.copy(
                    nowPlaying = np,
                    supportsAbsoluteVolume = np.supportsAbsoluteVolume,
                    volumeLevel = if (np.supportsAbsoluteVolume) np.volumeLevel else null,
                  )
                }
              }
            }
          } catch (ex: CancellationException) {
            throw ex
          } catch (ex: Exception) {
            Log.w(TAG, "AirPlay/MRP connect failed (non-fatal)", ex)
          }
        }
      }
    }
  }

  private fun listenToCompanionEvents(comp: CompanionSession, device: SavedAppleTv) {
    companionEventsJob?.cancel()
    companionEventsJob = scope.launch {
      comp.events.collect { event ->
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
            stopSiri()
          }
          is CompanionSessionEvent.MediaControlFlagsChanged -> Unit
          is CompanionSessionEvent.Disconnected -> {
            Log.w(TAG, "Companion disconnected: ${event.reason}")
            _state.update {
              it.copy(
                connectionState = ConnectionState.Disconnected,
                connectionError = event.reason,
                textInput = null,
              )
            }
            delay(2000)
            if (_state.value.activeDevice?.id == device.id) {
              connectTo(_state.value.activeDevice ?: device)
            }
          }
        }
      }
    }
  }

  private suspend fun disconnectInternal() {
    siriJob?.cancel()
    siriJob = null
    companionEventsJob?.cancel()
    airplayEventsJob?.cancel()
    companionEventsJob = null
    airplayEventsJob = null
    try {
      companion?.close()
    } catch (_: Exception) {}
    try {
      airplay?.close()
    } catch (_: Exception) {}
    companion = null
    airplay = null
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
      _state.update { it.copy(apps = apps, accounts = accounts, appsLoading = false) }
    }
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

  fun startSiri() {
    val comp = companion ?: return
    if (siriJob?.isActive == true) return
    _state.update { it.copy(siriListening = true, siriAudioLevel = 0f) }
    siriJob = scope.launch {
      val audioQueue = Channel<Pair<ByteArray, Float>>(capacity = 64)
      var senderJob: Job? = null
      try {
        comp.hidCommand(down = true, button = RemoteButton.Siri)
        comp.siriStart()
        senderJob = launch {
          for ((packet, gain) in audioQueue) {
            runCatching { comp.siriAudio(packet, gain, listOf(packet.size)) }
          }
        }
        siriVoiceStreamer.stream(
          onPacket = { packet, gain ->
            audioQueue.trySend(packet to gain)
            _state.update { it.copy(siriAudioLevel = gain) }
          },
          onMaxDurationReached = { stopSiri() },
        )
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Siri session failed", ex)
      } finally {
        audioQueue.close()
        senderJob?.cancel()
        withContext(NonCancellable) {
          runCatching { comp.siriStop() }
          runCatching { comp.hidCommand(down = false, button = RemoteButton.Siri) }
          _state.update { it.copy(siriListening = false, siriAudioLevel = 0f) }
        }
      }
    }
  }

  fun stopSiri() {
    siriJob?.cancel()
    siriJob = null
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

  fun toggleCaptions() {
    val comp = companion ?: return
    val next = !(_state.value.captionsEnabled ?: false)
    _state.update { it.copy(captionsEnabled = next) }
    fireAndForget { comp.setCaptionsEnabled(next) }
  }

  fun launchApp(bundleIdOrUrl: String) {
    val comp = companion ?: return
    fireAndForget { comp.launchApp(bundleIdOrUrl) }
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
  }
}
