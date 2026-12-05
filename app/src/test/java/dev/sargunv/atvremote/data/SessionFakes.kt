package dev.sargunv.atvremote.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Records protocol calls as `"<action> <host> [detail]"` lines in the order they happen. */
class FakeBackend : AtvProtocolBackend {
  val log = mutableListOf<String>()
  val companions = mutableListOf<FakeCompanion>()

  /** Milliseconds a Companion connect to a host takes. */
  var connectDelayMs: (host: String) -> Long = { 1_000 }

  /** A connect failure for a host and credentials, or null to succeed. */
  var connectFailure: (host: String, credentials: String) -> Exception? = { _, _ -> null }

  /** Configure the next sessions' data, keyed by host. */
  var configure: (FakeCompanion) -> Unit = {}

  fun companion(host: String): FakeCompanion = companions.last { it.host == host }

  override suspend fun connectCompanion(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): CompanionSession {
    log += "connect $host"
    try {
      delay(connectDelayMs(host))
    } catch (ex: CancellationException) {
      log += "cancel $host"
      throw ex
    }
    connectFailure(host, credentials)?.let {
      log += "fail $host"
      throw it
    }
    log += "connected $host"
    return FakeCompanion(host, port, credentials, log).also {
      configure(it)
      companions += it
    }
  }

  override suspend fun connectAirPlay(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): AirPlaySession {
    log += "airplay connected $host"
    return FakeAirPlay(host, log)
  }

  override suspend fun startCompanionPairing(host: String, port: Int): PairingHandle =
    error("not used")

  override suspend fun startAirPlayPairing(host: String, port: Int): PairingHandle =
    error("not used")
}

class FakeCompanion(
  val host: String,
  val port: Int,
  val credentials: String,
  private val log: MutableList<String>,
) : CompanionSession {
  private val eventFlow = MutableSharedFlow<CompanionSessionEvent>(extraBufferCapacity = 16)
  override val events: Flow<CompanionSessionEvent> = eventFlow

  var nowPlayingInfo: CompanionNowPlayingInfo? = null
  var apps: List<AppEntry> = emptyList()
  var upNext: UpNextPageData = UpNextPageData()
  var appListDelayMs: Long = 0

  fun emit(event: CompanionSessionEvent) {
    check(eventFlow.tryEmit(event))
  }

  fun drop() = emit(CompanionSessionEvent.Disconnected("dropped"))

  override suspend fun pressButton(button: RemoteButton, holdMs: Long) {
    log += "press $host $button"
  }

  override suspend fun hidCommand(down: Boolean, button: RemoteButton) {
    log += "hid $host $button ${if (down) "down" else "up"}"
  }

  override suspend fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long?) {}

  override suspend fun click() {}

  override suspend fun siriStart() {}

  override suspend fun siriAudio(opusData: ByteArray, gain: Float, packetSizes: List<Int>) {}

  override suspend fun siriStop() {}

  override suspend fun powerState(): PowerState = PowerState.Awake

  override suspend fun wake() {}

  override suspend fun sleep() {}

  override suspend fun appList(): List<AppEntry> {
    delay(appListDelayMs)
    return apps
  }

  override suspend fun launchApp(bundleIdOrUrl: String) {
    log += "launch $host $bundleIdOrUrl"
  }

  override suspend fun accountList(): List<UserAccountEntry> = emptyList()

  override suspend fun switchAccount(accountId: String) {}

  override suspend fun getVolume(): Float? = null

  override suspend fun setVolume(level: Float) {}

  override suspend fun skipBy(seconds: Double) {}

  override suspend fun toggleReduceLoudSounds(enabled: Boolean) {}

  override suspend fun toggleSystemAppearance(light: Boolean) {}

  override suspend fun fetchNowPlayingInfo(): CompanionNowPlayingInfo? = nowPlayingInfo

  override suspend fun fetchSupportedActions(): Boolean = false

  override suspend fun fetchUpNext(paginationToken: String?): UpNextPageData = upNext

  override suspend fun playMedia(identifier: String?, kind: Long?, url: String?) {}

  override suspend fun markAsWatched(mediaIdentifier: String) {}

  override suspend fun addToUpNext(mediaIdentifier: String) {}

  override suspend fun removeFromUpNext(mediaIdentifier: String) {}

  override suspend fun fetchSiriRemoteInfo(): SiriRemoteStatus? = null

  override suspend fun toggleFindingMode(enabled: Boolean) {}

  override suspend fun currentTextInput(): TextInputSession? = null

  override suspend fun textInputRefresh(): TextInputSession? = null

  override suspend fun textInputInsert(text: String) {}

  override suspend fun textInputDeleteBackward(count: Int) {}

  override suspend fun textInputSet(text: String) {}

  override suspend fun textInputClear() {}

  override suspend fun textInputSubmit() {}

  override suspend fun close() {
    log += "close $host"
  }
}

class FakeAirPlay(val host: String, private val log: MutableList<String>) : AirPlaySession {
  override val nowPlaying: Flow<NowPlayingState> = flow { awaitCancellation() }

  override suspend fun play() {
    log += "airplay play $host"
  }

  override suspend fun pause() {
    log += "airplay pause $host"
  }

  override suspend fun togglePlayPause() {}

  override suspend fun stop() {}

  override suspend fun nextTrack() {
    log += "airplay next $host"
  }

  override suspend fun previousTrack() {}

  override suspend fun skipForward(seconds: Float) {}

  override suspend fun skipBackward(seconds: Float) {}

  override suspend fun seekTo(seconds: Double) {}

  override suspend fun setVolume(level: Float) {}

  override suspend fun requestArtwork(width: Int, height: Int) {}

  override suspend fun close() {
    log += "airplay close $host"
  }
}

/** In-memory [DeviceStore] with the same selection rules as [EncryptedDeviceStore]. */
class FakeDeviceStore(vararg devices: SavedAppleTv, activeDeviceId: String? = null) : DeviceStore {
  private val devicesFlow = MutableStateFlow(devices.toList())
  private val settingsFlow = MutableStateFlow(UserSettings(activeDeviceId = activeDeviceId))
  override val savedDevices: StateFlow<List<SavedAppleTv>> = devicesFlow
  override val settings: StateFlow<UserSettings> = settingsFlow

  fun device(id: String): SavedAppleTv = devicesFlow.value.single { it.id == id }

  override suspend fun saveDevice(device: SavedAppleTv) {
    devicesFlow.update { list -> list.filterNot { it.id == device.id } + device }
    settingsFlow.update { it.copy(activeDeviceId = device.id) }
  }

  override suspend fun updateDevice(deviceId: String, transform: (SavedAppleTv) -> SavedAppleTv) {
    devicesFlow.update { list -> list.map { if (it.id == deviceId) transform(it) else it } }
  }

  override suspend fun removeDevice(deviceId: String) {
    devicesFlow.update { list -> list.filterNot { it.id == deviceId } }
    settingsFlow.update {
      if (it.activeDeviceId == deviceId) {
        it.copy(activeDeviceId = devicesFlow.value.firstOrNull()?.id)
      } else {
        it
      }
    }
  }

  override suspend fun setActiveDeviceId(deviceId: String) {
    settingsFlow.update { it.copy(activeDeviceId = deviceId) }
  }

  override suspend fun setHapticsEnabled(enabled: Boolean) {}

  override suspend fun setBackgroundServiceEnabled(enabled: Boolean) {}

  override suspend fun setInterceptSystemBack(enabled: Boolean) {}
}

class FakeDiscovery(vararg devices: DiscoveredAppleTv) : AppleTvDiscovery {
  override val devices = MutableStateFlow(devices.toList())

  override fun start() {}

  override fun stop() {}
}

fun tv(
  id: String,
  companionPort: Int? = 49153,
  credentials: String = "creds-$id",
  airplayCredentials: String? = null,
) =
  SavedAppleTv(
    id = id,
    name = id,
    host = "host-$id",
    companionPort = companionPort,
    companionCredentials = credentials,
    airplayCredentials = airplayCredentials,
  )

fun discovered(device: SavedAppleTv, companionPort: Int?) =
  DiscoveredAppleTv(
    id = device.id,
    name = device.name,
    host = device.host,
    companionPort = companionPort,
  )
