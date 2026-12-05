package dev.sargunv.atvremote

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.sargunv.atvremote.data.AtvSessionManager
import dev.sargunv.atvremote.data.SavedAppleTv
import dev.sargunv.atvremote.data.extractSharedUrl
import dev.sargunv.atvremote.ui.theme.AtvRemoteTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * `ACTION_SEND` target that opens a shared link on the Apple TV via Companion `_launchApp`, so tvOS
 * can hand it to the matching app (YouTube, Twitch, Apple TV, …).
 */
class ShareActivity : ComponentActivity() {
  private val app
    get() = application as AtvRemoteApplication

  private val url: String? by lazy {
    extractSharedUrl(intent?.getCharSequenceExtra(Intent.EXTRA_TEXT))
  }

  private val viewModel: ShareViewModel by viewModels {
    ShareViewModel.Factory(app.sessionManager, url.orEmpty())
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val url = url
    if (url == null) {
      finishWithToast("No link found to open on Apple TV")
      return
    }

    setContent {
      AtvRemoteTheme {
        val state by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(state) {
          when (val s = state) {
            is ShareState.Sent -> finishWithToast("Opened on ${s.deviceName}")
            ShareState.NoDevices -> finishWithToast("Pair an Apple TV in ATV Remote first")
            else -> Unit
          }
        }
        ShareDialog(
          url = url,
          state = state,
          onPick = viewModel::send,
          onDismiss = ::finish,
        )
      }
    }
  }

  private fun finishWithToast(message: String) {
    Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    finish()
  }
}

sealed interface ShareState {
  data object Loading : ShareState

  data object NoDevices : ShareState

  data class Picking(val devices: List<SavedAppleTv>, val activeId: String?) : ShareState

  data class Sending(val device: SavedAppleTv) : ShareState

  data class Sent(val deviceName: String) : ShareState

  data class Failed(val device: SavedAppleTv, val message: String) : ShareState
}

class ShareViewModel(private val sessionManager: AtvSessionManager, private val url: String) :
  ViewModel() {
  private val _state = MutableStateFlow<ShareState>(ShareState.Loading)
  val state: StateFlow<ShareState> = _state.asStateFlow()

  init {
    viewModelScope.launch {
      val store = sessionManager.deviceStore
      val devices = store.savedDevices.first()
      val activeId = store.settings.first().activeDeviceId
      when (devices.size) {
        0 -> _state.value = ShareState.NoDevices
        1 -> send(devices.single())
        else ->
          _state.value =
            ShareState.Picking(
              devices = devices.sortedByDescending { it.id == activeId },
              activeId = activeId,
            )
      }
    }
  }

  fun send(device: SavedAppleTv) {
    _state.value = ShareState.Sending(device)
    viewModelScope.launch {
      _state.value =
        try {
          sessionManager.openUrl(device.id, url)
          ShareState.Sent(device.name)
        } catch (ex: CancellationException) {
          throw ex
        } catch (ex: Exception) {
          ShareState.Failed(device, ex.message ?: "Couldn't open the link on Apple TV")
        }
    }
  }

  class Factory(private val sessionManager: AtvSessionManager, private val url: String) :
    ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
      ShareViewModel(sessionManager, url) as T
  }
}

@Composable
private fun ShareDialog(
  url: String,
  state: ShareState,
  onPick: (SavedAppleTv) -> Unit,
  onDismiss: () -> Unit,
) {
  when (state) {
    ShareState.Loading,
    ShareState.NoDevices,
    is ShareState.Sent -> Unit
    is ShareState.Picking ->
      AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Tv, contentDescription = null) },
        title = { Text("Open on Apple TV") },
        text = {
          Column {
            UrlLabel(url)
            for (device in state.devices) {
              val active = device.id == state.activeId
              ListItem(
                modifier = Modifier.clickable { onPick(device) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                leadingContent = {
                  Icon(
                    imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Tv,
                    contentDescription = null,
                  )
                },
                headlineContent = { Text(device.name) },
              )
            }
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    is ShareState.Sending ->
      AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Tv, contentDescription = null) },
        title = { Text("Open on Apple TV") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            UrlLabel(url)
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
              Text("Sending to ${state.device.name}…")
            }
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    is ShareState.Failed ->
      AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Tv, contentDescription = null) },
        title = { Text("Couldn't open on ${state.device.name}") },
        text = { Text(state.message) },
        confirmButton = { TextButton(onClick = { onPick(state.device) }) { Text("Retry") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
      )
  }
}

@Composable
private fun UrlLabel(url: String) {
  Text(
    text = url,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
  )
}
