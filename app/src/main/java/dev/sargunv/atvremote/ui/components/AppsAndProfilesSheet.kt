package dev.sargunv.atvremote.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.AppEntry
import dev.sargunv.atvremote.data.UserAccountEntry
import kotlin.math.abs

@OptIn(
  ExperimentalMaterial3Api::class,
  ExperimentalMaterial3ExpressiveApi::class,
  ExperimentalLayoutApi::class,
)
@Composable
fun AppsAndProfilesSheet(
  apps: List<AppEntry>,
  accounts: List<UserAccountEntry>,
  loading: Boolean,
  onDismiss: () -> Unit,
  onLaunchApp: (String) -> Unit,
  onSwitchAccount: (String) -> Unit,
  onRefresh: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var query by remember { mutableStateOf("") }

  val filteredApps =
    remember(apps, query) {
      val q = query.trim()
      if (q.isEmpty()) apps
      else
        apps.filter {
          it.name.contains(q, ignoreCase = true) || it.bundleId.contains(q, ignoreCase = true)
        }
    }

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Apps & profiles", style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = onRefresh) {
          Icon(Icons.Rounded.Refresh, contentDescription = "Refresh apps")
        }
      }

      if (accounts.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "Profiles",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            accounts.forEach { account ->
              AssistChip(
                onClick = { onSwitchAccount(account.accountId) },
                label = { Text(account.name) },
                leadingIcon = {
                  Icon(
                    Icons.Rounded.Person,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                },
              )
            }
          }
        }
      }

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        shape = RoundedCornerShape(24.dp),
        placeholder = { Text("Search installed apps") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(onClick = { query = "" }) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear search")
            }
          }
        },
        modifier = Modifier.fillMaxWidth(),
      )

      if (loading && apps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().height(180.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularWavyProgressIndicator()
        }
      } else if (filteredApps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().height(120.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = if (apps.isEmpty()) "No apps reported yet" else "No matching apps",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(minSize = 104.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
          contentPadding = PaddingValues(bottom = 12.dp),
          modifier = Modifier.fillMaxWidth().height(340.dp),
        ) {
          items(filteredApps, key = { it.bundleId }) { app ->
            AppTile(app = app, onClick = { onLaunchApp(app.bundleId) })
          }
        }
      }
    }
  }
}

@Composable
private fun AppTile(app: AppEntry, onClick: () -> Unit) {
  val accent = remember(app.bundleId) { appAccentColor(app.bundleId) }
  val initials =
    remember(app.name) {
      app.name
        .split(' ', '-', '.')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "TV" }
    }

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
    ) {
      Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = initials,
          style = MaterialTheme.typography.titleMedium,
          color = accent,
        )
      }
      Text(
        text = app.name,
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        minLines = 2,
      )
    }
  }
}

private val AppBadgePalette =
  listOf(
    Color(0xFF7BA7FF),
    Color(0xFFFF8A80),
    Color(0xFF69F0AE),
    Color(0xFFFFD180),
    Color(0xFFEA80FC),
    Color(0xFF80D8FF),
    Color(0xFFFF9E80),
    Color(0xFFB9F6CA),
  )

private fun appAccentColor(bundleId: String): Color =
  AppBadgePalette[abs(bundleId.hashCode()) % AppBadgePalette.size]
