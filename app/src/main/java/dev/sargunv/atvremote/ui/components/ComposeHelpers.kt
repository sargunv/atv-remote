package dev.sargunv.atvremote.ui.components

import android.graphics.BitmapFactory
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.sargunv.atvremote.data.NowPlayingState
import dev.sargunv.atvremote.data.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Decodes [bytes] off the main thread, keeping the previous image until the new one is ready. */
@Composable
internal fun rememberDecodedImage(bytes: ByteArray?): ImageBitmap? {
  val image by
    produceState<ImageBitmap?>(initialValue = null, bytes) {
      value = bytes?.let {
        withContext(Dispatchers.Default) {
          runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull()
        }
      }
    }
  return image
}

/** The playback position in seconds, advanced every 500 ms while [nowPlaying] is playing. */
@Composable
internal fun rememberLiveElapsed(nowPlaying: NowPlayingState): Double {
  var elapsed by
    remember(nowPlaying) { mutableDoubleStateOf(nowPlaying.interpolatedElapsedSecs() ?: 0.0) }
  LaunchedEffect(nowPlaying) {
    while (nowPlaying.state == PlaybackState.Playing) {
      delay(500)
      elapsed = nowPlaying.interpolatedElapsedSecs() ?: 0.0
    }
  }
  return elapsed
}

/** A modal sheet state that opens fully expanded and skips the partially expanded stop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberExpandedSheetState(): SheetState =
  rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
  )

/** Returns a callback that animates [sheetState] closed and then calls [onDismiss]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberAnimatedDismiss(sheetState: SheetState, onDismiss: () -> Unit): () -> Unit {
  val scope = rememberCoroutineScope()
  val currentOnDismiss by rememberUpdatedState(onDismiss)
  return remember(sheetState, scope) {
    {
      scope
        .launch { sheetState.hide() }
        .invokeOnCompletion {
          if (!sheetState.isVisible) {
            currentOnDismiss()
          }
        }
    }
  }
}
