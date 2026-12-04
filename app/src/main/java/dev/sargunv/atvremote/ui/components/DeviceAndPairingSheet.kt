package dev.sargunv.atvremote.ui.components

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.DiscoveredAppleTv
import dev.sargunv.atvremote.data.SavedAppleTv
import dev.sargunv.atvremote.data.UserSettings
import dev.sargunv.atvremote.ui.PairingStep

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceAndPairingSheet(
  savedDevices: List<SavedAppleTv>,
  discoveredDevices: List<DiscoveredAppleTv>,
  activeDeviceId: String?,
  settings: UserSettings,
  pairingStep: PairingStep,
  onDismiss: () -> Unit,
  onSelectDevice: (String) -> Unit,
  onRemoveDevice: (String) -> Unit,
  onStartPairing: (DiscoveredAppleTv) -> Unit,
  onStartNowPlayingPairing: (SavedAppleTv) -> Unit,
  onSubmitCompanionPin: (String) -> Unit,
  onSubmitAirPlayPin: (String) -> Unit,
  onSkipAirPlay: () -> Unit,
  onCancelPairing: () -> Unit,
  onImportCredentials:
    (
      name: String,
      host: String,
      companionPort: Int?,
      airplayPort: Int,
      companionCreds: String,
      airplayCreds: String?,
      deviceId: String?,
      model: String?,
    ) -> Unit,
  onReconnect: () -> Unit,
  onSetHapticsEnabled: (Boolean) -> Unit,
  onSetBackgroundServiceEnabled: (Boolean) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var importTarget by remember { mutableStateOf<DiscoveredAppleTv?>(null) }
  var showManualImport by remember { mutableStateOf(false) }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Apple TVs", style = MaterialTheme.typography.titleLarge)
        Row {
          IconButton(onClick = onReconnect) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Reconnect")
          }
          FilledTonalButton(onClick = { showManualImport = true }) {
            Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Import")
          }
        }
      }

      if (savedDevices.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Paired",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          savedDevices.forEach { device ->
            val selected = device.id == activeDeviceId
            Surface(
              shape = RoundedCornerShape(20.dp),
              color =
                if (selected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier =
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable {
                  onSelectDevice(device.id)
                },
            ) {
              ListItem(
                colors =
                  ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                  ),
                leadingContent = {
                  Icon(
                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.Tv,
                    contentDescription = null,
                    tint =
                      if (selected) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                },
                headlineContent = { Text(device.name) },
                supportingContent = {
                  val capabilities =
                    if (!device.airplayCredentials.isNullOrBlank())
                      "Remote & Keyboard · Now Playing"
                    else "Remote & Keyboard only"
                  Text("${device.host} · $capabilities")
                },
                trailingContent = {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    if (device.airplayCredentials.isNullOrBlank()) {
                      IconButton(onClick = { onStartNowPlayingPairing(device) }) {
                        Icon(
                          Icons.Rounded.MusicNote,
                          contentDescription = "Enable Now Playing",
                        )
                      }
                    }
                    IconButton(onClick = { onRemoveDevice(device.id) }) {
                      Icon(Icons.Rounded.DeleteOutline, contentDescription = "Forget device")
                    }
                  }
                },
              )
            }
          }
        }
      }

      val unpaired = discoveredDevices.filter { disc ->
        savedDevices.none {
          it.id.equals(disc.id, ignoreCase = true) || it.host == disc.host
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Nearby on Wi-Fi",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (unpaired.isEmpty()) {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text =
                if (discoveredDevices.isEmpty()) "Scanning local Wi-Fi for Apple TVs…"
                else "All nearby Apple TVs are paired.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp),
            )
          }
        } else {
          unpaired.forEach { disc ->
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth(),
            ) {
              ListItem(
                colors =
                  ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                  ),
                leadingContent = { Icon(Icons.Rounded.Tv, contentDescription = null) },
                headlineContent = { Text(disc.name) },
                supportingContent = {
                  Text(
                    listOfNotNull(disc.host, disc.model).joinToString(" · "),
                  )
                },
                trailingContent = {
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(onClick = { importTarget = disc }) {
                      Icon(Icons.Rounded.Key, contentDescription = "Import credentials")
                    }
                    Button(
                      onClick = { onStartPairing(disc) },
                      enabled = disc.companionPort != null && disc.isPairable,
                    ) {
                      Icon(
                        Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                      )
                      Spacer(Modifier.width(4.dp))
                      Text("Pair")
                    }
                  }
                },
              )
            }
          }
        }
      }

      HorizontalDivider()

      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "Preferences",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Haptic feedback", style = MaterialTheme.typography.bodyLarge)
            Text(
              "Tactile ticks on trackpad swipes and taps",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(checked = settings.hapticsEnabled, onCheckedChange = onSetHapticsEnabled)
        }
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Lockscreen & keyboard alerts", style = MaterialTheme.typography.bodyLarge)
            Text(
              "Keep Now Playing controls and keyboard notifications active",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = settings.backgroundServiceEnabled,
            onCheckedChange = onSetBackgroundServiceEnabled,
          )
        }
      }
    }
  }

  if (pairingStep !is PairingStep.Idle) {
    PairingDialog(
      step = pairingStep,
      onSubmitCompanionPin = onSubmitCompanionPin,
      onSubmitAirPlayPin = onSubmitAirPlayPin,
      onSkipAirPlay = onSkipAirPlay,
      onDismiss = onCancelPairing,
    )
  }

  if (showManualImport || importTarget != null) {
    ImportCredentialsDialog(
      discovered = importTarget,
      onDismiss = {
        importTarget = null
        showManualImport = false
      },
      onImport = { name, host, compPort, airPort, compCreds, airCreds ->
        onImportCredentials(
          name,
          host,
          compPort,
          airPort,
          compCreds,
          airCreds,
          importTarget?.id,
          importTarget?.model,
        )
        importTarget = null
        showManualImport = false
      },
    )
  }
}

@Composable
private fun PairingDialog(
  step: PairingStep,
  onSubmitCompanionPin: (String) -> Unit,
  onSubmitAirPlayPin: (String) -> Unit,
  onSkipAirPlay: () -> Unit,
  onDismiss: () -> Unit,
) {
  var pin by remember(step) { mutableStateOf("") }
  val autofillManager = LocalAutofillManager.current

  // Ensure Android Autofill / Proton Pass never offers to save transient 4-digit TV pairing PINs.
  @Composable
  fun DisableAutofillInDialog() {
    val dialogView = LocalView.current
    DisposableEffect(dialogView) {
      val prev = dialogView.importantForAutofill
      dialogView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
      autofillManager?.cancel()
      onDispose {
        autofillManager?.cancel()
        dialogView.importantForAutofill = prev
      }
    }
  }

  when (step) {
    PairingStep.Idle -> Unit
    is PairingStep.StartingCompanion -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connecting to ${step.target.name}") },
        text = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp))
            Text("Requesting pairing PIN on your TV…")
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PairingStep.WaitingCompanionPin -> {
      AlertDialog(
        onDismissRequest = {
          autofillManager?.cancel()
          onDismiss()
        },
        title = { Text("Step 1 of 2 · Remote & Keyboard") },
        text = {
          DisableAutofillInDialog()
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              "Enter the 4-digit code shown on ${step.target.name} to enable remote control, keyboard, and apps.",
            )
            OutlinedTextField(
              value = pin,
              onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) pin = it },
              label = { Text("4-digit code") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              enabled = !step.busy,
              isError = step.error != null,
              supportingText = step.error?.let { err -> { Text(err) } },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        },
        confirmButton = {
          Button(
            onClick = {
              autofillManager?.cancel()
              onSubmitCompanionPin(pin)
            },
            enabled = pin.length == 4 && !step.busy,
          ) {
            Text(if (step.busy) "Verifying…" else "Pair")
          }
        },
        dismissButton = {
          TextButton(
            onClick = {
              autofillManager?.cancel()
              onDismiss()
            },
          ) {
            Text("Cancel")
          }
        },
      )
    }
    is PairingStep.StartingAirPlay -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Step 2 of 2 · Now Playing") },
        text = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp))
            Text("Requesting second PIN for Now Playing artwork & scrubber…")
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PairingStep.WaitingAirPlayPin -> {
      AlertDialog(
        onDismissRequest = {
          autofillManager?.cancel()
          onDismiss()
        },
        title = { Text("Step 2 of 2 · Now Playing") },
        text = {
          DisableAutofillInDialog()
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              "Enter the second 4-digit code on ${step.target.name} to enable live Now Playing artwork, timeline scrubbing, and lockscreen controls.",
            )
            OutlinedTextField(
              value = pin,
              onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) pin = it },
              label = { Text("4-digit code") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              enabled = !step.busy,
              isError = step.error != null,
              supportingText = step.error?.let { err -> { Text(err) } },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        },
        confirmButton = {
          Button(
            onClick = {
              autofillManager?.cancel()
              onSubmitAirPlayPin(pin)
            },
            enabled = pin.length == 4 && !step.busy,
          ) {
            Text(if (step.busy) "Verifying…" else "Finish")
          }
        },
        dismissButton = {
          OutlinedButton(
            onClick = {
              autofillManager?.cancel()
              onSkipAirPlay()
            },
            enabled = !step.busy,
          ) {
            Text("Skip")
          }
        },
      )
    }
    is PairingStep.Failed -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pairing failed") },
        text = { Text(step.message) },
        confirmButton = { Button(onClick = onDismiss) { Text("OK") } },
      )
    }
  }
}

@Composable
private fun ImportCredentialsDialog(
  discovered: DiscoveredAppleTv?,
  onDismiss: () -> Unit,
  onImport:
    (
      name: String,
      host: String,
      companionPort: Int?,
      airplayPort: Int,
      companionCreds: String,
      airplayCreds: String?,
    ) -> Unit,
) {
  var name by remember { mutableStateOf(discovered?.name ?: "Apple TV") }
  var host by remember { mutableStateOf(discovered?.host ?: "") }
  var companionPortText by remember { mutableStateOf(discovered?.companionPort?.toString() ?: "") }
  var companionCreds by remember { mutableStateOf("") }
  var airplayCreds by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Import HAP credentials") },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          "Paste pyatv / domusd credentials (ltpk:ltsk:atv_id:client_id) to skip PIN pairing.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = host,
          onValueChange = { host = it },
          label = { Text("IP / Host") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = companionPortText,
          onValueChange = { companionPortText = it.filter(Char::isDigit) },
          label = { Text("Companion port (optional — auto via mDNS)") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = companionCreds,
          onValueChange = { companionCreds = it },
          label = { Text("Companion credentials") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = airplayCreds,
          onValueChange = { airplayCreds = it },
          label = { Text("AirPlay credentials (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(2.dp))
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onImport(
            name,
            host,
            companionPortText.toIntOrNull(),
            discovered?.airplayPort ?: 7000,
            companionCreds,
            airplayCreds.takeIf { it.isNotBlank() },
          )
        },
        enabled = host.isNotBlank() && companionCreds.count { it == ':' } == 3,
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
