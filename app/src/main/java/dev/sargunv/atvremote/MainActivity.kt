package dev.sargunv.atvremote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dev.sargunv.atvremote.data.ConnectionState
import dev.sargunv.atvremote.service.AtvRemoteService
import dev.sargunv.atvremote.ui.RemoteScreen
import dev.sargunv.atvremote.ui.RemoteViewModel
import dev.sargunv.atvremote.ui.theme.AtvRemoteTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private val app
    get() = application as AtvRemoteApplication

  private val viewModel: RemoteViewModel by viewModels {
    RemoteViewModel.Factory(app.sessionManager)
  }

  private val notificationPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    lifecycleScope.launch {
      combine(app.sessionManager.state, app.sessionManager.deviceStore.settings) { state, settings
          ->
          Pair(
            state.activeDevice != null && state.connectionState == ConnectionState.Connected,
            settings.backgroundServiceEnabled,
          )
        }
        .collect { (connected, bgEnabled) ->
          if (connected && bgEnabled) {
            try {
              AtvRemoteService.start(this@MainActivity)
            } catch (_: Exception) {}
          } else if (!bgEnabled) {
            try {
              AtvRemoteService.stop(this@MainActivity)
            } catch (_: Exception) {}
          }
        }
    }

    handleIntent(intent)

    setContent { AtvRemoteTheme { RemoteScreen(viewModel = viewModel) } }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleIntent(intent)
  }

  override fun onStart() {
    super.onStart()
    app.sessionManager.setAppInForeground(true)
  }

  override fun onStop() {
    app.sessionManager.setAppInForeground(false)
    super.onStop()
  }

  /** Hardware volume rocker controls Apple TV volume directly while the remote is open. */
  override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
    if (app.sessionManager.state.value.connectionState == ConnectionState.Connected) {
      when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> {
          viewModel.volumeUp()
          return true
        }
        KeyEvent.KEYCODE_VOLUME_DOWN -> {
          viewModel.volumeDown()
          return true
        }
      }
    }
    return super.onKeyDown(keyCode, event)
  }

  private fun handleIntent(intent: Intent?) {
    if (intent?.getBooleanExtra(EXTRA_OPEN_KEYBOARD, false) == true) {
      viewModel.openKeyboardSheet()
    }
  }

  companion object {
    const val EXTRA_OPEN_KEYBOARD = "dev.sargunv.atvremote.OPEN_KEYBOARD"
  }
}
