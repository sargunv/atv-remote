package dev.sargunv.atvremote.ui.components

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.DiscoveredAppleTv
import dev.sargunv.atvremote.data.SavedAppleTv
import dev.sargunv.atvremote.ui.PairingStep

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceAndPairingSheet(
  savedDevices: List<SavedAppleTv>,
  discoveredDevices: List<DiscoveredAppleTv>,
  activeDeviceId: String?,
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
  onReconnect: () -> Unit,
) {
  val sheetState = rememberExpandedSheetState()
  val dismissAnimated = rememberAnimatedDismiss(sheetState, onDismiss)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    modifier = Modifier.statusBarsPadding(),
    contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    ForwardVolumeKeysToTv()
    val unpaired = discoveredDevices.filter { disc ->
      savedDevices.none {
        it.id.equals(disc.id, ignoreCase = true) || it.host == disc.host
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Apple TVs", style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = onReconnect) {
          Icon(Icons.Rounded.Refresh, contentDescription = "Reconnect")
        }
      }

      LazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
      ) {
        if (savedDevices.isNotEmpty()) {
          item(key = "paired_header") {
            Text(
              text = "Paired",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          items(savedDevices, key = { "saved_${it.id}" }) { device ->
            val selected = device.id == activeDeviceId
            Surface(
              shape = RoundedCornerShape(20.dp),
              color =
                if (selected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier =
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable {
                  onSelectDevice(device.id)
                  dismissAnimated()
                },
            ) {
              ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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
          item(key = "paired_spacer") { Spacer(Modifier.height(8.dp)) }
        }

        item(key = "nearby_header") {
          Text(
            text = "Nearby on Wi-Fi",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (unpaired.isEmpty()) {
          item(key = "nearby_empty") {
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
          }
        } else {
          items(unpaired, key = { "disc_${it.id}" }) { disc ->
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth(),
            ) {
              ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                leadingContent = { Icon(Icons.Rounded.Tv, contentDescription = null) },
                headlineContent = { Text(disc.name) },
                supportingContent = {
                  Text(listOfNotNull(disc.host, disc.model).joinToString(" · "))
                },
                trailingContent = {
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
                },
              )
            }
          }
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
}

@Composable
private fun PairingDialog(
  step: PairingStep,
  onSubmitCompanionPin: (String) -> Unit,
  onSubmitAirPlayPin: (String) -> Unit,
  onSkipAirPlay: () -> Unit,
  onDismiss: () -> Unit,
) {
  // Keep the PIN while a step only toggles busy, and clear it when pairing moves to another step or
  // restarts after a wrong PIN.
  var pin by remember(step::class, step.targetId) { mutableStateOf("") }
  val autofillManager = LocalAutofillManager.current

  when (step) {
    PairingStep.Idle -> Unit
    is PairingStep.StartingCompanion ->
      PairingProgressDialog(
        title = "Connecting to ${step.target.name}",
        message = "Requesting pairing PIN on your TV…",
        onDismiss = onDismiss,
      )
    is PairingStep.WaitingCompanionPin ->
      PairingPinDialog(
        title = "Step 1 of 2 · Remote & Keyboard",
        message =
          "Enter the 4-digit code shown on ${step.target.name} to enable remote control, keyboard, and apps.",
        pin = pin,
        onPinChange = { pin = it },
        busy = step.busy,
        error = step.error,
        confirmLabel = "Pair",
        onConfirm = { onSubmitCompanionPin(pin) },
        onDismiss = onDismiss,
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
    is PairingStep.StartingAirPlay ->
      PairingProgressDialog(
        title = "Step 2 of 2 · Now Playing",
        message = "Requesting second PIN for Now Playing artwork & scrubber…",
        onDismiss = onDismiss,
      )
    is PairingStep.WaitingAirPlayPin ->
      PairingPinDialog(
        title = "Step 2 of 2 · Now Playing",
        message =
          "Enter the second 4-digit code on ${step.target.name} to enable live Now Playing artwork, timeline scrubbing, and lockscreen controls.",
        pin = pin,
        onPinChange = { pin = it },
        busy = step.busy,
        error = step.error,
        confirmLabel = "Finish",
        onConfirm = { onSubmitAirPlayPin(pin) },
        onDismiss = onDismiss,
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

private val PairingStep.targetId: String?
  get() =
    when (this) {
      PairingStep.Idle -> null
      is PairingStep.StartingCompanion -> target.id
      is PairingStep.WaitingCompanionPin -> target.id
      is PairingStep.StartingAirPlay -> target.id
      is PairingStep.WaitingAirPlayPin -> target.id
      is PairingStep.Failed -> target.id
    }

@Composable
private fun PairingProgressDialog(title: String, message: String, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp))
        Text(message)
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun PairingPinDialog(
  title: String,
  message: String,
  pin: String,
  onPinChange: (String) -> Unit,
  busy: Boolean,
  error: String?,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  dismissButton: @Composable () -> Unit,
) {
  val autofillManager = LocalAutofillManager.current
  AlertDialog(
    onDismissRequest = {
      autofillManager?.cancel()
      onDismiss()
    },
    title = { Text(title) },
    text = {
      DisableAutofillInDialog(autofillManager)
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(message)
        OutlinedTextField(
          value = pin,
          onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) onPinChange(it) },
          label = { Text("4-digit code") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          enabled = !busy,
          isError = error != null,
          supportingText = error?.let { err -> { Text(err) } },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          autofillManager?.cancel()
          onConfirm()
        },
        enabled = pin.length == 4 && !busy,
      ) {
        Text(if (busy) "Verifying…" else confirmLabel)
      }
    },
    dismissButton = dismissButton,
  )
}

/** Keeps Android Autofill / Proton Pass from offering to save transient 4-digit TV pairing PINs. */
@Composable
private fun DisableAutofillInDialog(autofillManager: AutofillManager?) {
  val dialogView = LocalView.current
  DisposableEffect(dialogView, autofillManager) {
    val prev = dialogView.importantForAutofill
    dialogView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    autofillManager?.cancel()
    onDispose {
      autofillManager?.cancel()
      dialogView.importantForAutofill = prev
    }
  }
}
