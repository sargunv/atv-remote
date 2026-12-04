package dev.sargunv.atvremote.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.NowPlayingState
import dev.sargunv.atvremote.data.PlaybackState
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NowPlayingCompactCard(
  nowPlaying: NowPlayingState,
  onExpand: () -> Unit,
  onTogglePlayPause: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val artworkBitmap =
    remember(nowPlaying.artworkBytes) {
      nowPlaying.artworkBytes?.let { bytes ->
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
          .getOrNull()
      }
    }

  var liveElapsed by remember(nowPlaying) { mutableDoubleStateOf(nowPlaying.elapsedSecs ?: 0.0) }
  LaunchedEffect(nowPlaying) {
    while (true) {
      liveElapsed = nowPlaying.interpolatedElapsedSecs() ?: 0.0
      if (nowPlaying.state != PlaybackState.Playing) break
      delay(500)
    }
  }

  val progress =
    nowPlaying.durationSecs
      ?.takeIf { it > 0.0 }
      ?.let { dur ->
        (liveElapsed / dur).toFloat().coerceIn(0f, 1f)
      }

  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    tonalElevation = 1.dp,
    modifier =
      modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClick = onExpand),
  ) {
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(46.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHighest),
          contentAlignment = Alignment.Center,
        ) {
          if (artworkBitmap != null) {
            Image(
              bitmap = artworkBitmap,
              contentDescription = nowPlaying.title,
              contentScale = ContentScale.Crop,
              modifier = Modifier.matchParentSize(),
            )
          } else {
            Icon(
              imageVector = Icons.Rounded.MusicNote,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(22.dp),
            )
          }
        }

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = nowPlaying.title ?: "Playing on Apple TV",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            modifier = Modifier.basicMarquee(),
          )
          val subtitle =
            listOfNotNull(nowPlaying.artist, nowPlaying.appName)
              .filter { it.isNotBlank() }
              .distinct()
              .joinToString(" · ")
          if (subtitle.isNotEmpty()) {
            Text(
              text = subtitle,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        FilledTonalIconButton(
          onClick = onTogglePlayPause,
          modifier = Modifier.size(40.dp),
        ) {
          Icon(
            imageVector =
              if (nowPlaying.state == PlaybackState.Playing) Icons.Rounded.Pause
              else Icons.Rounded.PlayArrow,
            contentDescription = if (nowPlaying.state == PlaybackState.Playing) "Pause" else "Play",
          )
        }
      }

      if (progress != null) {
        Spacer(Modifier.height(10.dp))
        LinearWavyProgressIndicator(
          progress = { progress },
          amplitude = { if (nowPlaying.state == PlaybackState.Playing) 0.7f else 0f },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NowPlayingDetailSheet(
  nowPlaying: NowPlayingState,
  volumeLevel: Float?,
  supportsAbsoluteVolume: Boolean,
  captionsEnabled: Boolean?,
  onDismiss: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipBackward: () -> Unit,
  onSkipForward: () -> Unit,
  onPreviousTrack: () -> Unit,
  onNextTrack: () -> Unit,
  onSeekTo: (Double) -> Unit,
  onSetVolume: (Float) -> Unit,
  onToggleCaptions: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    NowPlayingDetailContent(
      nowPlaying = nowPlaying,
      volumeLevel = volumeLevel,
      supportsAbsoluteVolume = supportsAbsoluteVolume,
      captionsEnabled = captionsEnabled,
      onTogglePlayPause = onTogglePlayPause,
      onSkipBackward = onSkipBackward,
      onSkipForward = onSkipForward,
      onPreviousTrack = onPreviousTrack,
      onNextTrack = onNextTrack,
      onSeekTo = onSeekTo,
      onSetVolume = onSetVolume,
      onToggleCaptions = onToggleCaptions,
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).padding(bottom = 24.dp),
    )
  }
}

@Composable
fun NowPlayingDetailContent(
  nowPlaying: NowPlayingState,
  volumeLevel: Float?,
  supportsAbsoluteVolume: Boolean,
  captionsEnabled: Boolean?,
  onTogglePlayPause: () -> Unit,
  onSkipBackward: () -> Unit,
  onSkipForward: () -> Unit,
  onPreviousTrack: () -> Unit,
  onNextTrack: () -> Unit,
  onSeekTo: (Double) -> Unit,
  onSetVolume: (Float) -> Unit,
  onToggleCaptions: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val artworkBitmap =
    remember(nowPlaying.artworkBytes) {
      nowPlaying.artworkBytes?.let { bytes ->
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
          .getOrNull()
      }
    }

  var liveElapsed by remember(nowPlaying) { mutableDoubleStateOf(nowPlaying.elapsedSecs ?: 0.0) }
  var isDragging by remember { mutableStateOf(false) }
  var dragProgress by remember { mutableFloatStateOf(0f) }

  LaunchedEffect(nowPlaying) {
    while (true) {
      if (!isDragging) {
        liveElapsed = nowPlaying.interpolatedElapsedSecs() ?: 0.0
      }
      if (nowPlaying.state != PlaybackState.Playing) break
      delay(500)
    }
  }

  Column(
    modifier = modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth(0.62f)
          .aspectRatio(1f)
          .clip(RoundedCornerShape(28.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
      contentAlignment = Alignment.Center,
    ) {
      if (artworkBitmap != null) {
        Image(
          bitmap = artworkBitmap,
          contentDescription = nowPlaying.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.matchParentSize(),
        )
      } else {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(64.dp),
        )
      }
    }

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = nowPlaying.title ?: "Nothing playing",
        style = MaterialTheme.typography.headlineSmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val meta =
        listOfNotNull(nowPlaying.artist, nowPlaying.album, nowPlaying.appName)
          .filter { it.isNotBlank() }
          .distinct()
          .joinToString(" · ")
      if (meta.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = meta,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    val duration = nowPlaying.durationSecs?.takeIf { it > 0.0 }
    if (duration != null) {
      val shownProgress =
        if (isDragging) dragProgress else (liveElapsed / duration).toFloat().coerceIn(0f, 1f)
      val shownElapsed = if (isDragging) dragProgress * duration else liveElapsed

      Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
          value = shownProgress,
          onValueChange = {
            isDragging = true
            dragProgress = it
          },
          onValueChangeFinished = {
            isDragging = false
            onSeekTo(dragProgress * duration)
          },
          modifier = Modifier.fillMaxWidth(),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = formatTime(shownElapsed),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = "-${formatTime((duration - shownElapsed).coerceAtLeast(0.0))}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth(),
    ) {
      IconButton(onClick = onPreviousTrack) {
        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous track")
      }
      FilledTonalIconButton(onClick = onSkipBackward, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Rounded.Replay10, contentDescription = "Back 10 seconds")
      }
      FilledIconButton(
        onClick = onTogglePlayPause,
        shape =
          if (nowPlaying.state == PlaybackState.Playing) RoundedCornerShape(20.dp) else CircleShape,
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        modifier = Modifier.size(64.dp),
      ) {
        Icon(
          imageVector =
            if (nowPlaying.state == PlaybackState.Playing) Icons.Rounded.Pause
            else Icons.Rounded.PlayArrow,
          contentDescription = if (nowPlaying.state == PlaybackState.Playing) "Pause" else "Play",
          modifier = Modifier.size(32.dp),
        )
      }
      FilledTonalIconButton(onClick = onSkipForward, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10 seconds")
      }
      IconButton(onClick = onNextTrack) {
        Icon(Icons.Rounded.SkipNext, contentDescription = "Next track")
      }
    }

    if (supportsAbsoluteVolume && volumeLevel != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
          contentDescription = "Volume",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
          value = volumeLevel,
          onValueChange = onSetVolume,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = "${(volumeLevel * 100).toInt()}%",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.width(38.dp),
        )
      }
    }

    FilledTonalButton(onClick = onToggleCaptions) {
      Icon(
        imageVector =
          if (captionsEnabled == true) Icons.Rounded.ClosedCaption
          else Icons.Rounded.ClosedCaptionDisabled,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(8.dp))
      Text(
        when (captionsEnabled) {
          true -> "Captions on"
          false -> "Captions off"
          null -> "Toggle captions"
        },
      )
    }
  }
}

private fun formatTime(seconds: Double): String {
  val total = seconds.toLong().coerceAtLeast(0L)
  val hrs = total / 3600
  val mins = (total % 3600) / 60
  val secs = total % 60
  return if (hrs > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
  } else {
    String.format(Locale.US, "%d:%02d", mins, secs)
  }
}
