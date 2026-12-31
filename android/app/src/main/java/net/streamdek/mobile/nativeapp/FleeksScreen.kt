package net.streamdek.mobile.nativeapp

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import net.streamdek.mobile.R

private fun isOnWifi(context: Context): Boolean {
  val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
  val network = manager.activeNetwork ?: return false
  val caps = manager.getNetworkCapabilities(network) ?: return false
  return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

/**
 * Full-screen vertical trailer discovery feed (StreamDek Fleeks), unlocked without a paywall.
 * Reuses existing home/catalog sections, metadata lookups, KinoCheck, TrailerResolver, and
 * TrailerDataSource so previews play natively with the user's real titles and watchlist.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FleeksScreen(
  homeSections: List<MediaSection>,
  watchlist: List<MediaItem>,
  watchedIds: Set<String>,
  hideBottomNavigation: Boolean,
  navigationPosition: String,
  onOpenTitle: (MediaItem) -> Unit,
  onToggleWatchlist: (MediaItem) -> Unit,
  onSwitchToClassicSearch: () -> Unit,
  onOpenHome: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenFleeksSettings: () -> Unit,
  onHideBottomNavigationChange: (Boolean) -> Unit,
  onNavigationPositionChange: (String) -> Unit,
  onReloadFeed: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val prefs = remember(context) { FleeksPrefs(context) }
  val apiClient = remember(context) { StreamDekApiClient(context.applicationContext) }
  val isOnline = rememberIsOnline()

  var category by remember { mutableStateOf(FleeksCategory.ForYou) }
  var filters by remember { mutableStateOf(FleeksFilters()) }
  var showCategorySheet by remember { mutableStateOf(false) }
  var showFilterSheet by remember { mutableStateOf(false) }
  var showOptionsSheet by remember { mutableStateOf(false) }
  var muted by remember { mutableStateOf(prefs.startMuted) }
  var trailerFailures by remember { mutableIntStateOf(0) }
  var showTroubleDialog by remember { mutableStateOf(false) }

  // Build candidate titles from the viewer's real home & catalog sections.
  val availableCatalogs = remember(homeSections) {
    homeSections
      .filter { it.items.isNotEmpty() && !isLiveHeroSection(it.id, it.title) }
      .map { it.id to it.title }
  }
  val allCandidates = remember(homeSections, category, filters, prefs.hiddenIds, watchedIds) {
    val sectionPool = homeSections.filter { section ->
      section.items.isNotEmpty() && !isLiveHeroSection(section.id, section.title) && when (category) {
        FleeksCategory.ForYou -> true
        FleeksCategory.Trending -> section.title.contains("trend", true) || section.title.contains("popular", true) || section.id.contains("trend", true)
        FleeksCategory.New -> section.title.contains("new", true) || section.title.contains("latest", true) || section.title.contains("recent", true) || section.id.contains("new", true)
        FleeksCategory.Upcoming -> section.title.contains("upcoming", true) || section.title.contains("soon", true) || section.id.contains("upcoming", true)
        FleeksCategory.Catalogs -> filters.selectedCatalogIds.isEmpty() || section.id in filters.selectedCatalogIds
      }
    }
    val source = if (sectionPool.isNotEmpty()) sectionPool else homeSections.filter { !isLiveHeroSection(it.id, it.title) }
    val seen = HashSet<String>()
    source.flatMap { it.items }.filter { item ->
      val key = FleeksPrefs.titleKey(item)
      if (!seen.add(key)) return@filter false
      if (item.type.equals("network", true)) return@filter false
      if (key in prefs.hiddenIds) return@filter false
      if (filters.mediaType != "all") {
        val itemType = if (item.type.equals("series", true) || item.type.equals("tv", true)) "tv" else "movie"
        if (itemType != filters.mediaType) return@filter false
      }
      if (!filters.genre.isNullOrBlank() && item.genres.none { it.equals(filters.genre, ignoreCase = true) }) {
        return@filter false
      }
      if (filters.minRating > 0 && (item.rating ?: 0.0) < filters.minRating.toDouble()) {
        return@filter false
      }
      if (filters.decade > 0) {
        val yearNum = item.year?.take(4)?.toIntOrNull()
        if (yearNum == null || yearNum < filters.decade || yearNum >= filters.decade + 10) return@filter false
      }
      if (filters.unwatchedOnly && item.id in watchedIds) return@filter false
      true
    }
  }

  val availableGenres = remember(homeSections) {
    homeSections.flatMap { it.items }.flatMap { it.genres }.filter { it.isNotBlank() }.distinct().sorted().take(24)
  }

  Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
    when {
      !isOnline && allCandidates.isEmpty() -> {
        FleeksStatusState(
          title = stringResource(R.string.fleeks_offline_title),
          body = stringResource(R.string.fleeks_offline_body),
          primaryLabel = stringResource(R.string.fleeks_retry),
          onPrimary = onReloadFeed,
          secondaryLabel = stringResource(R.string.fleeks_classic_search),
          onSecondary = onSwitchToClassicSearch,
        )
      }
      allCandidates.isEmpty() -> {
        FleeksStatusState(
          title = stringResource(R.string.fleeks_empty_title),
          body = stringResource(R.string.fleeks_empty_body),
          primaryLabel = if (filters.activeCount > 0) stringResource(R.string.fleeks_clear_filters) else stringResource(R.string.fleeks_refresh),
          onPrimary = {
            if (filters.activeCount > 0) filters = FleeksFilters() else onReloadFeed()
          },
          secondaryLabel = stringResource(R.string.fleeks_classic_search),
          onSecondary = onSwitchToClassicSearch,
        )
      }
      else -> {
        val pagerState = rememberPagerState(pageCount = { allCandidates.size })
        VerticalPager(
          state = pagerState,
          modifier = Modifier.fillMaxSize(),
          beyondViewportPageCount = 0,
        ) { page ->
          val item = allCandidates[page]
          val active = pagerState.currentPage == page
          val inWatchlist = watchlist.any { it.id == item.id && normalizedMediaType(it.type) == normalizedMediaType(item.type) }
          FleeksCardPage(
            item = item,
            active = active,
            inWatchlist = inWatchlist,
            muted = muted,
            prefs = prefs,
            apiClient = apiClient,
            hideBottomNavigation = hideBottomNavigation,
            navigationPosition = navigationPosition,
            onToggleMute = { muted = !muted },
            onWatch = { onOpenTitle(item) },
            onToggleWatchlist = { onToggleWatchlist(item) },
            onNotInterested = {
              prefs.hideTitle(item)
            },
            onShare = {
              val url = "https://www.themoviedb.org/${if (item.type.equals("tv", true) || item.type.equals("series", true)) "tv" else "movie"}/${item.id}"
              val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, item.title)
                putExtra(Intent.EXTRA_TEXT, "${item.title}\n$url")
              }
              runCatching {
                context.startActivity(Intent.createChooser(send, context.getString(R.string.fleeks_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
              }
            },
            onOpenMore = { showOptionsSheet = true },
            onTrailerFailed = {
              trailerFailures++
              if (trailerFailures >= 3 && !prefs.posterMode) {
                showTroubleDialog = true
              }
            },
            onOpenHome = onOpenHome,
            onOpenSettings = onOpenSettings,
          )
        }
      }
    }

    // Top chrome: category pill + filters + Classic Search switch + optional Home/Settings when nav hidden
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(horizontal = 12.dp, vertical = 10.dp)
        .align(Alignment.TopCenter),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (hideBottomNavigation || navigationPosition == "top") {
        IconButton(
          onClick = onOpenHome,
          modifier = Modifier.size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.48f)),
        ) {
          Icon(Icons.Rounded.Home, contentDescription = stringResource(R.string.fleeks_home), tint = Color.White, modifier = Modifier.size(20.dp))
        }
      }
      Surface(
        onClick = { showCategorySheet = true },
        shape = StreamDekRadius.pill,
        color = Color.Black.copy(alpha = 0.52f),
        contentColor = Color.White,
      ) {
        Text(
          text = categoryLabel(category),
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
          maxLines = 1,
        )
      }
      Surface(
        onClick = { showFilterSheet = true },
        shape = StreamDekRadius.pill,
        color = if (filters.activeCount > 0) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.52f),
        contentColor = if (filters.activeCount > 0) MaterialTheme.colorScheme.onPrimary else Color.White,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(Icons.Rounded.Tune, contentDescription = stringResource(R.string.fleeks_filters), modifier = Modifier.size(16.dp))
          if (filters.activeCount > 0) {
            Text(stringResource(R.string.fleeks_filters_active, filters.activeCount), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
          }
        }
      }
      Spacer(Modifier.weight(1f))
      Surface(
        onClick = onSwitchToClassicSearch,
        shape = StreamDekRadius.pill,
        color = Color.Black.copy(alpha = 0.52f),
        contentColor = Color.White,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.fleeks_classic_search), modifier = Modifier.size(16.dp))
          Text(stringResource(R.string.nav_search), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
      }
      if (hideBottomNavigation || navigationPosition == "top") {
        IconButton(
          onClick = onOpenSettings,
          modifier = Modifier.size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.48f)),
        ) {
          Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.fleeks_settings_shortcut), tint = Color.White, modifier = Modifier.size(19.dp))
        }
      }
    }
  }

  if (showCategorySheet) {
    ModalBottomSheet(onDismissRequest = { showCategorySheet = false }) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(stringResource(R.string.fleeks_settings_section), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
        FleeksCategory.entries.forEach { cat ->
          val selected = cat == category
          Surface(
            onClick = {
              category = cat
              showCategorySheet = false
            },
            shape = StreamDekRadius.cardShape,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              categoryLabel(cat),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
          }
        }
      }
    }
  }

  if (showFilterSheet) {
    FleeksFilterSheet(
      filters = filters,
      availableGenres = availableGenres,
      availableCatalogs = availableCatalogs,
      onChange = { filters = it },
      onDismiss = { showFilterSheet = false },
    )
  }

  if (showOptionsSheet) {
    FleeksOptionsSheet(
      prefs = prefs,
      hideBottomNavigation = hideBottomNavigation,
      navigationPosition = navigationPosition,
      onHideBottomNavigationChange = onHideBottomNavigationChange,
      onNavigationPositionChange = onNavigationPositionChange,
      onSwitchToClassicSearch = {
        showOptionsSheet = false
        onSwitchToClassicSearch()
      },
      onOpenAllSettings = {
        showOptionsSheet = false
        onOpenFleeksSettings()
      },
      onDismiss = { showOptionsSheet = false },
    )
  }

  if (showTroubleDialog) {
    ModalBottomSheet(onDismissRequest = { showTroubleDialog = false }) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(stringResource(R.string.fleeks_trouble_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
        Text(stringResource(R.string.fleeks_trouble_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f))
        Button(
          onClick = {
            prefs.updatePosterMode(true)
            showTroubleDialog = false
          },
          modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.fleeks_continue_posters)) }
        OutlinedButton(
          onClick = {
            showTroubleDialog = false
            onSwitchToClassicSearch()
          },
          modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.fleeks_switch_classic)) }
        TextButton(
          onClick = {
            trailerFailures = 0
            showTroubleDialog = false
          },
          modifier = Modifier.align(Alignment.CenterHorizontally),
        ) { Text(stringResource(R.string.fleeks_try_trailers_again)) }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FleeksCardPage(
  item: MediaItem,
  active: Boolean,
  inWatchlist: Boolean,
  muted: Boolean,
  prefs: FleeksPrefs,
  apiClient: StreamDekApiClient,
  hideBottomNavigation: Boolean,
  navigationPosition: String,
  onToggleMute: () -> Unit,
  onWatch: () -> Unit,
  onToggleWatchlist: () -> Unit,
  onNotInterested: () -> Unit,
  onShare: () -> Unit,
  onOpenMore: () -> Unit,
  onTrailerFailed: () -> Unit,
  onOpenHome: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val context = LocalContext.current
  var detail by remember(item.id, item.type) { mutableStateOf<MediaDetail?>(null) }
  var resolvedSource by remember(item.id, item.type) { mutableStateOf<TrailerPlaybackSource?>(null) }
  var resolving by remember(item.id, item.type) { mutableStateOf(false) }
  var videoReady by remember(item.id, item.type) { mutableStateOf(false) }
  var manualPlay by remember(item.id, item.type) { mutableStateOf(false) }
  var ended by remember(item.id, item.type) { mutableStateOf(false) }
  var replayToken by remember(item.id, item.type) { mutableIntStateOf(0) }
  var condensed by remember(item.id, item.type) { mutableStateOf(false) }
  var showComments by remember(item.id, item.type) { mutableStateOf(false) }

  val shouldAutoplay = prefs.autoplay && !prefs.posterMode && (!prefs.wifiOnly || isOnWifi(context))

  LaunchedEffect(active, item.id, item.type, shouldAutoplay, manualPlay, prefs.posterMode) {
    if (!active) return@LaunchedEffect
    prefs.recordRecent(item)
    if (detail == null) {
      detail = apiClient.fetchDetails(item.type, item.id, item.title, item.year).getOrNull()
    }
    if (prefs.posterMode || (!shouldAutoplay && !manualPlay)) return@LaunchedEffect
    if (resolvedSource != null || resolving) return@LaunchedEffect
    resolving = true
    val loadedDetail = detail
    val kinocheckKey = kinocheckTrailerKey(item.id, item.type, context)
    val preferredUrl = kinocheckKey?.let { "https://www.youtube.com/watch?v=$it" }
    val primaryUrl = loadedDetail?.trailerUrl.orEmpty()
    val alternates = loadedDetail?.trailerKeys?.map { "https://www.youtube.com/watch?v=$it" }.orEmpty()
    if (primaryUrl.isBlank() && preferredUrl == null && alternates.isEmpty()) {
      resolving = false
      return@LaunchedEffect
    }
    val res = resolveTrailerPlaybackSource(
      url = primaryUrl.ifBlank { preferredUrl.orEmpty() },
      maxHeight = 720,
      alternates = alternates,
      preferredUrl = preferredUrl,
      preferredFirst = true,
      allowShortForm = true,
    )
    resolving = false
    if (res.source != null) {
      resolvedSource = res.source
    } else {
      onTrailerFailed()
    }
  }

  LaunchedEffect(active, videoReady, prefs.autoCondense, ended) {
    if (!active || !videoReady || !prefs.autoCondense || ended) {
      condensed = false
      return@LaunchedEffect
    }
    delay(4_500L)
    condensed = true
  }

  val artwork = detail?.backdrop?.takeIf { it.isNotBlank() }
    ?: item.backdrop?.takeIf { it.isNotBlank() }
    ?: detail?.poster?.takeIf { it.isNotBlank() }
    ?: item.poster

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .clickable(interactionSource = null, indication = null) {
        if (condensed) condensed = false else if (!shouldAutoplay && resolvedSource == null) manualPlay = true
      },
  ) {
    // Blurred backdrop underneath so letterboxed/cinematic frames look rich.
    if (!artwork.isNullOrBlank()) {
      AsyncImage(
        model = artwork,
        contentDescription = null,
        modifier = Modifier.fillMaxSize().blur(24.dp),
        contentScale = ContentScale.Crop,
      )
      Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
    }
    // Crisp poster/still until video paints its first frame.
    val posterArt = item.poster?.takeIf { it.isNotBlank() } ?: artwork
    if (!posterArt.isNullOrBlank()) {
      AsyncImage(
        model = posterArt,
        contentDescription = item.title,
        modifier = Modifier.fillMaxSize(),
        contentScale = if (prefs.videoFit == FleeksVideoFit.Whole) ContentScale.Fit else ContentScale.Crop,
      )
    }

    // Active trailer video player.
    val src = resolvedSource
    if (active && !prefs.posterMode && src != null && !ended) {
      FleeksVideoSurface(
        source = src,
        playing = active && (shouldAutoplay || manualPlay),
        muted = muted,
        fit = prefs.videoFit,
        replayToken = replayToken,
        onReady = { videoReady = true },
        onError = {
          videoReady = false
          resolvedSource = null
          onTrailerFailed()
        },
        onEnded = { ended = true },
      )
    }

    // Scrim for crisp legibility over bright frames.
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.52f),
            0.25f to Color.Transparent,
            0.55f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.88f),
          ),
        ),
    )

    // Right-side action rail.
    val bottomClearance = if (hideBottomNavigation) 28.dp else 94.dp
    Column(
      modifier = Modifier
        .align(Alignment.BottomEnd)
        .navigationBarsPadding()
        .padding(end = 12.dp, bottom = bottomClearance),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      if (navigationPosition == "side") {
        FleeksActionIcon(Icons.Rounded.Home, stringResource(R.string.fleeks_home), Color.White, onOpenHome)
      }
      FleeksActionIcon(
        icon = if (inWatchlist) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
        label = if (inWatchlist) stringResource(R.string.detail_saved) else stringResource(R.string.detail_save),
        tint = if (inWatchlist) MaterialTheme.colorScheme.primary else Color.White,
        onClick = onToggleWatchlist,
      )
      val commentCount = detail?.traktComments?.size ?: 0
      if (commentCount > 0) {
        FleeksActionIcon(Icons.Rounded.Forum, "$commentCount", Color.White) { showComments = true }
      }
      FleeksActionIcon(Icons.Rounded.ThumbDown, stringResource(R.string.fleeks_hide_title), Color.White, onNotInterested)
      FleeksActionIcon(Icons.Rounded.Share, stringResource(R.string.fleeks_share), Color.White, onShare)
      if (!prefs.posterMode && src != null) {
        FleeksActionIcon(
          icon = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
          label = stringResource(if (muted) R.string.fleeks_unmute else R.string.fleeks_mute),
          tint = Color.White,
          onClick = onToggleMute,
        )
      }
      if (ended && src != null) {
        FleeksActionIcon(Icons.Rounded.Replay, stringResource(R.string.fleeks_replay), Color.White) {
          ended = false
          replayToken++
        }
      }
      FleeksActionIcon(Icons.Rounded.MoreVert, stringResource(R.string.fleeks_more_options), Color.White, onOpenMore)
      if (navigationPosition == "side") {
        FleeksActionIcon(Icons.Rounded.Settings, stringResource(R.string.fleeks_settings_shortcut), Color.White, onOpenSettings)
      }
    }

    // Bottom-left metadata + Watch Now CTA.
    Column(
      modifier = Modifier
        .align(Alignment.BottomStart)
        .navigationBarsPadding()
        .padding(start = 16.dp, end = 82.dp, bottom = bottomClearance),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val typeLabel = if (item.type.equals("tv", true) || item.type.equals("series", true)) {
        stringResource(R.string.fleeks_type_series)
      } else {
        stringResource(R.string.fleeks_type_movie)
      }
      val metaParts = buildList {
        add(typeLabel)
        item.year?.takeIf { it.isNotBlank() }?.let(this::add)
        item.rating?.takeIf { it > 0 }?.let { add("★ ${"%.1f".format(it)}") }
        detail?.certification?.takeIf { it.isNotBlank() }?.let(this::add)
      }
      Text(
        metaParts.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = Color.White.copy(alpha = 0.82f),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        item.title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Black,
        color = Color.White,
        maxLines = if (condensed) 1 else 2,
        overflow = TextOverflow.Ellipsis,
      )
      AnimatedVisibility(visible = !condensed, enter = fadeIn(), exit = fadeOut()) {
        val synopsis = detail?.description?.takeIf { it.isNotBlank() } ?: item.description
        if (synopsis.isNotBlank()) {
          Text(
            synopsis,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.84f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
          onClick = onWatch,
          shape = StreamDekRadius.pill,
          colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
          contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        ) {
          Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.fleeks_watch_now), fontWeight = FontWeight.Black, maxLines = 1)
        }
        if (!prefs.posterMode && !shouldAutoplay && src == null && !resolving) {
          OutlinedButton(
            onClick = { manualPlay = true },
            shape = StreamDekRadius.pill,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
          ) {
            Text(stringResource(R.string.fleeks_play_trailer), color = Color.White, maxLines = 1)
          }
        } else if (resolving) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
        }
      }
    }
  }

  if (showComments && detail != null) {
    val comments = detail?.traktComments.orEmpty()
    ModalBottomSheet(onDismissRequest = { showComments = false }) {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(stringResource(R.string.fleeks_comments_count, comments.size), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
        Text(stringResource(R.string.fleeks_comments_source), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        comments.forEach { comment ->
          Surface(
            shape = StreamDekRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(comment.author.ifBlank { "Viewer" }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
              Text(comment.body, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FleeksActionIcon(
  icon: ImageVector,
  label: String,
  tint: Color,
  onClick: () -> Unit,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier.clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.46f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
    }
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      color = Color.White.copy(alpha = 0.90f),
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = 2.dp),
    )
  }
}

@Composable
private fun FleeksStatusState(
  title: String,
  body: String,
  primaryLabel: String,
  onPrimary: () -> Unit,
  secondaryLabel: String,
  onSecondary: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = TextAlign.Center)
    Spacer(Modifier.height(10.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f), textAlign = TextAlign.Center)
    Spacer(Modifier.height(22.dp))
    Button(onClick = onPrimary, shape = StreamDekRadius.pill) { Text(primaryLabel, fontWeight = FontWeight.Bold) }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = onSecondary) { Text(secondaryLabel, color = Color.White.copy(alpha = 0.85f)) }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FleeksFilterSheet(
  filters: FleeksFilters,
  availableGenres: List<String>,
  availableCatalogs: List<Pair<String, String>>,
  onChange: (FleeksFilters) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.fleeks_filters), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
        TextButton(onClick = { onChange(FleeksFilters()) }) { Text(stringResource(R.string.fleeks_clear_filters)) }
      }
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("all" to R.string.fleeks_filter_all, "movie" to R.string.fleeks_filter_movies, "tv" to R.string.fleeks_filter_series).forEach { (key, labelRes) ->
          FilterChip(
            selected = filters.mediaType == key,
            onClick = { onChange(filters.copy(mediaType = key)) },
            label = { Text(stringResource(labelRes)) },
          )
        }
      }
      Text(stringResource(R.string.fleeks_filter_rating), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 5, 6, 7, 8).forEach { r ->
          FilterChip(
            selected = filters.minRating == r,
            onClick = { onChange(filters.copy(minRating = r)) },
            label = { Text(if (r == 0) stringResource(R.string.fleeks_filter_any) else stringResource(R.string.fleeks_rating_at_least, r)) },
          )
        }
      }
      Text(stringResource(R.string.fleeks_filter_decade), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 1990, 2000, 2010, 2020).forEach { d ->
          FilterChip(
            selected = filters.decade == d,
            onClick = { onChange(filters.copy(decade = d)) },
            label = { Text(if (d == 0) stringResource(R.string.fleeks_filter_any) else stringResource(R.string.fleeks_decade, d)) },
          )
        }
      }
      if (availableGenres.isNotEmpty()) {
        Text(stringResource(R.string.fleeks_filter_genre), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          FilterChip(
            selected = filters.genre == null,
            onClick = { onChange(filters.copy(genre = null)) },
            label = { Text(stringResource(R.string.fleeks_filter_any)) },
          )
          availableGenres.forEach { g ->
            FilterChip(
              selected = filters.genre.equals(g, true),
              onClick = { onChange(filters.copy(genre = if (filters.genre.equals(g, true)) null else g)) },
              label = { Text(g) },
            )
          }
        }
      }
      if (availableCatalogs.isNotEmpty()) {
        Text(stringResource(R.string.fleeks_filter_catalogs), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          availableCatalogs.take(12).forEach { (id, title) ->
            val selected = id in filters.selectedCatalogIds
            FilterChip(
              selected = selected,
              onClick = {
                val next = if (selected) filters.selectedCatalogIds - id else filters.selectedCatalogIds + id
                onChange(filters.copy(selectedCatalogIds = next))
              },
              label = { Text(title, maxLines = 1) },
            )
          }
        }
      }
      Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.fleeks_filter_unwatched), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = filters.unwatchedOnly, onCheckedChange = { onChange(filters.copy(unwatchedOnly = it)) })
      }
      Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), shape = StreamDekRadius.thumbShape) {
        Text(stringResource(R.string.fleeks_done), fontWeight = FontWeight.Bold)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FleeksOptionsSheet(
  prefs: FleeksPrefs,
  hideBottomNavigation: Boolean,
  navigationPosition: String,
  onHideBottomNavigationChange: (Boolean) -> Unit,
  onNavigationPositionChange: (String) -> Unit,
  onSwitchToClassicSearch: () -> Unit,
  onOpenAllSettings: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(stringResource(R.string.fleeks_options), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
      OptionSwitch(stringResource(R.string.fleeks_autoplay), prefs.autoplay, prefs::updateAutoplay)
      OptionSwitch(stringResource(R.string.fleeks_start_muted), prefs.startMuted, prefs::updateStartMuted)
      OptionSwitch(stringResource(R.string.fleeks_wifi_only), prefs.wifiOnly, prefs::updateWifiOnly)
      OptionSwitch(stringResource(R.string.fleeks_poster_mode), prefs.posterMode, prefs::updatePosterMode)
      OptionSwitch(stringResource(R.string.fleeks_auto_condense), prefs.autoCondense, prefs::updateAutoCondense)
      OptionSwitch(stringResource(R.string.fleeks_hide_nav), hideBottomNavigation, onHideBottomNavigationChange)
      Text(stringResource(R.string.fleeks_framing), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
          FleeksVideoFit.Fill to R.string.fleeks_fit_fill,
          FleeksVideoFit.Whole to R.string.fleeks_fit_whole,
          FleeksVideoFit.Cinematic to R.string.fleeks_fit_cinematic,
        ).forEach { (fit, labelRes) ->
          FilterChip(
            selected = prefs.videoFit == fit,
            onClick = { prefs.updateVideoFit(fit) },
            label = { Text(stringResource(labelRes)) },
          )
        }
      }
      Text(stringResource(R.string.fleeks_navigation_position), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("bottom" to R.string.fleeks_home, "top" to R.string.fleeks_navigation_top, "side" to R.string.fleeks_navigation_side).forEach { (key, labelRes) ->
          FilterChip(
            selected = navigationPosition == key,
            onClick = { onNavigationPositionChange(key) },
            label = { Text(stringResource(labelRes)) },
          )
        }
      }
      if (prefs.hiddenIds.isNotEmpty()) {
        TextButton(onClick = prefs::clearHidden, modifier = Modifier.fillMaxWidth()) {
          Text("${stringResource(R.string.fleeks_clear_hidden)} (${prefs.hiddenIds.size})")
        }
      }
      OutlinedButton(onClick = onOpenAllSettings, modifier = Modifier.fillMaxWidth(), shape = StreamDekRadius.thumbShape) {
        Text(stringResource(R.string.fleeks_all_settings))
      }
      Button(onClick = onSwitchToClassicSearch, modifier = Modifier.fillMaxWidth(), shape = StreamDekRadius.thumbShape) {
        Text(stringResource(R.string.fleeks_switch_classic), fontWeight = FontWeight.Bold)
      }
    }
  }
}

@Composable
private fun OptionSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun categoryLabel(category: FleeksCategory): String = when (category) {
  FleeksCategory.ForYou -> stringResource(R.string.fleeks_category_for_you)
  FleeksCategory.Trending -> stringResource(R.string.fleeks_category_trending)
  FleeksCategory.New -> stringResource(R.string.fleeks_category_new)
  FleeksCategory.Upcoming -> stringResource(R.string.fleeks_category_upcoming)
  FleeksCategory.Catalogs -> stringResource(R.string.fleeks_category_catalogs)
}
