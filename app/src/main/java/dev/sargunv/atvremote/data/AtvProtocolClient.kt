package dev.sargunv.atvremote.data

import kotlinx.coroutines.flow.Flow

sealed interface CompanionSessionEvent {
  data class PowerStateChanged(val state: PowerState) : CompanionSessionEvent

  data class TextInputStarted(val session: TextInputSession) : CompanionSessionEvent

  data class TextInputUpdated(val session: TextInputSession) : CompanionSessionEvent

  data object TextInputStopped : CompanionSessionEvent

  data object SiriEndpoint : CompanionSessionEvent

  data class NowPlayingUpdated(val info: CompanionNowPlayingInfo) : CompanionSessionEvent

  data class SupportedActionsChanged(val guideSupported: Boolean) : CompanionSessionEvent

  data class SiriRemoteInfoUpdated(val info: SiriRemoteStatus) : CompanionSessionEvent

  data class MediaControlFlagsChanged(val flags: Long) : CompanionSessionEvent

  data class Disconnected(val reason: String) : CompanionSessionEvent
}

interface CompanionSession {
  val events: Flow<CompanionSessionEvent>

  suspend fun pressButton(button: RemoteButton, holdMs: Long = 30L)

  suspend fun hidCommand(down: Boolean, button: RemoteButton)

  suspend fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long? = null)

  suspend fun click()

  suspend fun siriStart()

  suspend fun siriAudio(opusData: ByteArray, gain: Float, packetSizes: List<Int>)

  suspend fun siriStop()

  suspend fun powerState(): PowerState

  suspend fun wake()

  suspend fun sleep()

  suspend fun appList(): List<AppEntry>

  suspend fun launchApp(bundleIdOrUrl: String)

  suspend fun accountList(): List<UserAccountEntry>

  suspend fun switchAccount(accountId: String)

  suspend fun getVolume(): Float?

  suspend fun setVolume(level: Float)

  suspend fun skipBy(seconds: Double)

  suspend fun getCaptionsEnabled(): Boolean?

  suspend fun setCaptionsEnabled(enabled: Boolean)

  suspend fun toggleReduceLoudSounds(enabled: Boolean)

  suspend fun toggleSystemAppearance(light: Boolean)

  suspend fun fetchNowPlayingInfo(): CompanionNowPlayingInfo?

  suspend fun fetchSupportedActions(): Boolean

  suspend fun fetchUpNext(paginationToken: String? = null): UpNextPageData

  suspend fun playMedia(identifier: String? = null, kind: Long? = null, url: String? = null)

  suspend fun markAsWatched(mediaIdentifier: String)

  suspend fun addToUpNext(mediaIdentifier: String)

  suspend fun removeFromUpNext(mediaIdentifier: String)

  suspend fun fetchSiriRemoteInfo(): SiriRemoteStatus?

  suspend fun toggleFindingMode(enabled: Boolean)

  suspend fun currentTextInput(): TextInputSession?

  suspend fun textInputRefresh(): TextInputSession?

  suspend fun textInputInsert(text: String)

  suspend fun textInputDeleteBackward(count: Int)

  suspend fun textInputSet(text: String)

  suspend fun textInputClear()

  suspend fun textInputSubmit()

  suspend fun close()
}

interface AirPlaySession {
  val nowPlaying: Flow<NowPlayingState>

  suspend fun play()

  suspend fun pause()

  suspend fun togglePlayPause()

  suspend fun stop()

  suspend fun nextTrack()

  suspend fun previousTrack()

  suspend fun skipForward(seconds: Float = 10f)

  suspend fun skipBackward(seconds: Float = 10f)

  suspend fun seekTo(seconds: Double)

  suspend fun setVolume(level: Float)

  suspend fun requestArtwork(width: Int = 600, height: Int = 600)

  suspend fun close()
}

interface PairingHandle {
  suspend fun finish(pin: String, clientName: String): String

  suspend fun cancel()
}

interface AtvProtocolBackend {
  suspend fun startCompanionPairing(host: String, port: Int): PairingHandle

  suspend fun startAirPlayPairing(host: String, port: Int): PairingHandle

  suspend fun connectCompanion(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): CompanionSession

  suspend fun connectAirPlay(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): AirPlaySession
}
