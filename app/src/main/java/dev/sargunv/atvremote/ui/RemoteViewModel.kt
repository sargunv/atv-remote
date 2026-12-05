package dev.sargunv.atvremote.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.sargunv.atvremote.data.ActiveSessionSnapshot
import dev.sargunv.atvremote.data.AtvSessionManager
import dev.sargunv.atvremote.data.DiscoveredAppleTv
import dev.sargunv.atvremote.data.PairingHandle
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.SavedAppleTv
import dev.sargunv.atvremote.data.TouchPhase
import dev.sargunv.atvremote.data.UpNextEntry
import dev.sargunv.atvremote.data.UserSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
  private var activePairingHandle: PairingHandle? = null
  private var lastTextSessionId: String? = null

  val uiState: StateFlow<RemoteUiState> =
    combine(
        sessionManager.state,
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
    sessionManager.refreshSiriRemoteInfo()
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
    viewModelScope.launch {
      sessionManager.deviceStore.setActiveDeviceId(deviceId)
      sheetState.update { it.copy(devices = false) }
    }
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

  fun volumeDown() = sessionManager.volumeDown()

  fun setVolume(level: Float) = sessionManager.setVolume(level)

  fun toggleCaptions() = sessionManager.toggleCaptions()

  fun setCaptionsEnabled(enabled: Boolean) = sessionManager.setCaptionsEnabled(enabled)

  fun setReduceLoudSounds(enabled: Boolean) = sessionManager.setReduceLoudSounds(enabled)

  fun setSystemAppearanceLight(light: Boolean) = sessionManager.setSystemAppearanceLight(light)

  fun triggerScreensaver() = sessionManager.triggerScreensaver()

  fun refreshSiriRemoteInfo() = sessionManager.refreshSiriRemoteInfo()

  fun refreshUpNext(loadMore: Boolean = false) = sessionManager.refreshUpNext(loadMore)

  fun playUpNext(item: UpNextEntry) {
    sessionManager.playUpNext(item)
    sheetState.update { it.copy(apps = false) }
  }

  fun markUpNextAsWatched(mediaIdentifier: String) =
    sessionManager.markUpNextAsWatched(mediaIdentifier)

  fun removeFromUpNext(mediaIdentifier: String) = sessionManager.removeFromUpNext(mediaIdentifier)

  fun launchApp(bundleId: String) {
    sessionManager.launchApp(bundleId)
    sheetState.update { it.copy(apps = false) }
  }

  fun switchAccount(accountId: String) = sessionManager.switchAccount(accountId)

  fun refreshApps() = sessionManager.refreshAppsAndAccounts()

  fun insertText(text: String) = sessionManager.insertText(text)

  fun deleteBackward(count: Int) = sessionManager.deleteBackward(count)

  fun setText(text: String) = sessionManager.setText(text)

  fun clearText() = sessionManager.clearText()

  fun submitText() = sessionManager.submitText()

  fun startPairing(target: DiscoveredAppleTv) {
    val companionPort = target.companionPort
    if (companionPort == null) {
      pairingStep.value =
        PairingStep.Failed(target, "Companion Link port not yet discovered for ${target.name}.")
      return
    }
    viewModelScope.launch(Dispatchers.IO) {
      cancelPairingHandle()
      pairingStep.value = PairingStep.StartingCompanion(target)
      runCatching { sessionManager.backend.startCompanionPairing(target.host, companionPort) }
        .onSuccess { handle ->
          activePairingHandle = handle
          pairingStep.value = PairingStep.WaitingCompanionPin(target)
        }
        .onFailure { ex ->
          pairingStep.value =
            PairingStep.Failed(target, ex.message ?: "Could not start Companion pairing")
        }
    }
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
    viewModelScope.launch(Dispatchers.IO) {
      cancelPairingHandle()
      pairingStep.value = PairingStep.StartingAirPlay(target, device.companionCredentials)
      runCatching { sessionManager.backend.startAirPlayPairing(target.host, device.airplayPort) }
        .onSuccess { airplayHandle ->
          activePairingHandle = airplayHandle
          pairingStep.value = PairingStep.WaitingAirPlayPin(target, device.companionCredentials)
        }
        .onFailure { ex ->
          pairingStep.value =
            PairingStep.Failed(target, ex.message ?: "Could not start Now Playing pairing")
        }
    }
  }

  fun submitCompanionPin(pin: String) {
    val step = pairingStep.value as? PairingStep.WaitingCompanionPin ?: return
    val handle = activePairingHandle ?: return
    viewModelScope.launch(Dispatchers.IO) {
      pairingStep.value = step.copy(busy = true, error = null)
      runCatching { handle.finish(pin.trim(), sessionManager.clientName) }
        .onSuccess { companionCreds ->
          activePairingHandle = null
          val airplayPort = step.target.airplayPort ?: 7000
          pairingStep.value = PairingStep.StartingAirPlay(step.target, companionCreds)
          runCatching { sessionManager.backend.startAirPlayPairing(step.target.host, airplayPort) }
            .onSuccess { airplayHandle ->
              activePairingHandle = airplayHandle
              pairingStep.value = PairingStep.WaitingAirPlayPin(step.target, companionCreds)
            }
            .onFailure {
              // AirPlay pairing failed or unavailable — still save Companion pairing!
              savePairedDevice(step.target, companionCreds, null)
            }
        }
        .onFailure { ex ->
          pairingStep.value =
            step.copy(busy = false, error = ex.message ?: "Incorrect PIN or pairing failed")
        }
    }
  }

  fun submitAirPlayPin(pin: String) {
    val step = pairingStep.value as? PairingStep.WaitingAirPlayPin ?: return
    val handle = activePairingHandle ?: return
    viewModelScope.launch(Dispatchers.IO) {
      pairingStep.value = step.copy(busy = true, error = null)
      runCatching { handle.finish(pin.trim(), sessionManager.clientName) }
        .onSuccess { airplayCreds ->
          activePairingHandle = null
          savePairedDevice(step.target, step.companionCreds, airplayCreds)
        }
        .onFailure { ex ->
          pairingStep.value = step.copy(busy = false, error = ex.message ?: "Incorrect AirPlay PIN")
        }
    }
  }

  fun skipAirPlayPairing() {
    val step = pairingStep.value as? PairingStep.WaitingAirPlayPin ?: return
    viewModelScope.launch(Dispatchers.IO) {
      cancelPairingHandle()
      savePairedDevice(step.target, step.companionCreds, null)
    }
  }

  fun importCredentials(
    name: String,
    host: String,
    companionPort: Int?,
    airplayPort: Int,
    companionCreds: String,
    airplayCreds: String?,
    deviceId: String? = null,
    model: String? = null,
  ) {
    viewModelScope.launch {
      val trimmedComp = companionCreds.trim()
      val trimmedAir = airplayCreds?.trim()?.takeIf { it.isNotEmpty() }
      val device =
        SavedAppleTv(
          id = deviceId?.takeIf { it.isNotBlank() } ?: host.trim(),
          name = name.trim().ifEmpty { "Apple TV" },
          host = host.trim(),
          model = model,
          companionPort = companionPort,
          airplayPort = airplayPort,
          companionCredentials = trimmedComp,
          airplayCredentials = trimmedAir,
        )
      sessionManager.deviceStore.saveDevice(device)
      pairingStep.value = PairingStep.Idle
      sheetState.update { it.copy(devices = false) }
    }
  }

  fun cancelPairing() {
    viewModelScope.launch(Dispatchers.IO) {
      cancelPairingHandle()
      pairingStep.value = PairingStep.Idle
    }
  }

  private suspend fun savePairedDevice(
    target: DiscoveredAppleTv,
    companionCreds: String,
    airplayCreds: String?,
  ) {
    val device =
      SavedAppleTv(
        id = target.id,
        name = target.name,
        host = target.host,
        model = target.model,
        companionPort = target.companionPort,
        airplayPort = target.airplayPort ?: 7000,
        companionCredentials = companionCreds,
        airplayCredentials = airplayCreds,
      )
    sessionManager.deviceStore.saveDevice(device)
    pairingStep.value = PairingStep.Idle
    sheetState.update { it.copy(devices = false) }
  }

  private suspend fun cancelPairingHandle() {
    activePairingHandle?.let {
      try {
        it.cancel()
      } catch (_: Exception) {}
    }
    activePairingHandle = null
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
