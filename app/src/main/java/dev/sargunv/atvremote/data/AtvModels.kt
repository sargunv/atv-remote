package dev.sargunv.atvremote.data

import kotlinx.serialization.Serializable

@Serializable
data class SavedAppleTv(
  val id: String,
  val name: String,
  val host: String,
  val model: String? = null,
  val companionPort: Int? = null,
  val airplayPort: Int = 7000,
  val companionCredentials: String,
  val airplayCredentials: String? = null,
)

data class DiscoveredAppleTv(
  val id: String,
  val name: String,
  val host: String,
  val model: String? = null,
  val companionPort: Int? = null,
  val airplayPort: Int? = null,
  val isPairable: Boolean = true,
)

enum class ConnectionState {
  Disconnected,
  Connecting,
  Connected,
  Error,
}

enum class PowerState {
  Unknown,
  Asleep,
  Screensaver,
  Awake,
  Idle;

  val isAwake: Boolean
    get() = this == Awake || this == Screensaver || this == Idle
}

enum class PlaybackState {
  Idle,
  Playing,
  Paused,
  Stopped,
  Seeking,
}

data class NowPlayingState(
  val state: PlaybackState = PlaybackState.Idle,
  val title: String? = null,
  val artist: String? = null,
  val album: String? = null,
  val appId: String? = null,
  val appName: String? = null,
  val durationSecs: Double? = null,
  val elapsedSecs: Double? = null,
  val elapsedTimestampMs: Long? = null,
  val playbackRate: Float? = null,
  val artworkBytes: ByteArray? = null,
  val artworkMimeType: String? = null,
  val supportsAbsoluteVolume: Boolean = false,
  val volumeLevel: Float? = null,
) {
  val hasContent: Boolean
    get() =
      state == PlaybackState.Playing ||
        state == PlaybackState.Paused ||
        state == PlaybackState.Seeking

  fun interpolatedElapsedSecs(nowMs: Long = System.currentTimeMillis()): Double? {
    val base = elapsedSecs ?: return null
    val rate = playbackRate ?: if (state == PlaybackState.Playing) 1f else 0f
    val ts = elapsedTimestampMs ?: return base
    if (rate == 0f || state != PlaybackState.Playing) return base
    val deltaSecs = (nowMs - ts).coerceAtLeast(0L) / 1000.0
    val raw = base + deltaSecs * rate
    return durationSecs?.let { raw.coerceIn(0.0, it) } ?: raw.coerceAtLeast(0.0)
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is NowPlayingState) return false
    return state == other.state &&
      title == other.title &&
      artist == other.artist &&
      album == other.album &&
      appId == other.appId &&
      appName == other.appName &&
      durationSecs == other.durationSecs &&
      elapsedSecs == other.elapsedSecs &&
      elapsedTimestampMs == other.elapsedTimestampMs &&
      playbackRate == other.playbackRate &&
      artworkMimeType == other.artworkMimeType &&
      supportsAbsoluteVolume == other.supportsAbsoluteVolume &&
      volumeLevel == other.volumeLevel &&
      artworkBytes.contentEquals(other.artworkBytes)
  }

  override fun hashCode(): Int {
    var result = state.hashCode()
    result = 31 * result + (title?.hashCode() ?: 0)
    result = 31 * result + (artist?.hashCode() ?: 0)
    result = 31 * result + (album?.hashCode() ?: 0)
    result = 31 * result + (appId?.hashCode() ?: 0)
    result = 31 * result + (appName?.hashCode() ?: 0)
    result = 31 * result + (durationSecs?.hashCode() ?: 0)
    result = 31 * result + (elapsedSecs?.hashCode() ?: 0)
    result = 31 * result + (elapsedTimestampMs?.hashCode() ?: 0)
    result = 31 * result + (playbackRate?.hashCode() ?: 0)
    result = 31 * result + (artworkMimeType?.hashCode() ?: 0)
    result = 31 * result + supportsAbsoluteVolume.hashCode()
    result = 31 * result + (volumeLevel?.hashCode() ?: 0)
    result = 31 * result + (artworkBytes?.contentHashCode() ?: 0)
    return result
  }
}

enum class TvKeyboardType {
  Default,
  AsciiCapable,
  NumbersAndPunctuation,
  Url,
  NumberPad,
  PhonePad,
  NamePhonePad,
  EmailAddress,
  DecimalPad,
  Twitter,
  WebSearch,
  AsciiCapableNumberPad,
}

enum class TvReturnKeyType {
  Default,
  Go,
  Google,
  Join,
  Next,
  Route,
  Search,
  Send,
  Yahoo,
  Done,
  EmergencyCall,
  Continue,
}

data class TextInputSession(
  val sessionUuidHex: String,
  val text: String,
  val isSecure: Boolean,
  val keyboardType: TvKeyboardType = TvKeyboardType.Default,
  val returnKeyType: TvReturnKeyType = TvReturnKeyType.Default,
  val textContentType: String? = null,
  val title: String? = null,
  val prompt: String? = null,
  val bundleId: String? = null,
  val appName: String? = null,
  val associatedDomains: List<String> = emptyList(),
) {
  /** Best domain hint for password managers (Proton Pass, etc.) and user display. */
  val primaryDomain: String?
    get() =
      associatedDomains
        .firstOrNull()
        ?.let { raw ->
          raw.removePrefix("webcredentials:").removePrefix("applinks:").trim()
        }
        ?.takeIf { it.isNotBlank() }

  val isCredentialField: Boolean
    get() =
      isSecure ||
        textContentType in
          setOf(
            "username",
            "password",
            "new-password",
            "one-time-code",
            "email-address",
          )
}

data class AppEntry(
  val bundleId: String,
  val name: String,
  val iconBytes: ByteArray? = null,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is AppEntry) return false
    return bundleId == other.bundleId &&
      name == other.name &&
      iconBytes.contentEquals(other.iconBytes)
  }

  override fun hashCode(): Int {
    var result = bundleId.hashCode()
    result = 31 * result + name.hashCode()
    result = 31 * result + (iconBytes?.contentHashCode() ?: 0)
    return result
  }
}

data class UserAccountEntry(
  val accountId: String,
  val name: String,
)

data class CompanionNowPlayingInfo(
  val identifier: String? = null,
  val playbackRate: Double? = null,
  val playbackState: Long? = null,
  val playerIdentifier: String? = null,
  val captionsEnabled: Boolean? = null,
  val hasValidCaptionOptions: Boolean? = null,
  val imageData: ByteArray? = null,
  val imageDataIsPlaceholder: Boolean = false,
  val title: String? = null,
  val episodeTitle: String? = null,
  val genre: String? = null,
  val duration: Double? = null,
  val seasonNumber: Long? = null,
  val episodeNumber: Long? = null,
  val ratingDescription: String? = null,
  val extendedDescription: String? = null,
  val bundleId: String? = null,
  val canonicalId: String? = null,
  val isAppleOriginal: Boolean = false,
  val imageUrlTemplate: String? = null,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is CompanionNowPlayingInfo) return false
    return identifier == other.identifier &&
      playbackRate == other.playbackRate &&
      playbackState == other.playbackState &&
      playerIdentifier == other.playerIdentifier &&
      captionsEnabled == other.captionsEnabled &&
      hasValidCaptionOptions == other.hasValidCaptionOptions &&
      imageDataIsPlaceholder == other.imageDataIsPlaceholder &&
      title == other.title &&
      episodeTitle == other.episodeTitle &&
      genre == other.genre &&
      duration == other.duration &&
      seasonNumber == other.seasonNumber &&
      episodeNumber == other.episodeNumber &&
      ratingDescription == other.ratingDescription &&
      extendedDescription == other.extendedDescription &&
      bundleId == other.bundleId &&
      canonicalId == other.canonicalId &&
      isAppleOriginal == other.isAppleOriginal &&
      imageUrlTemplate == other.imageUrlTemplate &&
      imageData.contentEquals(other.imageData)
  }

  override fun hashCode(): Int {
    var result = identifier?.hashCode() ?: 0
    result = 31 * result + (playbackRate?.hashCode() ?: 0)
    result = 31 * result + (playbackState?.hashCode() ?: 0)
    result = 31 * result + (captionsEnabled?.hashCode() ?: 0)
    result = 31 * result + (title?.hashCode() ?: 0)
    result = 31 * result + (episodeTitle?.hashCode() ?: 0)
    result = 31 * result + (bundleId?.hashCode() ?: 0)
    result = 31 * result + (imageData?.contentHashCode() ?: 0)
    return result
  }
}

data class UpNextEntry(
  val identifier: String,
  val title: String,
  val showTitle: String? = null,
  val kind: String = "",
  val playKindCode: Long = 0L,
  val genre: String? = null,
  val seasonNumber: Long? = null,
  val episodeNumber: Long? = null,
  val duration: Double? = null,
  val ratingDescription: String? = null,
  val description: String? = null,
  val reason: String? = null,
  val service: String? = null,
  val isAppleOriginal: Boolean = false,
  val imageUrlTemplate: String? = null,
  val productUrl: String? = null,
  val showUrl: String? = null,
  val showIdentifier: String? = null,
) {
  val displayTitle: String
    get() = showTitle?.takeIf { it.isNotBlank() } ?: title

  val displaySubtitle: String?
    get() = buildList {
      if (seasonNumber != null && episodeNumber != null) {
        add("S${seasonNumber} E${episodeNumber}")
      }
      if (!showTitle.isNullOrBlank() && title != showTitle) {
        add(title)
      } else if (!reason.isNullOrBlank()) {
        add(reason)
      } else if (!genre.isNullOrBlank()) {
        add(genre)
      }
    }
      .joinToString(" · ")
      .takeIf { it.isNotBlank() }
}

data class UpNextPageData(
  val items: List<UpNextEntry> = emptyList(),
  val paginationToken: String? = null,
)

data class SiriRemoteStatus(
  val name: String? = null,
  val tvName: String? = null,
  val tvModel: String? = null,
  val identifier: String? = null,
  val serialNumber: String? = null,
  val firmwareVersion: String? = null,
  val supportsFindMy: Boolean = false,
  val connected: Boolean = false,
)

enum class RemoteButton {
  Up,
  Down,
  Left,
  Right,
  Menu,
  Select,
  Home,
  VolumeUp,
  VolumeDown,
  Siri,
  Screensaver,
  Sleep,
  Wake,
  PlayPause,
  ChannelIncrement,
  ChannelDecrement,
  Guide,
  PageUp,
  PageDown,
}

enum class TouchPhase {
  Press,
  Hold,
  Release,
  Click,
}
