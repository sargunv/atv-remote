package dev.sargunv.atvremote.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.sargunv.atvremote.data.ActiveSessionSnapshot
import dev.sargunv.atvremote.data.AtvSessionManager
import dev.sargunv.atvremote.data.ConnectionState
import dev.sargunv.atvremote.data.DiscoveredAppleTv
import dev.sargunv.atvremote.data.PairingHandle
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.SavedAppleTv
import dev.sargunv.atvremote.data.TouchPhase
import dev.sargunv.atvremote.data.UpNextEntry
import dev.sargunv.atvremote.data.UserSettings
import dev.sargunv.atvremote.data.pairingErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "RemoteViewModel"

sealed interface PairingStep {
  data object Idle : PairingStep

  data class StartingCompanion(val target: DiscoveredAppleTv) : PairingStep

  data class WaitingCompanionPin(
    val target: DiscoveredAppleTv,
    val busy: Boolean = false,
    val error: String? = null,
  ) : PairingStep

  data class StartingAirPlay(
    val target: DiscoveredAppleTv,
    val companionCreds: String,
  ) : PairingStep

  data class WaitingAirPlayPin(
    val target: DiscoveredAppleTv,
    val companionCreds: String,
    val busy: Boolean = false,
    val error: String? = null,
  ) : PairingStep

  data class Failed(val target: DiscoveredAppleTv, val message: String) : PairingStep
}

data class RemoteUiState(
  val session: ActiveSessionSnapshot = ActiveSessionSnapshot(),
  val savedDevices: List<SavedAppleTv> = emptyList(),
  val discoveredDevices: List<DiscoveredAppleTv> = emptyList(),
  val settings: UserSettings = UserSettings(),
  val showDeviceSheet: Boolean = false,
  val showAppsSheet: Boolean = false,
  val showControlsSheet: Boolean = false,
  val showKeyboardSheet: Boolean = false,
  val showNowPlayingSheet: Boolean = false,
  val pairingStep: PairingStep = PairingStep.Idle,
)

class RemoteViewModel(private val sessionManager: AtvSessionManager) : ViewModel() {
  private val sheetState = MutableStateFlow(SheetFlags())
  private val pairingStep = MutableStateFlow<PairingStep>(PairingStep.Idle)
  private var lastTextSessionId: String? = null

  // Pairing runs one step at a time. Each step cancels the previous one, so a cancelled or
  // restarted pairing can't come back and overwrite the dialog. Only touched on the main thread.
  private var pairingJob: Job? = null
  private var pairingHandle: PairingHandle? = null

  /**
   * The Siri microphone level, separate from [uiState] because it changes with every 20 ms audio
   * packet and only the Siri indicators need it.
   */
  val siriAudioLevel: StateFlow<Float> =
    sessionManager.state
      .map { it.siriAudioLevel }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0f)

  val uiState: StateFlow<RemoteUiState> =
    combine(
        sessionManager.state.map { it.copy(siriAudioLevel = 0f) },
        sessionManager.deviceStore.savedDevices,
        sessionManager.discovery.devices,
        sessionManager.deviceStore.settings,
        combine(sheetState, pairingStep, ::Pair),
      ) { session, saved, discovered, settings, (sheets, pairing) ->
        RemoteUiState(
          session = session,
          savedDevices = saved,
          discoveredDevices = discovered,
          settings = settings,
          showDeviceSheet = sheets.devices,
          showAppsSheet = sheets.apps,
          showControlsSheet = sheets.controls,
          showKeyboardSheet = sheets.keyboard,
          showNowPlayingSheet = sheets.nowPlaying,
          pairingStep = pairing,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RemoteUiState(),
      )

  init {
    viewModelScope.launch {
      sessionManager.state.collect { snapshot ->
        val newId = snapshot.textInput?.sessionUuidHex
        if (newId != null && newId != lastTextSessionId) {
          lastTextSessionId = newId
          sheetState.update { it.copy(keyboard = true) }
        } else if (newId == null && lastTextSessionId != null) {
          // Always dismiss the phone keyboard when Apple TV finishes/dismisses the text field
          // (matches iPhone behavior and prevents stale/unmasked input lingering on screen).
          lastTextSessionId = null
          sheetState.update { it.copy(keyboard = false) }
        }
      }
    }
  }

  fun openDeviceSheet() = sheetState.update { it.copy(devices = true) }

  fun closeDeviceSheet() = sheetState.update { it.copy(devices = false) }

  fun openAppsSheet() {
    sheetState.update { it.copy(apps = true) }
    if (sessionManager.state.value.apps.isEmpty()) {
      sessionManager.refreshAppsAndAccounts()
    }
    if (sessionManager.state.value.upNextItems.isEmpty()) {
      sessionManager.refreshUpNext(loadMore = false)
    }
  }

  fun closeAppsSheet() = sheetState.update { it.copy(apps = false) }

  fun openControlsSheet() {
    sheetState.update { it.copy(controls = true) }
    if (sessionManager.state.value.siriRemoteInfo == null) {
      sessionManager.refreshSiriRemoteInfo()
    }
  }

  fun closeControlsSheet() = sheetState.update { it.copy(controls = false) }

  fun openKeyboardSheet() {
    sheetState.update { it.copy(keyboard = true) }
    sessionManager.refreshTextInput()
  }

  fun closeKeyboardSheet() {
    sheetState.update { it.copy(keyboard = false) }
  }

  fun openNowPlayingSheet() = sheetState.update { it.copy(nowPlaying = true) }

  fun closeNowPlayingSheet() = sheetState.update { it.copy(nowPlaying = false) }

  fun selectDevice(deviceId: String) {
    viewModelScope.launch { sessionManager.deviceStore.setActiveDeviceId(deviceId) }
  }

  fun removeDevice(deviceId: String) {
    viewModelScope.launch { sessionManager.deviceStore.removeDevice(deviceId) }
  }

  fun setHapticsEnabled(enabled: Boolean) {
    viewModelScope.launch { sessionManager.deviceStore.setHapticsEnabled(enabled) }
  }

  fun setBackgroundServiceEnabled(enabled: Boolean) {
    viewModelScope.launch { sessionManager.deviceStore.setBackgroundServiceEnabled(enabled) }
  }

  fun setInterceptSystemBack(enabled: Boolean) {
    viewModelScope.launch { sessionManager.deviceStore.setInterceptSystemBack(enabled) }
  }

  fun reconnect() = sessionManager.reconnect()

  fun pressButton(button: RemoteButton, holdMs: Long = 30L) =
    sessionManager.pressButton(button, holdMs)

  fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long? = null) =
    sessionManager.touch(x, y, phase, timestampNs)

  fun click() = sessionManager.click()

  fun startSiri() = sessionManager.startSiri()

  fun stopSiri() = sessionManager.stopSiri()

  fun togglePower() = sessionManager.togglePower()

  fun openControlCenter() = sessionManager.openControlCenter()

  fun togglePlayPause() = sessionManager.togglePlayPause()

  fun nextTrack() = sessionManager.nextTrack()

  fun previousTrack() = sessionManager.previousTrack()

  fun skipForward() = sessionManager.skipForward(10.0)

  fun skipBackward() = sessionManager.skipBackward(10.0)

  fun seekTo(seconds: Double) = sessionManager.seekTo(seconds)

  fun volumeUp() = sessionManager.volumeUp()

  /** Send a hardware volume key to the Apple TV. Returns false when not connected. */
  fun onVolumeKey(up: Boolean): Boolean {
    if (uiState.value.session.connectionState != ConnectionState.Connected) return false
    if (up) volumeUp() else volumeDown()
    return true
  }

  fun volumeDown() = sessionManager.volumeDown()

  fun setVolume(level: Float) = sessionManager.setVolume(level)

  fun setReduceLoudSounds(enabled: Boolean) = sessionManager.setReduceLoudSounds(enabled)

  fun setSystemAppearanceLight(light: Boolean) = sessionManager.setSystemAppearanceLight(light)

  fun triggerScreensaver() = sessionManager.triggerScreensaver()

  fun refreshSiriRemoteInfo() = sessionManager.refreshSiriRemoteInfo()

  fun refreshUpNext(loadMore: Boolean = false) = sessionManager.refreshUpNext(loadMore)

  fun playUpNext(item: UpNextEntry) = sessionManager.playUpNext(item)

  fun markUpNextAsWatched(mediaIdentifier: String) =
    sessionManager.markUpNextAsWatched(mediaIdentifier)

  fun removeFromUpNext(mediaIdentifier: String) = sessionManager.removeFromUpNext(mediaIdentifier)

  fun launchApp(bundleId: String) = sessionManager.launchApp(bundleId)

  fun switchAccount(accountId: String) = sessionManager.switchAccount(accountId)

  fun refreshApps() = sessionManager.refreshAppsAndAccounts()

  fun insertText(text: String) = sessionManager.insertText(text)

  fun deleteBackward(count: Int) = sessionManager.deleteBackward(count)

  fun setText(text: String) = sessionManager.setText(text)

  fun clearText() = sessionManager.clearText()

  fun submitText() = sessionManager.submitText()

  fun startPairing(target: DiscoveredAppleTv) {
    if (target.companionPort == null) {
      pairingStep.value =
        PairingStep.Failed(target, "Companion Link port not yet discovered for ${target.name}.")
      return
    }
    runPairing { pairCompanion(target) }
  }

  fun startNowPlayingPairing(device: SavedAppleTv) {
    val target =
      DiscoveredAppleTv(
        id = device.id,
        name = device.name,
        host = device.host,
        model = device.model,
        companionPort = device.companionPort,
        airplayPort = device.airplayPort,
      )
    runPairing { pairAirPlay(target, device.companionCredentials, companionOnlyOnFailure = false) }
  }

  fun submitCompanionPin(pin: String) {
    val step = pairingStep.value as? PairingStep.WaitingCompanionPin ?: return
    val handle = pairingHandle ?: return
    runPairing(closeHandle = false) {
      pairingStep.value = step.copy(busy = true, error = null)
      val companionCreds =
        try {
          handle.finish(pin.trim(), sessionManager.clientName)
        } catch (ex: CancellationException) {
          throw ex
        } catch (ex: Exception) {
          Log.w(TAG, "Companion pairing failed", ex)
          // The Apple TV ends a pairing attempt after a wrong PIN, so start over with a new code.
          pairingHandle = null
          pairCompanion(step.target, error = ex.pairingErrorMessage("Pairing failed. Try again."))
          return@runPairing
        }
      pairingHandle = null
      pairAirPlay(step.target, companionCreds, companionOnlyOnFailure = true)
    }
  }

  fun submitAirPlayPin(pin: String) {
    val step = pairingStep.value as? PairingStep.WaitingAirPlayPin ?: return
    val handle = pairingHandle ?: return
    runPairing(closeHandle = false) {
      pairingStep.value = step.copy(busy = true, error = null)
      val airplayCreds =
        try {
          handle.finish(pin.trim(), sessionManager.clientName)
        } catch (ex: CancellationException) {
          throw ex
        } catch (ex: Exception) {
          Log.w(TAG, "AirPlay pairing failed", ex)
          pairingHandle = null
          pairAirPlay(
            step.target,
            step.companionCreds,
            companionOnlyOnFailure = false,
            error = ex.pairingErrorMessage("Pairing failed. Try again."),
          )
          return@runPairing
        }
      pairingHandle = null
      savePairedDevice(step.target, step.companionCreds, airplayCreds)
    }
  }

  fun skipAirPlayPairing() {
    val step = pairingStep.value as? PairingStep.WaitingAirPlayPin ?: return
    runPairing { savePairedDevice(step.target, step.companionCreds, null) }
  }

  fun cancelPairing() {
    runPairing { pairingStep.value = PairingStep.Idle }
  }

  /** Cancel the current pairing step and run [block] as the next one. */
  private fun runPairing(closeHandle: Boolean = true, block: suspend () -> Unit) {
    pairingJob?.cancel()
    pairingJob = viewModelScope.launch {
      if (closeHandle) closePairingHandle()
      block()
    }
  }

  private suspend fun pairCompanion(target: DiscoveredAppleTv, error: String? = null) {
    val port = target.companionPort ?: return
    pairingStep.value = PairingStep.StartingCompanion(target)
    try {
      pairingHandle = sessionManager.backend.startCompanionPairing(target.host, port)
      pairingStep.value = PairingStep.WaitingCompanionPin(target, error = error)
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.w(TAG, "Companion pairing start failed", ex)
      pairingStep.value =
        PairingStep.Failed(target, ex.pairingErrorMessage("Couldn't start pairing."))
    }
  }

  /**
   * Start AirPlay pairing for Now Playing. When it can't start right after Companion pairing
   * ([companionOnlyOnFailure]), save the device with Companion only rather than lose that pairing.
   */
  private suspend fun pairAirPlay(
    target: DiscoveredAppleTv,
    companionCreds: String,
    companionOnlyOnFailure: Boolean,
    error: String? = null,
  ) {
    pairingStep.value = PairingStep.StartingAirPlay(target, companionCreds)
    try {
      pairingHandle =
        sessionManager.backend.startAirPlayPairing(target.host, target.airplayPort ?: 7000)
      pairingStep.value = PairingStep.WaitingAirPlayPin(target, companionCreds, error = error)
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      Log.w(TAG, "AirPlay pairing start failed", ex)
      if (companionOnlyOnFailure) {
        savePairedDevice(target, companionCreds, null)
      } else {
        pairingStep.value =
          PairingStep.Failed(target, ex.pairingErrorMessage("Couldn't start Now Playing pairing."))
      }
    }
  }

  private suspend fun savePairedDevice(
    target: DiscoveredAppleTv,
    companionCreds: String,
    airplayCreds: String?,
  ) {
    sessionManager.deviceStore.saveDevice(
      SavedAppleTv(
        id = target.id,
        name = target.name,
        host = target.host,
        model = target.model,
        companionPort = target.companionPort,
        airplayPort = target.airplayPort ?: 7000,
        companionCredentials = companionCreds,
        airplayCredentials = airplayCreds,
      ),
    )
    pairingStep.value = PairingStep.Idle
    sheetState.update { it.copy(devices = false) }
  }

  private suspend fun closePairingHandle() {
    val handle = pairingHandle ?: return
    pairingHandle = null
    try {
      handle.cancel()
    } catch (ex: CancellationException) {
      throw ex
    } catch (_: Exception) {}
  }

  private data class SheetFlags(
    val devices: Boolean = false,
    val apps: Boolean = false,
    val controls: Boolean = false,
    val keyboard: Boolean = false,
    val nowPlaying: Boolean = false,
  )

  class Factory(private val sessionManager: AtvSessionManager) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
      RemoteViewModel(sessionManager) as T
  }
}
