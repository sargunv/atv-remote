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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.sargunv.atvremote.data.ConnectionState
import dev.sargunv.atvremote.service.AtvRemoteService
import dev.sargunv.atvremote.ui.RemoteScreen
import dev.sargunv.atvremote.ui.RemoteViewModel
import dev.sargunv.atvremote.ui.theme.AtvRemoteTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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

    // Only on a fresh launch: a recreation (rotation, fold) still carries the original intent.
    if (savedInstanceState == null) {
      requestNotificationPermission()
      handleIntent(intent)
    }

    // Start the media service while the app is visible, since Android 12+ refuses foreground
    // service starts from the background. The service stops itself when the setting is off.
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(app.sessionManager.state, app.sessionManager.deviceStore.settings) { state, settings
            ->
            state.connectionState == ConnectionState.Connected && settings.backgroundServiceEnabled
          }
          .distinctUntilChanged()
          .collect { shouldRun -> if (shouldRun) AtvRemoteService.start(this@MainActivity) }
      }
    }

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
    if (viewModel.uiState.value.session.connectionState == ConnectionState.Connected) {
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

  private fun requestNotificationPermission() {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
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
