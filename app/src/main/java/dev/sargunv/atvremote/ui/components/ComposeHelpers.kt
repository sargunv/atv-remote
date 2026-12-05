package dev.sargunv.atvremote.ui.components

import android.graphics.BitmapFactory
import android.view.KeyEvent
import android.view.View
import android.view.Window
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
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

/** Handles a hardware volume key press (`up` or down), returning whether it was used. */
internal val LocalVolumeKeyHandler =
  staticCompositionLocalOf<(up: Boolean) -> Boolean> { { false } }

/**
 * Sends hardware volume keys to [LocalVolumeKeyHandler] while the dialog window this is composed in
 * (such as a modal sheet) is shown. Each sheet is its own window, so the activity never sees these
 * keys and the phone's own volume would change instead.
 */
@Composable
internal fun ForwardVolumeKeysToTv() {
  val view = LocalView.current
  val handler by rememberUpdatedState(LocalVolumeKeyHandler.current)
  DisposableEffect(view) {
    val window = view.dialogWindow() ?: return@DisposableEffect onDispose {}
    val original = window.callback
    window.callback =
      object : Window.Callback by original {
        private var consumedDown = false

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
          val up =
            when (event.keyCode) {
              KeyEvent.KEYCODE_VOLUME_UP -> true
              KeyEvent.KEYCODE_VOLUME_DOWN -> false
              else -> return original.dispatchKeyEvent(event)
            }
          // Consume the release too when the press went to the TV, so the system doesn't act on it.
          if (event.action == KeyEvent.ACTION_DOWN) consumedDown = handler(up)
          return consumedDown || original.dispatchKeyEvent(event)
        }
      }
    onDispose { if (window.callback !== original) window.callback = original }
  }
}

private fun View.dialogWindow(): Window? {
  var current: Any? = this
  while (current is View) {
    if (current is DialogWindowProvider) return current.window
    current = current.parent
  }
  return null
}
