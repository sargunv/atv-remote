package dev.sargunv.atvremote.data

import android.util.Log
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What one connection knows about its Apple TV. Starts empty for every connection. */
internal data class SessionData(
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
)

/**
 * One live connection to one Apple TV: its Companion and AirPlay handles, the data it has loaded,
 * and every coroutine working on its behalf. All of it lives in this session's scope, so closing
 * the session ends that work and nothing it started can write into another device's data.
 */
internal class DeviceSession(
  val companion: CompanionSession,
  parentContext: CoroutineContext,
  private val appIconRepository: AppIconRepository?,
  private val siriVoiceStreamer: SiriVoiceStreamer,
) {
  private val job = SupervisorJob(parentContext.job)
  private val scope = CoroutineScope(parentContext + job)

  private val _data = MutableStateFlow(SessionData())
  val data: StateFlow<SessionData> = _data.asStateFlow()

  @Volatile
  var airplay: AirPlaySession? = null
    private set

  @Volatile private var hasAirPlayNowPlaying = false
  // Written from UI calls and read from Companion events, which run on different threads.
  @Volatile private var siriJob: Job? = null
  @Volatile private var siriRelease: CompletableDeferred<Unit>? = null
  @Volatile private var siriEndpoint: CompletableDeferred<Unit>? = null

  fun update(transform: (SessionData) -> SessionData) = _data.update(transform)

  /** Run [block] in this session's scope, logging and dropping failures. */
  fun launch(block: suspend () -> Unit) {
    scope.launch {
      try {
        block()
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Apple TV command failed", ex)
      }
    }
  }

  suspend fun loadInitialState() {
    val power = runCatching { companion.powerState() }.getOrDefault(PowerState.Unknown)
    val text = runCatching { companion.currentTextInput() }.getOrNull()
    val nowPlaying = runCatching { companion.fetchNowPlayingInfo() }.getOrNull()
    val guideSupported = runCatching { companion.fetchSupportedActions() }.getOrDefault(false)
    val remoteInfo = runCatching { companion.fetchSiriRemoteInfo() }.getOrNull()
    _data.update {
      it.copy(
        powerState = power,
        textInput = text,
        nowPlaying =
          if (!hasAirPlayNowPlaying && nowPlaying != null) {
            nowPlaying.toFallbackNowPlayingState(it.nowPlaying)
          } else {
            it.nowPlaying
          },
        guideSupported = guideSupported,
        siriRemoteInfo = remoteInfo,
      )
    }
  }

  /** Connect AirPlay 2 / MRP alongside Companion for live Now Playing, artwork, and volume. */
  fun startAirPlay(connect: suspend () -> AirPlaySession) {
    scope.launch {
      try {
        val ap = connect()
        airplay = ap
        ap.nowPlaying.collect { np ->
          // AirPlay takes over Now Playing once it reports something; until then (no MRP player,
          // or the initial empty update) Companion's info stays.
          if (np.hasContent) hasAirPlayNowPlaying = true
          // Absolute volume is gated strictly by MRP VolumeCapabilities (HomePod / AirPlay
          // speakers), never by Companion _iMC, which reports true for relative-only HDMI-CEC TVs.
          _data.update {
            it.copy(
              nowPlaying = if (hasAirPlayNowPlaying) np else it.nowPlaying,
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
  }

  /** Apply Companion events until the link drops, then return the reason. */
  suspend fun awaitDisconnect(): String? =
    try {
      companion.events
        .onEach(::handleEvent)
        .firstOrNull { it is CompanionSessionEvent.Disconnected }
        ?.let { (it as CompanionSessionEvent.Disconnected).reason }
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      ex.message
    }

  /**
   * Stop everything this session started, then close its handles. Cancelling the session's job also
   * ends a Siri session, whose cleanup releases the Siri button before the link closes.
   */
  suspend fun close() {
    job.cancelAndJoin()
    try {
      airplay?.close()
    } catch (_: Exception) {}
    try {
      companion.close()
    } catch (_: Exception) {}
  }

  private fun handleEvent(event: CompanionSessionEvent) {
    when (event) {
      is CompanionSessionEvent.PowerStateChanged ->
        _data.update { it.copy(powerState = event.state) }
      is CompanionSessionEvent.TextInputStarted ->
        _data.update { it.copy(textInput = event.session) }
      is CompanionSessionEvent.TextInputUpdated ->
        _data.update { it.copy(textInput = event.session) }
      is CompanionSessionEvent.TextInputStopped -> _data.update { it.copy(textInput = null) }
      is CompanionSessionEvent.SiriEndpoint -> siriEndpoint?.complete(Unit)
      is CompanionSessionEvent.NowPlayingUpdated ->
        if (!hasAirPlayNowPlaying) {
          _data.update { it.copy(nowPlaying = event.info.toFallbackNowPlayingState(it.nowPlaying)) }
        }
      is CompanionSessionEvent.SupportedActionsChanged ->
        _data.update { it.copy(guideSupported = event.guideSupported) }
      is CompanionSessionEvent.SiriRemoteInfoUpdated ->
        _data.update { it.copy(siriRemoteInfo = event.info) }
      is CompanionSessionEvent.MediaControlFlagsChanged,
      is CompanionSessionEvent.Disconnected -> Unit
    }
  }

  fun refreshAppsAndAccounts() = launch {
    _data.update { it.copy(appsLoading = true) }
    val apps = runCatching {
      companion.appList().sortedBy { it.name.lowercase() }
    }
      .getOrDefault(emptyList())
    val accounts = runCatching { companion.accountList() }.getOrDefault(emptyList())
    val immediateIcons =
      apps
        .mapNotNull { app ->
          val bytes = appIconRepository?.peekAppIcon(app) ?: app.iconBytes
          if (bytes != null && bytes.isNotEmpty()) app.bundleId to bytes else null
        }
        .toMap()
    _data.update {
      it.copy(
        apps = apps,
        appIcons = it.appIcons + immediateIcons,
        accounts = accounts,
        appsLoading = false,
      )
    }
    val repo = appIconRepository
    if (apps.isNotEmpty() && repo != null) {
      val fetched = runCatching { repo.resolveAppIcons(apps) }.getOrDefault(emptyMap())
      if (fetched.isNotEmpty()) {
        _data.update { it.copy(appIcons = it.appIcons + fetched) }
      }
    }
  }

  fun refreshUpNext(loadMore: Boolean) {
    val token = if (loadMore) _data.value.upNextPaginationToken else null
    if (loadMore && token.isNullOrBlank()) return
    launch {
      _data.update { it.copy(upNextLoading = true) }
      val page = runCatching { companion.fetchUpNext(token) }.getOrNull()
      if (page == null) {
        _data.update { it.copy(upNextLoading = false) }
        return@launch
      }
      _data.update {
        it.copy(
          upNextItems =
            if (loadMore) (it.upNextItems + page.items).distinctBy { e -> e.identifier }
            else page.items,
          upNextPaginationToken = page.paginationToken,
          upNextLoading = false,
        )
      }
      val repo = appIconRepository ?: return@launch
      for (item in page.items) {
        val template = item.imageUrlTemplate ?: continue
        if (_data.value.upNextArtwork.containsKey(item.identifier)) continue
        launch {
          val bytes = repo.resolveArtworkTemplate(template, width = 480, height = 270)
          if (bytes != null) {
            _data.update { it.copy(upNextArtwork = it.upNextArtwork + (item.identifier to bytes)) }
          }
        }
      }
    }
  }

  fun dropUpNextItem(mediaIdentifier: String) = _data.update { st ->
    st.copy(upNextItems = st.upNextItems.filterNot { it.identifier == mediaIdentifier })
  }

  /**
   * Push-to-talk Siri voice session following Apple's exact `TVRemoteCore` + `RPSiriSession`
   * sequence:
   * - Press down: `_hidC(Siri, Down)` -> `_siriStart` -> stream `_siA` 16 kHz Opus packets.
   * - Release up: `_hidC(Siri, Up)` FIRST -> `_siriStop` SECOND -> brief trailing audio tail until
   *   `_siriEndpoint` arrives (or 350 ms), then cleanly stop capture & drain queue.
   */
  fun startSiri() {
    if (siriJob?.isActive == true) return
    val release = CompletableDeferred<Unit>()
    val endpoint = CompletableDeferred<Unit>()
    siriRelease = release
    siriEndpoint = endpoint
    _data.update { it.copy(siriListening = true, siriAudioLevel = 0f) }

    siriJob = scope.launch {
      val audioQueue = Channel<Pair<ByteArray, Float>>(capacity = 64)
      var senderJob: Job? = null
      var captureJob: Job? = null
      var sentUpAndStop = false

      suspend fun sendButtonUpAndStop() {
        if (sentUpAndStop) return
        sentUpAndStop = true
        // Apple TV expects HID Siri button release BEFORE `_siriStop` to commit the utterance.
        bestEffort { companion.hidCommand(down = false, button = RemoteButton.Siri) }
        bestEffort { companion.siriStop() }
      }

      try {
        companion.hidCommand(down = true, button = RemoteButton.Siri)
        companion.siriStart()
        senderJob = launch {
          for ((packet, gain) in audioQueue) {
            bestEffort { companion.siriAudio(packet, gain, listOf(packet.size)) }
          }
        }
        captureJob = launch {
          siriVoiceStreamer.stream(
            onPacket = { packet, gain ->
              audioQueue.trySend(packet to gain)
              if (!release.isCompleted) {
                _data.update { it.copy(siriAudioLevel = gain) }
              }
            },
            onMaxDurationReached = { release.complete(Unit) },
          )
        }

        // Wait until either the user releases the Siri button or tvOS sends `_siriEndpoint`.
        select<Unit> {
          release.onAwait {}
          endpoint.onAwait {}
        }
        _data.update { it.copy(siriListening = false, siriAudioLevel = 0f) }

        withContext(NonCancellable) {
          sendButtonUpAndStop()
          if (!endpoint.isCompleted) {
            // The user released the button: allow a short trailing audio window (up to 350 ms or
            // `_siriEndpoint`) so the final word is never clipped.
            withTimeoutOrNull(SIRI_RELEASE_TAIL_MS) { endpoint.await() }
          }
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
          _data.update { it.copy(siriListening = false, siriAudioLevel = 0f) }
        }
      }
    }
  }

  fun stopSiri() {
    _data.update { it.copy(siriListening = false, siriAudioLevel = 0f) }
    siriRelease?.complete(Unit)
  }

  private companion object {
    const val TAG = "DeviceSession"
    const val SIRI_RELEASE_TAIL_MS = 350L
  }
}

/** Run a fire-and-forget protocol call whose failure doesn't change what happens next. */
private inline fun bestEffort(block: () -> Unit) {
  try {
    block()
  } catch (ex: CancellationException) {
    throw ex
  } catch (_: Exception) {}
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
