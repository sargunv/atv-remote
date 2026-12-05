package dev.sargunv.atvremote.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sargunv.atvremote.data.ConnectionState
import dev.sargunv.atvremote.data.PlaybackState
import dev.sargunv.atvremote.data.PowerState
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.TouchPhase
import dev.sargunv.atvremote.ui.components.AppsAndProfilesSheet
import dev.sargunv.atvremote.ui.components.DeviceAndPairingSheet
import dev.sargunv.atvremote.ui.components.LocalVolumeKeyHandler
import dev.sargunv.atvremote.ui.components.NavigationPad
import dev.sargunv.atvremote.ui.components.NowPlayingCompactCard
import dev.sargunv.atvremote.ui.components.NowPlayingDetailContent
import dev.sargunv.atvremote.ui.components.NowPlayingDetailSheet
import dev.sargunv.atvremote.ui.components.TvControlsSheet
import dev.sargunv.atvremote.ui.components.TvKeyboardBottomSheet
import dev.sargunv.atvremote.ui.components.TvKeyboardContent
import kotlinx.coroutines.delay

@Composable
fun RemoteScreen(viewModel: RemoteViewModel) {
  // Measure the whole screen so the first frame after a fold or rotation already picks the right
  // layout. 712dp is the 680dp two-pane threshold plus the content's 16dp side gutters.
  // Sheets are separate windows, so they forward hardware volume keys through this.
  CompositionLocalProvider(LocalVolumeKeyHandler provides viewModel::onVolumeKey) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      RemoteScreenContent(viewModel = viewModel, isWideLayout = maxWidth >= 712.dp)
    }
  }
}

@Composable
private fun RemoteScreenContent(viewModel: RemoteViewModel, isWideLayout: Boolean) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  // Collected separately and read only by the Siri indicators, which update with every packet.
  val siriAudioLevel = viewModel.siriAudioLevel.collectAsStateWithLifecycle()
  val session = ui.session
  val connected = session.connectionState == ConnectionState.Connected
  val view = LocalView.current

  val anyModalSheetOpen =
    ui.showDeviceSheet ||
      ui.showAppsSheet ||
      ui.showControlsSheet ||
      ui.showNowPlayingSheet ||
      (ui.showKeyboardSheet && !isWideLayout)

  // On wide/foldable screens, system Back closes the inline keyboard pane back to Now Playing.
  BackHandler(enabled = isWideLayout && ui.showKeyboardSheet && !anyModalSheetOpen) {
    viewModel.closeKeyboardSheet()
  }

  // Opt-in setting: when enabled, Android's system Back gesture/button sends Back (Menu) to TV
  // instead of leaving the app while on the root remote screen.
  BackHandler(
    enabled =
      connected &&
        ui.settings.interceptSystemBack &&
        !anyModalSheetOpen &&
        !(isWideLayout && ui.showKeyboardSheet),
  ) {
    if (ui.settings.hapticsEnabled) {
      view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    viewModel.pressButton(RemoteButton.Menu)
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      RemoteTopBar(
        deviceName = session.activeDevice?.name,
        connectionState = session.connectionState,
        powerState = session.powerState,
        hasActiveTextInput = session.textInput != null,
        isKeyboardPaneOpen = isWideLayout && ui.showKeyboardSheet,
        onOpenDevices = viewModel::openDeviceSheet,
        onOpenApps = viewModel::openAppsSheet,
        onOpenControls = viewModel::openControlsSheet,
        onToggleKeyboard = {
          if (isWideLayout && ui.showKeyboardSheet) {
            viewModel.closeKeyboardSheet()
          } else {
            viewModel.openKeyboardSheet()
          }
        },
        onTogglePower = viewModel::togglePower,
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
    ) {
      val primaryPane =
        @Composable { showCompactNowPlaying: Boolean, modifier: Modifier ->
          RemotePrimaryPane(
            ui = ui,
            connected = connected,
            siriAudioLevel = { siriAudioLevel.value },
            showCompactNowPlaying = showCompactNowPlaying,
            onReconnect = viewModel::reconnect,
            onOpenNowPlaying = viewModel::openNowPlayingSheet,
            onTouch = viewModel::touch,
            onClick = viewModel::click,
            onPressButton = viewModel::pressButton,
            onOpenControlCenter = viewModel::openControlCenter,
            onStartSiri = viewModel::startSiri,
            onStopSiri = viewModel::stopSiri,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSkipBackward = viewModel::skipBackward,
            onSkipForward = viewModel::skipForward,
            onVolumeDown = viewModel::volumeDown,
            onVolumeUp = viewModel::volumeUp,
            onSetVolume = viewModel::setVolume,
            modifier = modifier,
          )
        }

      if (session.activeDevice == null) {
        EmptyStateOnboarding(
          discoveredCount = ui.discoveredDevices.size,
          onOpenDevices = viewModel::openDeviceSheet,
          modifier = Modifier.fillMaxSize(),
        )
      } else if (isWideLayout) {
        // Two-pane layout for unfolded foldables (e.g. Galaxy Z Fold) & tablets.
        Row(
          modifier = Modifier.fillMaxSize().padding(bottom = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          primaryPane(false, Modifier.weight(1f).fillMaxHeight())
          Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.weight(1f).fillMaxHeight(),
          ) {
            Column(
              modifier = Modifier.fillMaxSize().padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              if (ui.showKeyboardSheet) {
                TvKeyboardContent(
                  session = session.textInput,
                  onInsertText = viewModel::insertText,
                  onDeleteBackward = viewModel::deleteBackward,
                  onSetText = viewModel::setText,
                  onClearText = viewModel::clearText,
                  onSubmit = viewModel::submitText,
                  onClose = viewModel::closeKeyboardSheet,
                )
              } else {
                NowPlayingDetailContent(
                  nowPlaying = session.nowPlaying,
                  volumeLevel = session.volumeLevel,
                  supportsAbsoluteVolume = session.supportsAbsoluteVolume,
                  onTogglePlayPause = viewModel::togglePlayPause,
                  onSkipBackward = viewModel::skipBackward,
                  onSkipForward = viewModel::skipForward,
                  onPreviousTrack = viewModel::previousTrack,
                  onNextTrack = viewModel::nextTrack,
                  onSeekTo = viewModel::seekTo,
                  onSetVolume = viewModel::setVolume,
                )
              }
            }
          }
        }
      } else {
        primaryPane(true, Modifier.fillMaxSize().padding(bottom = 14.dp))
      }
    }
  }

  if (ui.showDeviceSheet) {
    DeviceAndPairingSheet(
      savedDevices = ui.savedDevices,
      discoveredDevices = ui.discoveredDevices,
      activeDeviceId = session.activeDevice?.id,
      pairingStep = ui.pairingStep,
      onDismiss = viewModel::closeDeviceSheet,
      onSelectDevice = viewModel::selectDevice,
      onRemoveDevice = viewModel::removeDevice,
      onStartPairing = viewModel::startPairing,
      onStartNowPlayingPairing = viewModel::startNowPlayingPairing,
      onSubmitCompanionPin = viewModel::submitCompanionPin,
      onSubmitAirPlayPin = viewModel::submitAirPlayPin,
      onSkipAirPlay = viewModel::skipAirPlayPairing,
      onCancelPairing = viewModel::cancelPairing,
      onReconnect = viewModel::reconnect,
    )
  }

  if (ui.showAppsSheet) {
    AppsAndProfilesSheet(
      apps = session.apps,
      appIcons = session.appIcons,
      accounts = session.accounts,
      upNextItems = session.upNextItems,
      upNextArtwork = session.upNextArtwork,
      upNextPaginationToken = session.upNextPaginationToken,
      loadingApps = session.appsLoading,
      loadingUpNext = session.upNextLoading,
      onDismiss = viewModel::closeAppsSheet,
      onLaunchApp = viewModel::launchApp,
      onSwitchAccount = viewModel::switchAccount,
      onPlayUpNext = viewModel::playUpNext,
      onMarkWatched = viewModel::markUpNextAsWatched,
      onRemoveFromUpNext = viewModel::removeFromUpNext,
      onRefreshApps = viewModel::refreshApps,
      onRefreshUpNext = viewModel::refreshUpNext,
    )
  }

  if (ui.showControlsSheet) {
    TvControlsSheet(
      connected = connected,
      reduceLoudSoundsEnabled = session.reduceLoudSoundsEnabled,
      lightAppearanceEnabled = session.lightAppearanceEnabled,
      siriRemoteInfo = session.siriRemoteInfo,
      settings = ui.settings,
      onDismiss = viewModel::closeControlsSheet,
      onSetReduceLoudSounds = viewModel::setReduceLoudSounds,
      onSetLightAppearance = viewModel::setSystemAppearanceLight,
      onOpenControlCenter = viewModel::openControlCenter,
      onTriggerScreensaver = viewModel::triggerScreensaver,
      onRefreshRemoteInfo = viewModel::refreshSiriRemoteInfo,
      onSetHapticsEnabled = viewModel::setHapticsEnabled,
      onSetBackgroundServiceEnabled = viewModel::setBackgroundServiceEnabled,
      onSetInterceptSystemBack = viewModel::setInterceptSystemBack,
    )
  }

  // Only present the modal keyboard sheet on compact screens; wide/unfolded layouts render the
  // keyboard inline in the right pane to avoid duplicate keyboard UIs.
  if (ui.showKeyboardSheet && !isWideLayout) {
    TvKeyboardBottomSheet(
      session = session.textInput,
      onDismiss = viewModel::closeKeyboardSheet,
      onInsertText = viewModel::insertText,
      onDeleteBackward = viewModel::deleteBackward,
      onSetText = viewModel::setText,
      onClearText = viewModel::clearText,
      onSubmit = viewModel::submitText,
    )
  }

  if (ui.showNowPlayingSheet) {
    NowPlayingDetailSheet(
      nowPlaying = session.nowPlaying,
      volumeLevel = session.volumeLevel,
      supportsAbsoluteVolume = session.supportsAbsoluteVolume,
      onDismiss = viewModel::closeNowPlayingSheet,
      onTogglePlayPause = viewModel::togglePlayPause,
      onSkipBackward = viewModel::skipBackward,
      onSkipForward = viewModel::skipForward,
      onPreviousTrack = viewModel::previousTrack,
      onNextTrack = viewModel::nextTrack,
      onSeekTo = viewModel::seekTo,
      onSetVolume = viewModel::setVolume,
    )
  }
}

@Composable
private fun RemotePrimaryPane(
  ui: RemoteUiState,
  connected: Boolean,
  siriAudioLevel: () -> Float,
  showCompactNowPlaying: Boolean,
  onReconnect: () -> Unit,
  onOpenNowPlaying: () -> Unit,
  onTouch: (x: Int, y: Int, phase: TouchPhase, timestampNs: Long?) -> Unit,
  onClick: () -> Unit,
  onPressButton: (RemoteButton, holdMs: Long) -> Unit,
  onOpenControlCenter: () -> Unit,
  onStartSiri: () -> Unit,
  onStopSiri: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onSkipBackward: () -> Unit,
  onSkipForward: () -> Unit,
  onVolumeDown: () -> Unit,
  onVolumeUp: () -> Unit,
  onSetVolume: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val session = ui.session
  val context = LocalContext.current
  val view = LocalView.current
  val haptics = ui.settings.hapticsEnabled

  var hasMicPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED,
    )
  }
  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasMicPermission = granted
    }
  var showSiriHoldHint by remember { mutableStateOf(false) }

  LaunchedEffect(showSiriHoldHint) {
    if (showSiriHoldHint) {
      delay(2_600L)
      showSiriHoldHint = false
    }
  }

  fun tapHaptic(long: Boolean = false) {
    if (haptics) {
      view.performHapticFeedback(
        if (long) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK,
      )
    }
  }

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Connection error banner (concise & actionable)
    AnimatedVisibility(
      visible = session.connectionState == ConnectionState.Error && session.connectionError != null,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
          Text(
            text = session.connectionError.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
          )
          FilledTonalIconButton(
            onClick = onReconnect,
            modifier = Modifier.size(34.dp),
          ) {
            Icon(
              Icons.Rounded.Refresh,
              contentDescription = "Retry",
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    // Live Now Playing strip
    if (showCompactNowPlaying && session.nowPlaying.hasContent) {
      NowPlayingCompactCard(
        nowPlaying = session.nowPlaying,
        onExpand = onOpenNowPlaying,
        onTogglePlayPause = {
          tapHaptic()
          onTogglePlayPause()
        },
      )
    }

    // Full-surface eyes-free trackpad with floating Siri listening / hold-hint banner cleanly
    // above the thumb area so it is never obscured while holding the Siri button.
    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
      NavigationPad(
        enabled = connected,
        hapticsEnabled = haptics,
        onTouch = onTouch,
        onClick = onClick,
        onButton = onPressButton,
        modifier = Modifier.fillMaxSize(),
      )

      androidx.compose.animation.AnimatedVisibility(
        visible = session.siriListening || showSiriHoldHint,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
      ) {
        if (session.siriListening) {
          SiriListeningBanner(audioLevel = siriAudioLevel)
        } else {
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            tonalElevation = 6.dp,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
              Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
              Text(
                text = "Hold Siri button to speak",
                style = MaterialTheme.typography.labelLarge,
              )
            }
          }
        }
      }
    }

    // Row 1: Back, TV / Home (hold for Control Center), Siri (hold to speak)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      RemoteActionPill(
        icon = Icons.AutoMirrored.Rounded.ArrowBack,
        label = "Back",
        enabled = connected,
        onClick = {
          tapHaptic()
          onPressButton(RemoteButton.Menu, 30L)
        },
        onLongClick = {
          tapHaptic(long = true)
          onPressButton(RemoteButton.Menu, 800L)
        },
        modifier = Modifier.weight(1f),
      )
      RemoteActionPill(
        icon = Icons.Rounded.Home,
        label = "Home",
        enabled = connected,
        onClick = {
          tapHaptic()
          onPressButton(RemoteButton.Home, 30L)
        },
        onLongClick = {
          tapHaptic(long = true)
          onOpenControlCenter()
        },
        modifier = Modifier.weight(1f),
      )
      SiriPushToTalkPill(
        enabled = connected,
        listening = session.siriListening,
        audioLevel = siriAudioLevel,
        hasMicPermission = hasMicPermission,
        onRequestMicPermission = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        onStartSiri = {
          showSiriHoldHint = false
          tapHaptic(long = true)
          onStartSiri()
        },
        onStopSiri = { heldMs ->
          tapHaptic()
          onStopSiri()
          if (heldMs < 240L) {
            showSiriHoldHint = true
          }
        },
        modifier = Modifier.weight(1f),
      )
    }

    // Row 2: Skip Back 10s, Play / Pause (expressive primary pill), Skip Forward 10s
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      RemoteActionPill(
        icon = Icons.Rounded.Replay10,
        label = null,
        contentDescription = "Skip back 10 seconds",
        enabled = connected,
        onClick = {
          tapHaptic()
          onSkipBackward()
        },
        modifier = Modifier.weight(1f),
      )
      val isPlaying = session.nowPlaying.state == PlaybackState.Playing
      Surface(
        shape = if (isPlaying) RoundedCornerShape(22.dp) else RoundedCornerShape(32.dp),
        color =
          if (connected) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor =
          if (connected) MaterialTheme.colorScheme.onPrimary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
          Modifier.weight(1.35f)
            .height(58.dp)
            .clip(if (isPlaying) RoundedCornerShape(22.dp) else RoundedCornerShape(32.dp))
            .clickable(enabled = connected) {
              tapHaptic()
              onTogglePlayPause()
            },
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            modifier = Modifier.size(30.dp),
          )
        }
      }
      RemoteActionPill(
        icon = Icons.Rounded.Forward10,
        label = null,
        contentDescription = "Skip forward 10 seconds",
        enabled = connected,
        onClick = {
          tapHaptic()
          onSkipForward()
        },
        modifier = Modifier.weight(1f),
      )
    }

    // Row 3: Volume controls (Vol −, Mute or Slider, Vol +, then Mute after a slider)
    val sliderVolume = session.volumeLevel?.takeIf { session.supportsAbsoluteVolume }
    val mutePill =
      @Composable { pillModifier: Modifier ->
        RemoteActionPill(
          icon = Icons.AutoMirrored.Rounded.VolumeOff,
          label = null,
          contentDescription = "Mute",
          enabled = connected,
          onClick = {
            tapHaptic()
            onPressButton(RemoteButton.Mute, 30L)
          },
          modifier = pillModifier,
        )
      }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      RemoteActionPill(
        icon = Icons.AutoMirrored.Rounded.VolumeDown,
        label = null,
        contentDescription = "Volume down",
        enabled = connected,
        onClick = {
          tapHaptic()
          onVolumeDown()
        },
        modifier = Modifier.weight(1f),
      )

      if (sliderVolume != null) {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.weight(1.7f).height(56.dp),
        ) {
          val volumeState = rememberSliderState()
          volumeState.value = sliderVolume
          Slider(
            state = volumeState,
            onValueChange = onSetVolume,
            enabled = connected,
            modifier = Modifier.padding(horizontal = 12.dp),
          )
        }
      } else {
        mutePill(Modifier.weight(1f))
      }

      RemoteActionPill(
        icon = Icons.AutoMirrored.Rounded.VolumeUp,
        label = null,
        contentDescription = "Volume up",
        enabled = connected,
        onClick = {
          tapHaptic()
          onVolumeUp()
        },
        modifier = Modifier.weight(1f),
      )

      if (sliderVolume != null) {
        mutePill(Modifier.weight(0.85f))
      }
    }
  }
}

@Composable
private fun RemoteTopBar(
  deviceName: String?,
  connectionState: ConnectionState,
  powerState: PowerState,
  hasActiveTextInput: Boolean,
  isKeyboardPaneOpen: Boolean,
  onOpenDevices: () -> Unit,
  onOpenApps: () -> Unit,
  onOpenControls: () -> Unit,
  onToggleKeyboard: () -> Unit,
  onTogglePower: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .statusBarsPadding()
        .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    // Device selector pill
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      modifier =
        Modifier.weight(1f, fill = false).clip(CircleShape).clickable(onClick = onOpenDevices),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      ) {
        val dotColor =
          when (connectionState) {
            ConnectionState.Connected ->
              if (powerState.isAwake) Color(0xFF4ADE80) else Color(0xFFFBBF24)
            ConnectionState.Connecting -> MaterialTheme.colorScheme.primary
            ConnectionState.Error -> MaterialTheme.colorScheme.error
            ConnectionState.Disconnected -> MaterialTheme.colorScheme.outline
          }
        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dotColor))
        Text(
          text = deviceName ?: "Choose Apple TV",
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Icon(
          imageVector = Icons.Rounded.ExpandMore,
          contentDescription = "Switch Apple TV",
          modifier = Modifier.size(18.dp),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FilledTonalIconButton(onClick = onOpenApps, enabled = deviceName != null) {
        Icon(Icons.Rounded.Apps, contentDescription = "Apps, Up Next, and profiles")
      }
      FilledTonalIconButton(onClick = onOpenControls) {
        Icon(Icons.Rounded.Tune, contentDescription = "Controls and settings")
      }
      BadgedBox(
        badge = {
          if (hasActiveTextInput) {
            Badge(containerColor = MaterialTheme.colorScheme.primary)
          }
        },
      ) {
        FilledTonalIconButton(
          onClick = onToggleKeyboard,
          enabled = deviceName != null,
          colors =
            if (hasActiveTextInput || isKeyboardPaneOpen) {
              IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            } else {
              IconButtonDefaults.filledTonalIconButtonColors()
            },
        ) {
          Icon(
            Icons.Rounded.Keyboard,
            contentDescription =
              if (isKeyboardPaneOpen) "Close keyboard" else "Keyboard and autofill",
          )
        }
      }
      FilledTonalIconButton(
        onClick = onTogglePower,
        enabled = connectionState == ConnectionState.Connected,
      ) {
        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Wake or sleep Apple TV")
      }
    }
  }
}

@Composable
private fun RemoteActionPill(
  icon: ImageVector,
  label: String?,
  enabled: Boolean,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
  contentDescription: String? = label,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(22.dp)
  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor =
      if (enabled) MaterialTheme.colorScheme.onSurface
      else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
    modifier =
      modifier
        .height(56.dp)
        .clip(shape)
        .combinedClickable(
          enabled = enabled,
          onClick = onClick,
          onLongClick = onLongClick,
        ),
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        modifier = Modifier.size(22.dp),
      )
      if (label != null) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

@Composable
private fun SiriListeningBanner(audioLevel: () -> Float) {
  // Boost quiet RMS levels visually so normal speaking clearly animates the waveform bars.
  val boosted = (audioLevel() * 4.5f).coerceIn(0f, 1f)
  val barWeights = listOf(0.55f, 0.85f, 1.0f, 0.85f, 0.55f)

  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.primary,
    contentColor = MaterialTheme.colorScheme.onPrimary,
    tonalElevation = 6.dp,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
      Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
      Text(
        text = "Listening · release to send",
        style = MaterialTheme.typography.labelLarge,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(18.dp),
      ) {
        barWeights.forEachIndexed { idx, w ->
          val targetHeight = (4f + boosted * w * 14f).dp
          val barHeight by animateDpAsState(targetValue = targetHeight, label = "siri-bar-$idx")
          Box(
            modifier =
              Modifier.width(3.dp)
                .height(barHeight)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onPrimary),
          )
        }
      }
    }
  }
}

@Composable
private fun SiriPushToTalkPill(
  enabled: Boolean,
  listening: Boolean,
  audioLevel: () -> Float,
  hasMicPermission: Boolean,
  onRequestMicPermission: () -> Unit,
  onStartSiri: () -> Unit,
  onStopSiri: (heldMs: Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(28.dp)
  val currentOnRequestMicPermission by rememberUpdatedState(onRequestMicPermission)
  val currentOnStartSiri by rememberUpdatedState(onStartSiri)
  val currentOnStopSiri by rememberUpdatedState(onStopSiri)
  val targetBg =
    when {
      !enabled -> MaterialTheme.colorScheme.surfaceContainerLow
      listening ->
        MaterialTheme.colorScheme.primary.copy(
          alpha = (0.82f + audioLevel() * 0.18f).coerceIn(0.82f, 1f),
        )
      else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
  val containerColor by animateColorAsState(targetValue = targetBg, label = "siri-bg")
  val contentColor =
    when {
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
      listening -> MaterialTheme.colorScheme.onPrimary
      else -> MaterialTheme.colorScheme.onSurface
    }

  Surface(
    shape = shape,
    color = containerColor,
    contentColor = contentColor,
    modifier =
      modifier
        .height(56.dp)
        .clip(shape)
        .semantics { contentDescription = if (listening) "Listening for Siri" else "Hold for Siri" }
        .pointerInput(enabled, hasMicPermission) {
          if (!enabled) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!hasMicPermission) {
              waitForUpOrCancellation()
              currentOnRequestMicPermission()
              return@awaitEachGesture
            }
            val startMs = down.uptimeMillis
            currentOnStartSiri()
            var endMs = startMs
            try {
              val up = waitForUpOrCancellation()
              endMs = up?.uptimeMillis ?: android.os.SystemClock.uptimeMillis()
            } finally {
              currentOnStopSiri((endMs - startMs).coerceAtLeast(0L))
            }
          }
        },
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Mic,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
      )
      Text(
        text = "Hold Siri",
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun EmptyStateOnboarding(
  discoveredCount: Int,
  onOpenDevices: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(
      shape = RoundedCornerShape(32.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
      contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
      modifier = Modifier.size(88.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Tv, contentDescription = null, modifier = Modifier.size(44.dp))
      }
    }
    Text("Control your Apple TV", style = MaterialTheme.typography.headlineSmall)
    Text(
      text =
        if (discoveredCount > 0)
          "Found $discoveredCount Apple TV${if (discoveredCount == 1) "" else "s"} on your Wi-Fi. Pair once with a 4-digit PIN for remote control, trackpad, Now Playing, and password manager autofill."
        else "Connect to the same Wi-Fi as your Apple TV to pair with a 4-digit PIN.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = onOpenDevices) {
      Text(if (discoveredCount > 0) "Pair nearby Apple TV" else "Find Apple TV")
    }
  }
}
