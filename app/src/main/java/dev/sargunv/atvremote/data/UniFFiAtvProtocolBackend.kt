package dev.sargunv.atvremote.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import uniffi.atv_ffi.FfiAirPlayClient
import uniffi.atv_ffi.FfiAirPlayPairing
import uniffi.atv_ffi.FfiCompanionClient
import uniffi.atv_ffi.FfiCompanionEvent
import uniffi.atv_ffi.FfiCompanionNowPlaying
import uniffi.atv_ffi.FfiCompanionPairing
import uniffi.atv_ffi.FfiKeyboardType
import uniffi.atv_ffi.FfiNowPlaying
import uniffi.atv_ffi.FfiPlaybackState
import uniffi.atv_ffi.FfiPowerState
import uniffi.atv_ffi.FfiRemoteButton
import uniffi.atv_ffi.FfiReturnKeyType
import uniffi.atv_ffi.FfiSiriRemoteInfo
import uniffi.atv_ffi.FfiTextInputSession
import uniffi.atv_ffi.FfiTouchPhase
import uniffi.atv_ffi.FfiUpNextItem
import uniffi.atv_ffi.FfiUpNextPage
import uniffi.atv_ffi.connectAirplay
import uniffi.atv_ffi.connectCompanion as ffiConnectCompanion
import uniffi.atv_ffi.startAirplayPairing
import uniffi.atv_ffi.startCompanionPairing as ffiStartCompanionPairing

/** Production [AtvProtocolBackend] backed by `domusd`'s pure-Rust `atv` crate via UniFFI. */
class UniFFiAtvProtocolBackend : AtvProtocolBackend {
  override suspend fun startCompanionPairing(host: String, port: Int): PairingHandle {
    val handle = ffiStartCompanionPairing(host, port.toUShort())
    return CompanionPairingHandle(handle)
  }

  override suspend fun startAirPlayPairing(host: String, port: Int): PairingHandle {
    val handle = startAirplayPairing(host, port.toUShort())
    return AirPlayPairingHandle(handle)
  }

  override suspend fun connectCompanion(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): CompanionSession {
    val client = ffiConnectCompanion(host, port.toUShort(), credentials, clientName)
    return UniFFiCompanionSession(client)
  }

  override suspend fun connectAirPlay(
    host: String,
    port: Int,
    credentials: String,
    clientName: String,
  ): AirPlaySession {
    val client = connectAirplay(host, port.toUShort(), credentials, clientName)
    return UniFFiAirPlaySession(client)
  }
}

private class CompanionPairingHandle(private val inner: FfiCompanionPairing) : PairingHandle {
  override suspend fun finish(pin: String, clientName: String): String =
    inner.finish(pin, clientName)

  override suspend fun cancel() {
    inner.cancel()
    inner.close()
  }
}

private class AirPlayPairingHandle(private val inner: FfiAirPlayPairing) : PairingHandle {
  override suspend fun finish(pin: String, clientName: String): String =
    inner.finish(pin, clientName)

  override suspend fun cancel() {
    inner.cancel()
    inner.close()
  }
}

private class UniFFiCompanionSession(private val inner: FfiCompanionClient) : CompanionSession {
  override val events: Flow<CompanionSessionEvent> = flow {
    while (true) {
      val ev = inner.nextEvent() ?: break
      when (ev) {
        is FfiCompanionEvent.PowerState ->
          emit(CompanionSessionEvent.PowerStateChanged(ev.state.toDomain()))
        is FfiCompanionEvent.MediaControlFlags ->
          emit(CompanionSessionEvent.MediaControlFlagsChanged(ev.flags.toLong()))
        is FfiCompanionEvent.TextInputStarted ->
          emit(CompanionSessionEvent.TextInputStarted(ev.session.toDomain()))
        is FfiCompanionEvent.TextInputUpdated ->
          emit(CompanionSessionEvent.TextInputUpdated(ev.session.toDomain()))
        FfiCompanionEvent.TextInputStopped -> emit(CompanionSessionEvent.TextInputStopped)
        FfiCompanionEvent.SiriEndpoint -> emit(CompanionSessionEvent.SiriEndpoint)
        is FfiCompanionEvent.NowPlayingUpdated ->
          emit(CompanionSessionEvent.NowPlayingUpdated(ev.info.toDomain()))
        is FfiCompanionEvent.SupportedActions ->
          emit(CompanionSessionEvent.SupportedActionsChanged(ev.guideSupported))
        is FfiCompanionEvent.SiriRemoteInfoUpdated ->
          emit(CompanionSessionEvent.SiriRemoteInfoUpdated(ev.info.toDomain()))
        is FfiCompanionEvent.Disconnected -> {
          emit(CompanionSessionEvent.Disconnected(ev.reason))
          break
        }
      }
    }
  }

  override suspend fun pressButton(button: RemoteButton, holdMs: Long) {
    inner.pressButton(button.toFfi(), holdMs.coerceAtLeast(1L).toULong())
  }

  override suspend fun hidCommand(down: Boolean, button: RemoteButton) {
    inner.hidCommand(down, button.toFfi())
  }

  override suspend fun touch(x: Int, y: Int, phase: TouchPhase, timestampNs: Long?) {
    val cx = x.coerceIn(0, 1000).toUShort()
    val cy = y.coerceIn(0, 1000).toUShort()
    if (timestampNs != null && timestampNs >= 0L) {
      inner.touchAt(cx, cy, phase.toFfi(), timestampNs.toULong())
    } else {
      inner.touch(cx, cy, phase.toFfi())
    }
  }

  override suspend fun click() {
    inner.click()
  }

  override suspend fun siriStart() {
    inner.siriStart()
  }

  override suspend fun siriAudio(opusData: ByteArray, gain: Float, packetSizes: List<Int>) {
    inner.siriAudio(opusData, gain, packetSizes.map { it.toUInt() })
  }

  override suspend fun siriStop() {
    inner.siriStop()
  }

  override suspend fun powerState(): PowerState = inner.powerState().toDomain()

  override suspend fun wake() = inner.wake()

  override suspend fun sleep() = inner.sleep()

  override suspend fun appList(): List<AppEntry> =
    inner.appList().map {
      AppEntry(bundleId = it.bundleId, name = it.name, iconBytes = it.iconData)
    }

  override suspend fun launchApp(bundleIdOrUrl: String) = inner.launchApp(bundleIdOrUrl)

  override suspend fun accountList(): List<UserAccountEntry> =
    inner.accountList().map { UserAccountEntry(accountId = it.accountId, name = it.name) }

  override suspend fun switchAccount(accountId: String) = inner.switchAccount(accountId)

  override suspend fun getVolume(): Float? = runCatching { inner.getVolume() }.getOrNull()

  override suspend fun setVolume(level: Float) = inner.setVolume(level)

  override suspend fun skipBy(seconds: Double) = inner.skipBy(seconds)

  override suspend fun getCaptionsEnabled(): Boolean? = runCatching {
    inner.getCaptionsEnabled()
  }
    .getOrNull()

  override suspend fun setCaptionsEnabled(enabled: Boolean) = inner.setCaptionsEnabled(enabled)

  override suspend fun toggleReduceLoudSounds(enabled: Boolean) =
    inner.toggleReduceLoudSounds(enabled)

  override suspend fun toggleSystemAppearance(light: Boolean) = inner.toggleSystemAppearance(light)

  override suspend fun fetchNowPlayingInfo(): CompanionNowPlayingInfo? =
    inner.fetchNowPlayingInfo()?.toDomain()

  override suspend fun fetchSupportedActions(): Boolean = inner.fetchSupportedActions()

  override suspend fun fetchUpNext(paginationToken: String?): UpNextPageData =
    inner.fetchUpNext(paginationToken).toDomain()

  override suspend fun playMedia(identifier: String?, kind: Long?, url: String?) =
    inner.playMedia(identifier, kind?.toULong(), url)

  override suspend fun markAsWatched(mediaIdentifier: String) = inner.markAsWatched(mediaIdentifier)

  override suspend fun addToUpNext(mediaIdentifier: String) = inner.addToUpNext(mediaIdentifier)

  override suspend fun removeFromUpNext(mediaIdentifier: String) =
    inner.removeFromUpNext(mediaIdentifier)

  override suspend fun fetchSiriRemoteInfo(): SiriRemoteStatus? =
    inner.fetchSiriRemoteInfo()?.toDomain()

  override suspend fun toggleFindingMode(enabled: Boolean) = inner.toggleFindingMode(enabled)

  override suspend fun currentTextInput(): TextInputSession? = inner.currentTextInput()?.toDomain()

  override suspend fun textInputRefresh(): TextInputSession? = inner.textInputRefresh()?.toDomain()

  override suspend fun textInputInsert(text: String) = inner.textInputInsert(text)

  override suspend fun textInputDeleteBackward(count: Int) {
    if (count > 0) inner.textInputDeleteBackward(count.toUInt())
  }

  override suspend fun textInputSet(text: String) = inner.textInputSet(text)

  override suspend fun textInputClear() = inner.textInputClear()

  override suspend fun textInputSubmit() = inner.textInputSubmit()

  override suspend fun close() {
    inner.disconnect()
    inner.close()
  }
}

private class UniFFiAirPlaySession(private val inner: FfiAirPlayClient) : AirPlaySession {
  override val nowPlaying: Flow<NowPlayingState> = flow {
    while (true) {
      val np = inner.nextNowPlaying() ?: break
      emit(np.toDomain())
    }
  }

  override suspend fun play() = inner.play()

  override suspend fun pause() = inner.pause()

  override suspend fun togglePlayPause() = inner.togglePlayPause()

  override suspend fun stop() = inner.stop()

  override suspend fun nextTrack() = inner.nextTrack()

  override suspend fun previousTrack() = inner.previousTrack()

  override suspend fun skipForward(seconds: Float) = inner.skipForward(seconds)

  override suspend fun skipBackward(seconds: Float) = inner.skipBackward(seconds)

  override suspend fun seekTo(seconds: Double) = inner.seekTo(seconds)

  override suspend fun setVolume(level: Float) = inner.setVolume(level)

  override suspend fun requestArtwork(width: Int, height: Int) {
    inner.requestArtwork(width.toDouble(), height.toDouble())
  }

  override suspend fun close() {
    inner.disconnect()
    inner.close()
  }
}

private fun RemoteButton.toFfi(): FfiRemoteButton =
  when (this) {
    RemoteButton.Up -> FfiRemoteButton.UP
    RemoteButton.Down -> FfiRemoteButton.DOWN
    RemoteButton.Left -> FfiRemoteButton.LEFT
    RemoteButton.Right -> FfiRemoteButton.RIGHT
    RemoteButton.Menu -> FfiRemoteButton.MENU
    RemoteButton.Select -> FfiRemoteButton.SELECT
    RemoteButton.Home -> FfiRemoteButton.HOME
    RemoteButton.VolumeUp -> FfiRemoteButton.VOLUME_UP
    RemoteButton.VolumeDown -> FfiRemoteButton.VOLUME_DOWN
    RemoteButton.Siri -> FfiRemoteButton.SIRI
    RemoteButton.Screensaver -> FfiRemoteButton.SCREENSAVER
    RemoteButton.Sleep -> FfiRemoteButton.SLEEP
    RemoteButton.Wake -> FfiRemoteButton.WAKE
    RemoteButton.PlayPause -> FfiRemoteButton.PLAY_PAUSE
    RemoteButton.ChannelIncrement -> FfiRemoteButton.CHANNEL_INCREMENT
    RemoteButton.ChannelDecrement -> FfiRemoteButton.CHANNEL_DECREMENT
    RemoteButton.Guide -> FfiRemoteButton.GUIDE
    RemoteButton.PageUp -> FfiRemoteButton.PAGE_UP
    RemoteButton.PageDown -> FfiRemoteButton.PAGE_DOWN
  }

private fun TouchPhase.toFfi(): FfiTouchPhase =
  when (this) {
    TouchPhase.Press -> FfiTouchPhase.PRESS
    TouchPhase.Hold -> FfiTouchPhase.HOLD
    TouchPhase.Release -> FfiTouchPhase.RELEASE
    TouchPhase.Click -> FfiTouchPhase.CLICK
  }

private fun FfiPowerState.toDomain(): PowerState =
  when (this) {
    FfiPowerState.UNKNOWN -> PowerState.Unknown
    FfiPowerState.ASLEEP -> PowerState.Asleep
    FfiPowerState.SCREENSAVER -> PowerState.Screensaver
    FfiPowerState.AWAKE -> PowerState.Awake
    FfiPowerState.IDLE -> PowerState.Idle
  }

private fun FfiPlaybackState.toDomain(): PlaybackState =
  when (this) {
    FfiPlaybackState.IDLE -> PlaybackState.Idle
    FfiPlaybackState.PLAYING -> PlaybackState.Playing
    FfiPlaybackState.PAUSED -> PlaybackState.Paused
    FfiPlaybackState.STOPPED -> PlaybackState.Stopped
    FfiPlaybackState.SEEKING -> PlaybackState.Seeking
  }

private fun FfiKeyboardType.toDomain(): TvKeyboardType =
  when (this) {
    FfiKeyboardType.DEFAULT -> TvKeyboardType.Default
    FfiKeyboardType.ASCII_CAPABLE -> TvKeyboardType.AsciiCapable
    FfiKeyboardType.NUMBERS_AND_PUNCTUATION -> TvKeyboardType.NumbersAndPunctuation
    FfiKeyboardType.URL -> TvKeyboardType.Url
    FfiKeyboardType.NUMBER_PAD -> TvKeyboardType.NumberPad
    FfiKeyboardType.PHONE_PAD -> TvKeyboardType.PhonePad
    FfiKeyboardType.NAME_PHONE_PAD -> TvKeyboardType.NamePhonePad
    FfiKeyboardType.EMAIL_ADDRESS -> TvKeyboardType.EmailAddress
    FfiKeyboardType.DECIMAL_PAD -> TvKeyboardType.DecimalPad
    FfiKeyboardType.TWITTER -> TvKeyboardType.Twitter
    FfiKeyboardType.WEB_SEARCH -> TvKeyboardType.WebSearch
    FfiKeyboardType.ASCII_CAPABLE_NUMBER_PAD -> TvKeyboardType.AsciiCapableNumberPad
  }

private fun FfiReturnKeyType.toDomain(): TvReturnKeyType =
  when (this) {
    FfiReturnKeyType.DEFAULT -> TvReturnKeyType.Default
    FfiReturnKeyType.GO -> TvReturnKeyType.Go
    FfiReturnKeyType.GOOGLE -> TvReturnKeyType.Google
    FfiReturnKeyType.JOIN -> TvReturnKeyType.Join
    FfiReturnKeyType.NEXT -> TvReturnKeyType.Next
    FfiReturnKeyType.ROUTE -> TvReturnKeyType.Route
    FfiReturnKeyType.SEARCH -> TvReturnKeyType.Search
    FfiReturnKeyType.SEND -> TvReturnKeyType.Send
    FfiReturnKeyType.YAHOO -> TvReturnKeyType.Yahoo
    FfiReturnKeyType.DONE -> TvReturnKeyType.Done
    FfiReturnKeyType.EMERGENCY_CALL -> TvReturnKeyType.EmergencyCall
    FfiReturnKeyType.CONTINUE -> TvReturnKeyType.Continue
  }

private fun FfiTextInputSession.toDomain(): TextInputSession =
  TextInputSession(
    sessionUuidHex = sessionUuidHex,
    text = text,
    isSecure = isSecure,
    keyboardType = keyboardType.toDomain(),
    returnKeyType = returnKeyType.toDomain(),
    textContentType = textContentType,
    title = title,
    prompt = prompt,
    bundleId = bundleId,
    appName = appName,
    associatedDomains = associatedDomains,
  )

private fun FfiNowPlaying.toDomain(): NowPlayingState =
  NowPlayingState(
    state = state.toDomain(),
    title = title,
    artist = artist,
    album = album,
    appId = appId,
    appName = appName,
    durationSecs = durationSecs,
    elapsedSecs = elapsedSecs,
    elapsedTimestampMs = elapsedTimestampSecs?.let { (it * 1000.0).toLong() },
    playbackRate = playbackRate,
    artworkBytes = artworkBytes,
    artworkMimeType = artworkMimeType,
    supportsAbsoluteVolume = supportsAbsoluteVolume,
    volumeLevel = volumeLevel,
  )

private fun FfiCompanionNowPlaying.toDomain(): CompanionNowPlayingInfo =
  CompanionNowPlayingInfo(
    identifier = identifier,
    playbackRate = playbackRate,
    playbackState = playbackState,
    playerIdentifier = playerIdentifier,
    captionsEnabled = captionsEnabled,
    hasValidCaptionOptions = hasValidCaptionOptions,
    imageData = imageData,
    imageDataIsPlaceholder = imageDataIsPlaceholder,
    title = title,
    episodeTitle = episodeTitle,
    genre = genre,
    duration = duration,
    seasonNumber = seasonNumber?.toLong(),
    episodeNumber = episodeNumber?.toLong(),
    ratingDescription = ratingDescription,
    extendedDescription = extendedDescription,
    bundleId = bundleId,
    canonicalId = canonicalId,
    isAppleOriginal = isAppleOriginal,
    imageUrlTemplate = imageUrlTemplate,
  )

private fun FfiUpNextItem.toDomain(): UpNextEntry =
  UpNextEntry(
    identifier = identifier,
    title = title,
    showTitle = showTitle,
    kind = kind,
    playKindCode = playKindCode.toLong(),
    genre = genre,
    seasonNumber = seasonNumber?.toLong(),
    episodeNumber = episodeNumber?.toLong(),
    duration = duration,
    ratingDescription = ratingDescription,
    description = description,
    reason = reason,
    service = service,
    isAppleOriginal = isAppleOriginal,
    imageUrlTemplate = imageUrlTemplate,
    productUrl = productUrl,
    showUrl = showUrl,
    showIdentifier = showIdentifier,
  )

private fun FfiUpNextPage.toDomain(): UpNextPageData =
  UpNextPageData(
    items = items.map { it.toDomain() },
    paginationToken = paginationToken,
  )

private fun FfiSiriRemoteInfo.toDomain(): SiriRemoteStatus =
  SiriRemoteStatus(
    name = name,
    tvName = tvName,
    tvModel = tvModel,
    identifier = identifier,
    serialNumber = serialNumber,
    firmwareVersion = firmwareVersion,
    supportsFindMy = supportsFindMy,
    connected = connected,
  )
