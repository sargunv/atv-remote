package dev.sargunv.atvremote.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoCall
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sargunv.atvremote.data.AppEntry
import dev.sargunv.atvremote.data.UpNextEntry
import dev.sargunv.atvremote.data.UserAccountEntry
import kotlin.math.abs
import kotlinx.coroutines.launch

@OptIn(
  ExperimentalMaterial3Api::class,
  ExperimentalMaterial3ExpressiveApi::class,
  ExperimentalLayoutApi::class,
)
@Composable
fun AppsAndProfilesSheet(
  apps: List<AppEntry>,
  appIcons: Map<String, ByteArray>,
  accounts: List<UserAccountEntry>,
  upNextItems: List<UpNextEntry>,
  upNextArtwork: Map<String, ByteArray>,
  upNextPaginationToken: String?,
  loadingApps: Boolean,
  loadingUpNext: Boolean,
  onDismiss: () -> Unit,
  onLaunchApp: (String) -> Unit,
  onSwitchAccount: (String) -> Unit,
  onPlayUpNext: (UpNextEntry) -> Unit,
  onMarkWatched: (String) -> Unit,
  onRemoveFromUpNext: (String) -> Unit,
  onRefreshApps: () -> Unit,
  onRefreshUpNext: (Boolean) -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  val scope = rememberCoroutineScope()
  val dismissAnimated: () -> Unit = {
    scope
      .launch { sheetState.hide() }
      .invokeOnCompletion {
        if (!sheetState.isVisible) {
          onDismiss()
        }
      }
  }
  var selectedTab by remember { mutableIntStateOf(0) }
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
        Text(
          text = if (selectedTab == 0) "Apps & profiles" else "Up Next",
          style = MaterialTheme.typography.titleLarge,
        )
        IconButton(
          onClick = { if (selectedTab == 0) onRefreshApps() else onRefreshUpNext(false) },
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
        }
      }

      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
          selected = selectedTab == 0,
          onClick = { selectedTab = 0 },
          shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
          icon = {
            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
          },
        ) {
          Text("Apps")
        }
        SegmentedButton(
          selected = selectedTab == 1,
          onClick = {
            selectedTab = 1
            if (upNextItems.isEmpty() && !loadingUpNext) {
              onRefreshUpNext(false)
            }
          },
          shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
          icon = {
            Icon(Icons.Rounded.LiveTv, contentDescription = null, modifier = Modifier.size(18.dp))
          },
        ) {
          Text(if (upNextItems.isNotEmpty()) "Up Next (${upNextItems.size})" else "Up Next")
        }
      }

      if (selectedTab == 0) {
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

        if (loadingApps && apps.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxWidth().height(200.dp),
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
            columns = GridCells.Adaptive(minSize = 108.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
            modifier = Modifier.fillMaxWidth().height(380.dp),
          ) {
            items(filteredApps, key = { it.bundleId }) { app ->
              AppTile(
                app = app,
                iconBytes = appIcons[app.bundleId] ?: app.iconBytes,
                onClick = {
                  onLaunchApp(app.bundleId)
                  dismissAnimated()
                },
              )
            }
          }
        }
      } else {
        UpNextTabContent(
          items = upNextItems,
          artwork = upNextArtwork,
          paginationToken = upNextPaginationToken,
          loading = loadingUpNext,
          onPlay = { item ->
            onPlayUpNext(item)
            dismissAnimated()
          },
          onMarkWatched = onMarkWatched,
          onRemove = onRemoveFromUpNext,
          onLoadMore = { onRefreshUpNext(true) },
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpNextTabContent(
  items: List<UpNextEntry>,
  artwork: Map<String, ByteArray>,
  paginationToken: String?,
  loading: Boolean,
  onPlay: (UpNextEntry) -> Unit,
  onMarkWatched: (String) -> Unit,
  onRemove: (String) -> Unit,
  onLoadMore: () -> Unit,
) {
  if (loading && items.isEmpty()) {
    Box(
      modifier = Modifier.fillMaxWidth().height(220.dp),
      contentAlignment = Alignment.Center,
    ) {
      CircularWavyProgressIndicator()
    }
    return
  }

  if (items.isEmpty()) {
    Box(
      modifier = Modifier.fillMaxWidth().height(180.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "No Up Next items reported by this Apple TV.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
    return
  }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 12.dp),
    modifier = Modifier.fillMaxWidth().height(390.dp),
  ) {
    items(items, key = { it.identifier }) { item ->
      UpNextRow(
        item = item,
        artworkBytes = artwork[item.identifier],
        onPlay = { onPlay(item) },
        onMarkWatched = { onMarkWatched(item.identifier) },
        onRemove = { onRemove(item.identifier) },
      )
    }
    if (!paginationToken.isNullOrBlank()) {
      item(key = "load-more") {
        Box(
          modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
          contentAlignment = Alignment.Center,
        ) {
          FilledTonalButton(onClick = onLoadMore, enabled = !loading) {
            Text(if (loading) "Loading…" else "Load more")
          }
        }
      }
    }
  }
}

@Composable
private fun UpNextRow(
  item: UpNextEntry,
  artworkBytes: ByteArray?,
  onPlay: () -> Unit,
  onMarkWatched: () -> Unit,
  onRemove: () -> Unit,
) {
  val bitmap: ImageBitmap? =
    remember(artworkBytes) {
      artworkBytes?.let { bytes ->
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
          .getOrNull()
      }
    }

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onPlay),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.padding(10.dp),
    ) {
      Box(
        modifier =
          Modifier.width(108.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        if (bitmap != null) {
          Image(
            bitmap = bitmap,
            contentDescription = item.displayTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.displayTitle,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        item.displaySubtitle?.let { sub ->
          Text(
            text = sub,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMarkWatched, modifier = Modifier.size(36.dp)) {
          Icon(
            Icons.Rounded.CheckCircleOutline,
            contentDescription = "Mark as watched",
            modifier = Modifier.size(20.dp),
          )
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
          Icon(
            Icons.Rounded.DeleteOutline,
            contentDescription = "Remove from Up Next",
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun AppTile(app: AppEntry, iconBytes: ByteArray?, onClick: () -> Unit) {
  val decodedIcon: ImageBitmap? =
    remember(iconBytes) {
      iconBytes?.let { bytes ->
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
          .getOrNull()
      }
    }
  val appleStyle = remember(app.bundleId) { appleBuiltInAppStyle(app.bundleId) }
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
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
    ) {
      val iconShape = RoundedCornerShape(12.dp)
      // tvOS native app icons (`ImageKey`) are 5:3 landscape cards (e.g. 400x240); square icons
      // from iTunes Lookup stay 1:1 centered inside the same 5:3 visual height so nothing crops.
      Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f),
        contentAlignment = Alignment.Center,
      ) {
        when {
          decodedIcon != null -> {
            val aspect = decodedIcon.width.toFloat() / decodedIcon.height.coerceAtLeast(1).toFloat()
            val iconModifier =
              if (aspect > 1.2f) {
                Modifier.fillMaxSize().clip(iconShape)
              } else {
                Modifier.aspectRatio(1f).clip(iconShape)
              }
            Image(
              bitmap = decodedIcon,
              contentDescription = app.name,
              contentScale = if (aspect > 1.2f) ContentScale.Fit else ContentScale.Crop,
              modifier = iconModifier,
            )
          }
          appleStyle != null -> {
            Box(
              modifier =
                Modifier.fillMaxSize()
                  .clip(iconShape)
                  .background(Brush.linearGradient(listOf(appleStyle.start, appleStyle.end))),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = appleStyle.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
              )
            }
          }
          else -> {
            Box(
              modifier =
                Modifier.fillMaxSize().clip(iconShape).background(accent.copy(alpha = 0.22f)),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = initials,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
              )
            }
          }
        }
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

private data class BuiltInAppStyle(
  val icon: ImageVector,
  val start: Color,
  val end: Color,
)

private fun appleBuiltInAppStyle(bundleId: String): BuiltInAppStyle? =
  when {
    bundleId == "com.apple.TVWatchList" ->
      BuiltInAppStyle(Icons.Rounded.Tv, Color(0xFF1F242D), Color(0xFF0A0C10))
    bundleId == "com.apple.TVMusic" ->
      BuiltInAppStyle(Icons.Rounded.MusicNote, Color(0xFFFA2D48), Color(0xFFD6193A))
    bundleId == "com.apple.TVPhotos" ->
      BuiltInAppStyle(Icons.Rounded.PhotoLibrary, Color(0xFF5AC8FA), Color(0xFF007AFF))
    bundleId == "com.apple.TVSettings" ->
      BuiltInAppStyle(Icons.Rounded.Settings, Color(0xFF8E8E93), Color(0xFF525258))
    bundleId == "com.apple.TVAppStore" ->
      BuiltInAppStyle(Icons.Rounded.ShoppingBag, Color(0xFF1D9BF0), Color(0xFF0A66C2))
    bundleId == "com.apple.TVPodcasts" ->
      BuiltInAppStyle(Icons.Rounded.Podcasts, Color(0xFFA855F7), Color(0xFF7E22CE))
    bundleId == "com.apple.TVSearch" ->
      BuiltInAppStyle(Icons.Rounded.Search, Color(0xFF38BDF8), Color(0xFF2563EB))
    bundleId == "com.apple.TVHomeSharing" ->
      BuiltInAppStyle(Icons.Rounded.Computer, Color(0xFFF97316), Color(0xFFEA580C))
    bundleId == "com.apple.TVMovies" || bundleId == "com.apple.TVShows" ->
      BuiltInAppStyle(Icons.Rounded.Movie, Color(0xFF3B82F6), Color(0xFF1D4ED8))
    bundleId.contains("Fitness", ignoreCase = true) ->
      BuiltInAppStyle(Icons.Rounded.FitnessCenter, Color(0xFF84CC16), Color(0xFF22C55E))
    bundleId.contains("Arcade", ignoreCase = true) ||
      bundleId.contains("Game", ignoreCase = true) ->
      BuiltInAppStyle(Icons.Rounded.SportsEsports, Color(0xFFFB7185), Color(0xFFE11D48))
    bundleId.contains("FaceTime", ignoreCase = true) ->
      BuiltInAppStyle(Icons.Rounded.VideoCall, Color(0xFF34D399), Color(0xFF059669))
    else -> null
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
