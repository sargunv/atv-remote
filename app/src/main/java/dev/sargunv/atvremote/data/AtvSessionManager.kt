package dev.sargunv.atvremote.data

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
  val apps: List<AppEntry> = emptyList(),
  val appsLoading: Boolean = false,
  val accounts: List<UserAccountEntry> = emptyList(),
  val isAppInForeground: Boolean = false,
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
  private var lastConnectedId: String? = null

  val clientName: String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Remote"

  init {
    discovery.start()
    observeSelection()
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

          _state.update { it.copy(activeDevice = resolved) }

          val currentConn = _state.value.connectionState
          val shouldConnect =
            lastConnectedId != resolved.id ||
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
              "Apple TV Companion port not found via mDNS yet. Make sure both devices are on the same Wi-Fi.",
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
        val initialVol = runCatching { comp.getVolume() }.getOrNull()
        val initialCaptions = runCatching { comp.getCaptionsEnabled() }.getOrNull()

        _state.update {
          it.copy(
            connectionState = ConnectionState.Connected,
            connectionError = null,
            powerState = initialPower,
            textInput = initialText,
            volumeLevel = initialVol,
            supportsAbsoluteVolume = initialVol != null,
            captionsEnabled = initialCaptions,
          )
        }

        // Persist fresh ephemeral port silently so cold starts are faster.
        if (device.companionPort != resolvedPort) {
          runCatching { deviceStore.saveDevice(device.copy(companionPort = resolvedPort)) }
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

      // Connect AirPlay 2 / MRP in parallel for live Now Playing + artwork.
      val airplayCreds = device.airplayCredentials
      if (!airplayCreds.isNullOrBlank()) {
        launch {
          runCatching {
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
              ap.nowPlaying.collect { np -> _state.update { it.copy(nowPlaying = np) } }
            }
          }
            .onFailure { ex -> Log.w(TAG, "AirPlay/MRP connect failed (non-fatal)", ex) }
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
          is CompanionSessionEvent.MediaControlFlagsChanged -> {
            val supportsVol = (event.flags and 0x0100L) != 0L
            if (supportsVol) {
              val vol = runCatching { comp.getVolume() }.getOrNull()
              _state.update {
                it.copy(supportsAbsoluteVolume = true, volumeLevel = vol ?: it.volumeLevel)
              }
            } else {
              _state.update { it.copy(supportsAbsoluteVolume = false) }
            }
          }
          is CompanionSessionEvent.Disconnected -> {
            Log.w(TAG, "Companion disconnected: ${event.reason}")
            _state.update {
              it.copy(
                connectionState = ConnectionState.Disconnected,
                connectionError = event.reason,
                textInput = null,
              )
            }
            // Auto-reconnect after brief backoff if this device is still selected.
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
    companionEventsJob?.cancel()
    airplayEventsJob?.cancel()
    companionEventsJob = null
    airplayEventsJob = null
    runCatching { companion?.close() }
    runCatching { airplay?.close() }
    companion = null
    airplay = null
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
    scope.launch { runCatching { comp.pressButton(button, holdMs) } }
  }

  fun hidCommand(down: Boolean, button: RemoteButton) {
    val comp = companion ?: return
    scope.launch { runCatching { comp.hidCommand(down, button) } }
  }

  fun touch(x: Int, y: Int, phase: TouchPhase) {
    val comp = companion ?: return
    scope.launch { runCatching { comp.touch(x, y, phase) } }
  }

  fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Long = 160L) {
    val comp = companion ?: return
    scope.launch { runCatching { comp.swipe(startX, startY, endX, endY, durationMs) } }
  }

  fun click() {
    val comp = companion ?: return
    scope.launch { runCatching { comp.click() } }
  }

  fun togglePower() {
    val comp = companion ?: return
    val awake = _state.value.powerState.isAwake
    scope.launch { runCatching { if (awake) comp.sleep() else comp.wake() } }
  }

  fun wake() {
    val comp = companion ?: return
    scope.launch { runCatching { comp.wake() } }
  }

  fun sleep() {
    val comp = companion ?: return
    scope.launch { runCatching { comp.sleep() } }
  }

  fun openControlCenter() {
    // Holding Home (TV) for ~800ms opens tvOS Control Center reliably across tvOS 17-27.
    pressButton(RemoteButton.Home, holdMs = 800L)
  }

  fun togglePlayPause() {
    scope.launch {
      val ap = airplay
      if (ap != null) {
        runCatching { ap.togglePlayPause() }
          .onFailure { runCatching { companion?.pressButton(RemoteButton.PlayPause) } }
      } else {
        runCatching { companion?.pressButton(RemoteButton.PlayPause) }
      }
    }
  }

  fun play() {
    scope.launch {
      runCatching { airplay?.play() }
        .onFailure { runCatching { companion?.pressButton(RemoteButton.PlayPause) } }
    }
  }

  fun pause() {
    scope.launch {
      runCatching { airplay?.pause() }
        .onFailure { runCatching { companion?.pressButton(RemoteButton.PlayPause) } }
    }
  }

  fun nextTrack() {
    scope.launch { runCatching { airplay?.nextTrack() } }
  }

  fun previousTrack() {
    scope.launch { runCatching { airplay?.previousTrack() } }
  }

  fun skipForward(seconds: Double = 10.0) {
    scope.launch {
      val comp = companion
      val ap = airplay
      if (ap != null) {
        runCatching { ap.skipForward(seconds.toFloat()) }
          .onFailure { runCatching { comp?.skipBy(seconds) } }
      } else {
        runCatching { comp?.skipBy(seconds) }
      }
    }
  }

  fun skipBackward(seconds: Double = 10.0) {
    scope.launch {
      val comp = companion
      val ap = airplay
      if (ap != null) {
        runCatching { ap.skipBackward(seconds.toFloat()) }
          .onFailure { runCatching { comp?.skipBy(-seconds) } }
      } else {
        runCatching { comp?.skipBy(-seconds) }
      }
    }
  }

  fun seekTo(seconds: Double) {
    scope.launch { runCatching { airplay?.seekTo(seconds) } }
  }

  fun volumeUp() {
    pressButton(RemoteButton.VolumeUp)
    refreshVolumeSoon()
  }

  fun volumeDown() {
    pressButton(RemoteButton.VolumeDown)
    refreshVolumeSoon()
  }

  fun setVolume(level: Float) {
    val comp = companion ?: return
    val clamped = level.coerceIn(0f, 1f)
    _state.update { it.copy(volumeLevel = clamped) }
    scope.launch { runCatching { comp.setVolume(clamped) } }
  }

  private fun refreshVolumeSoon() {
    val comp = companion ?: return
    if (!_state.value.supportsAbsoluteVolume) return
    scope.launch {
      delay(250)
      runCatching { comp.getVolume() }
        .getOrNull()
        ?.let { v -> _state.update { it.copy(volumeLevel = v) } }
    }
  }

  fun toggleCaptions() {
    val comp = companion ?: return
    val next = !(_state.value.captionsEnabled ?: false)
    _state.update { it.copy(captionsEnabled = next) }
    scope.launch { runCatching { comp.setCaptionsEnabled(next) } }
  }

  fun launchApp(bundleIdOrUrl: String) {
    val comp = companion ?: return
    scope.launch { runCatching { comp.launchApp(bundleIdOrUrl) } }
  }

  fun switchAccount(accountId: String) {
    val comp = companion ?: return
    scope.launch { runCatching { comp.switchAccount(accountId) } }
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
    scope.launch {
      runCatching { comp.textInputInsert(text) }
        .onSuccess {
          _state.update { st ->
            st.copy(textInput = st.textInput?.let { it.copy(text = it.text + text) })
          }
        }
    }
  }

  fun deleteBackward(count: Int) {
    if (count <= 0) return
    val comp = companion ?: return
    scope.launch {
      runCatching { comp.textInputDeleteBackward(count) }
        .onSuccess {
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
  }

  fun setText(text: String) {
    val comp = companion ?: return
    scope.launch {
      runCatching { comp.textInputSet(text) }
        .onSuccess {
          _state.update { st -> st.copy(textInput = st.textInput?.copy(text = text)) }
        }
    }
  }

  fun clearText() {
    val comp = companion ?: return
    scope.launch {
      runCatching { comp.textInputClear() }
        .onSuccess {
          _state.update { st -> st.copy(textInput = st.textInput?.copy(text = "")) }
        }
    }
  }

  fun submitText() {
    val comp = companion ?: return
    scope.launch { runCatching { comp.textInputSubmit() } }
  }

  companion object {
    private const val TAG = "AtvSessionManager"
  }
}
