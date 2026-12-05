package dev.sargunv.atvremote.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.RemoteButton
import dev.sargunv.atvremote.data.SiriRemoteStatus
import dev.sargunv.atvremote.data.UserSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvControlsSheet(
  connected: Boolean,
  captionsEnabled: Boolean?,
  reduceLoudSoundsEnabled: Boolean?,
  lightAppearanceEnabled: Boolean?,
  guideSupported: Boolean,
  siriRemoteInfo: SiriRemoteStatus?,
  settings: UserSettings,
  onDismiss: () -> Unit,
  onSetCaptions: (Boolean) -> Unit,
  onSetReduceLoudSounds: (Boolean) -> Unit,
  onSetLightAppearance: (Boolean) -> Unit,
  onOpenControlCenter: () -> Unit,
  onTriggerScreensaver: () -> Unit,
  onPressButton: (RemoteButton) -> Unit,
  onRefreshRemoteInfo: () -> Unit,
  onSetHapticsEnabled: (Boolean) -> Unit,
  onSetBackgroundServiceEnabled: (Boolean) -> Unit,
  onSetInterceptSystemBack: (Boolean) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text("Controls & settings", style = MaterialTheme.typography.titleLarge)

      // Audio & Display settings sent directly via tvOS Companion events
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Text(
            text = "Audio & display",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          BinarySettingRow(
            icon = Icons.Rounded.ClosedCaption,
            title = "Subtitles & captions",
            leftLabel = "Off",
            rightLabel = "On",
            selectedRight = captionsEnabled,
            enabled = connected,
            onSelectLeft = { onSetCaptions(false) },
            onSelectRight = { onSetCaptions(true) },
          )

          BinarySettingRow(
            icon = Icons.Rounded.Hearing,
            title = "Reduce loud sounds",
            leftLabel = "Off",
            rightLabel = "On",
            selectedRight = reduceLoudSoundsEnabled,
            enabled = connected,
            onSelectLeft = { onSetReduceLoudSounds(false) },
            onSelectRight = { onSetReduceLoudSounds(true) },
          )

          BinarySettingRow(
            icon =
              if (lightAppearanceEnabled == true) Icons.Rounded.LightMode
              else Icons.Rounded.DarkMode,
            title = "Appearance",
            leftLabel = "Dark",
            rightLabel = "Light",
            selectedRight = lightAppearanceEnabled,
            enabled = connected,
            onSelectLeft = { onSetLightAppearance(false) },
            onSelectRight = { onSetLightAppearance(true) },
          )
        }
      }

      // Quick TV system & channel actions
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Shortcuts",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            FilledTonalButton(
              onClick = {
                onOpenControlCenter()
                onDismiss()
              },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(8.dp))
              Text("Control Center")
            }
            FilledTonalButton(
              onClick = {
                onTriggerScreensaver()
                onDismiss()
              },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                Icons.Rounded.PhotoLibrary,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.size(8.dp))
              Text("Screensaver")
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            FilledTonalButton(
              onClick = { onPressButton(RemoteButton.ChannelDecrement) },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Text("Ch −")
            }
            FilledTonalButton(
              onClick = {
                onPressButton(RemoteButton.Guide)
                onDismiss()
              },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.Rounded.LiveTv, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(6.dp))
              Text(if (guideSupported) "Guide" else "Guide")
            }
            FilledTonalButton(
              onClick = { onPressButton(RemoteButton.ChannelIncrement) },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                Icons.Rounded.KeyboardArrowUp,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Text("Ch +")
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            FilledTonalButton(
              onClick = { onPressButton(RemoteButton.PageUp) },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Text("Page Up")
            }
            FilledTonalButton(
              onClick = { onPressButton(RemoteButton.PageDown) },
              enabled = connected,
              modifier = Modifier.weight(1f),
            ) {
              Text("Page Down")
            }
          }
        }
      }

      // Physical Siri Remote info reported by tvOS (`FetchSiriRemoteInfo`)
      if (siriRemoteInfo != null) {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Rounded.SettingsRemote,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                  text = siriRemoteInfo.name?.takeIf { it.isNotBlank() } ?: "Paired Siri Remote",
                  style = MaterialTheme.typography.titleMedium,
                )
              }
              IconButton(onClick = onRefreshRemoteInfo, modifier = Modifier.size(32.dp)) {
                Icon(
                  Icons.Rounded.Refresh,
                  contentDescription = "Refresh remote info",
                  modifier = Modifier.size(18.dp),
                )
              }
            }

            val statusParts = buildList {
              add(if (siriRemoteInfo.connected) "Connected" else "Sleeping / disconnected")
              siriRemoteInfo.firmwareVersion
                ?.takeIf { it.isNotBlank() }
                ?.let {
                  add("FW $it")
                }
              if (siriRemoteInfo.supportsFindMy) {
                add("Find My hardware")
              }
            }
              .joinToString(" · ")
            Text(
              text = statusParts,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            siriRemoteInfo.serialNumber
              ?.takeIf { it.isNotBlank() }
              ?.let { serial ->
                Text(
                  text = "Serial $serial",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
          }
        }
      }

      // App-level remote preferences
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Remote settings",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          SettingToggleRow(
            title = "Haptic feedback",
            subtitle = "Tactile ticks on trackpad glides and taps",
            checked = settings.hapticsEnabled,
            onCheckedChange = onSetHapticsEnabled,
          )
          SettingToggleRow(
            title = "Lockscreen & keyboard alerts",
            subtitle = "Keep Now Playing controls and keyboard notifications active",
            checked = settings.backgroundServiceEnabled,
            onCheckedChange = onSetBackgroundServiceEnabled,
          )
          SettingToggleRow(
            title = "System Back controls TV",
            subtitle = "Back gesture sends Back to Apple TV; swipe Home to leave the app",
            checked = settings.interceptSystemBack,
            onCheckedChange = onSetInterceptSystemBack,
          )
        }
      }
      Spacer(Modifier.height(4.dp))
    }
  }
}

@Composable
private fun SettingToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun BinarySettingRow(
  icon: ImageVector,
  title: String,
  leftLabel: String,
  rightLabel: String,
  selectedRight: Boolean?,
  enabled: Boolean,
  onSelectLeft: () -> Unit,
  onSelectRight: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.weight(1f),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Text(text = title, style = MaterialTheme.typography.bodyMedium)
    }
    SingleChoiceSegmentedButtonRow {
      SegmentedButton(
        selected = selectedRight == false,
        onClick = onSelectLeft,
        enabled = enabled,
        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
      ) {
        Text(leftLabel)
      }
      SegmentedButton(
        selected = selectedRight == true,
        onClick = onSelectRight,
        enabled = enabled,
        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
      ) {
        Text(rightLabel)
      }
    }
  }
}
