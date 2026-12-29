package net.streamdek.mobile.nativeapp

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.chrisbanes.haze.rememberHazeState
import net.streamdek.mobile.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.streamdek.mobile.nativeapp.mediaserver.EMBY_PROVIDER_ID
import net.streamdek.mobile.nativeapp.mediaserver.SILO_PROVIDER_ID
import net.streamdek.mobile.nativeapp.mediaserver.JELLYFIN_PROVIDER_ID
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerReachability
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerReference
import net.streamdek.mobile.nativeapp.mediaserver.PLEX_PROVIDER_ID
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerResume
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerRow
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerUiState
import net.streamdek.mobile.nativeapp.mediaserver.OfflineReason
import net.streamdek.mobile.nativeapp.mediaserver.inPageOrder

/*
 * The Plex page, the combined Library page and the Plex mark on Plex lists.
 *
 * Their own file on purpose: StreamDekNativeApp.kt compiles to one JVM class at the class-file
 * limit (65,535 constants), and anything added there can stop the debug build with "Class too
 * large". These screens take plain values rather than the app state, so they need nothing private
 * to that file.
 */

/** How far the list scrolls before a header has fully condensed. */
private val CondenseDistance = 96.dp

/** 0 at the top of the list, 1 once it has scrolled [distancePx] or past its first item. */
private fun LazyListState.condenseProgress(distancePx: Float): Float =
  if (firstVisibleItemIndex > 0) 1f else (firstVisibleItemScrollOffset / distancePx).coerceIn(0f, 1f)

/**
 * The Plex colour wash: purple, blue, red and green fields of light drifting slowly behind a Plex
 * page. Drawn by this modifier behind the node's content - put it after the page's glass source so
 * the header's glass picks it up. Quieter on a light theme, and still when the app's reduced-motion
 * setting is on. The drift is read while drawing, so it redraws the wash and recomposes nothing.
 */
@Composable
internal fun Modifier.plexAmbientGlow(): Modifier {
  val motionless = LocalMotionSettings.current.motionless
  val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val strength = if (dark) 0.34f else 0.18f
  val drift: State<Float> = if (motionless) {
    remember { mutableFloatStateOf(0.5f) }
  } else {
    rememberInfiniteTransition(label = "plexAmbient").animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(durationMillis = 18_000, easing = LinearEasing), RepeatMode.Reverse),
      label = "plexAmbientDrift",
    )
  }
  return drawBehind {
    val d = drift.value
    val w = size.width
    val h = size.height
    val radius = maxOf(w, h) * 0.55f
    fun glow(color: Color, x: Float, y: Float, scale: Float = 1f) {
      val center = Offset(x * w, y * h)
      drawCircle(
        brush = Brush.radialGradient(listOf(color.copy(alpha = strength), color.copy(alpha = 0f)), center = center, radius = radius * scale),
        radius = radius * scale,
        center = center,
      )
    }
    glow(PlexAmbientPurple, 0.10f + 0.10f * d, 0.06f + 0.05f * d, 1.05f)
    glow(PlexAmbientBlue, 0.92f - 0.08f * d, 0.12f + 0.08f * d)
    glow(PlexAmbientRed, 0.18f + 0.06f * d, 0.58f - 0.07f * d, 0.9f)
    glow(PlexAmbientGreen, 0.86f - 0.10f * d, 0.78f - 0.05f * d, 0.95f)
  }
}

private val PlexAmbientPurple = Color(0xFF8B5CF6)
private val PlexAmbientBlue = Color(0xFF3B82F6)
private val PlexAmbientRed = Color(0xFFEF4444)
private val PlexAmbientGreen = Color(0xFF22C55E)

/**
 * Jellyfin's colour wash: orange and red fields of light rising out of black, drifting as Plex's
 * does. The page is first taken down toward black in a dark theme, so the colours glow rather than
 * tint grey; on a light theme it stays a light touch.
 */
@Composable
internal fun Modifier.jellyfinAmbientGlow(): Modifier {
  val motionless = LocalMotionSettings.current.motionless
  val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val strength = if (dark) 0.34f else 0.16f
  val drift: State<Float> = if (motionless) {
    remember { mutableFloatStateOf(0.5f) }
  } else {
    rememberInfiniteTransition(label = "jellyfinAmbient").animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(durationMillis = 18_000, easing = LinearEasing), RepeatMode.Reverse),
      label = "jellyfinAmbientDrift",
    )
  }
  return drawBehind {
    if (dark) drawRect(Color.Black.copy(alpha = 0.55f))
    val d = drift.value
    val w = size.width
    val h = size.height
    val radius = maxOf(w, h) * 0.55f
    fun glow(color: Color, x: Float, y: Float, scale: Float = 1f, weight: Float = 1f) {
      val center = Offset(x * w, y * h)
      drawCircle(
        brush = Brush.radialGradient(listOf(color.copy(alpha = strength * weight), color.copy(alpha = 0f)), center = center, radius = radius * scale),
        radius = radius * scale,
        center = center,
      )
    }
    glow(JellyfinAmbientOrange, 0.12f + 0.10f * d, 0.08f + 0.05f * d, 1.05f)
    glow(JellyfinAmbientRed, 0.90f - 0.08f * d, 0.16f + 0.08f * d)
    glow(JellyfinAmbientEmber, 0.20f + 0.06f * d, 0.62f - 0.07f * d, 0.9f, 0.8f)
    glow(JellyfinAmbientCrimson, 0.84f - 0.10f * d, 0.82f - 0.05f * d, 0.95f)
  }
}

private val JellyfinAmbientOrange = Color(0xFFF97316)
private val JellyfinAmbientRed = Color(0xFFEF4444)
private val JellyfinAmbientEmber = Color(0xFFEA580C)
private val JellyfinAmbientCrimson = Color(0xFFB91C1C)

/** Each server page's scroll position, kept as provider, first visible item and offset. */
private val MediaServerListStatesSaver = androidx.compose.runtime.saveable.listSaver<MutableMap<String, LazyListState>, Any>(
  save = { states -> states.flatMap { (provider, state) -> listOf(provider, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) } },
  restore = { saved ->
    saved.chunked(3).associateTo(mutableMapOf()) { entry -> entry[0] as String to LazyListState(entry[1] as Int, entry[2] as Int) }
  },
)

/**
 * The media page: the viewer's own libraries, in StreamDek's look.
 *
 * One page for every connected server. With only Plex or only Jellyfin it is that server's page;
 * with both, a Plex / Jellyfin switch sits in the header and the two pages sit side by side, so a
 * swipe moves between them too. Each page carries its server's Continue Watching first, then Next
 * Up where the server has it, each enabled library's Recently Added, the libraries themselves and
 * their collections, grouped under their server when there is more than one. The header condenses
 * into a floating glass pill as the page scrolls, and the colour wash is the server's own.
 */
@Composable
internal fun PlexTab(
  plexState: MediaServerUiState,
  jellyfinState: MediaServerUiState,
  initialProvider: String,
  serverContinueWatching: List<MediaServerResume>,
  pageRows: List<MediaServerRow>,
  pageLoading: Boolean,
  continueWatchingStyle: ContinueWatchingStyle,
  homeCardTextMode: HomeCardTextMode,
  watchlist: List<MediaItem>,
  headerStyle: HeaderStyle,
  plexAmbient: Boolean,
  jellyfinAmbient: Boolean,
  embyState: MediaServerUiState = MediaServerUiState(provider = EMBY_PROVIDER_ID),
  siloState: MediaServerUiState = MediaServerUiState(provider = SILO_PROVIDER_ID),
  embyAmbient: Boolean = true,
  onLoad: (Boolean) -> Unit,
  onProviderShown: (String) -> Unit,
  onOpen: (MediaItem) -> Unit,
  onOpenCollection: (MediaItem) -> Unit,
  onPlayContinueWatching: (MediaItem) -> Unit,
  onViewAll: (HomeRow) -> Unit,
  onToggleWatchlist: (MediaItem) -> Unit,
  onMarkWatched: (MediaItem) -> Unit,
  onMarkEarlierEpisodesWatched: (MediaItem) -> Unit,
  onRestartFromBeginning: (MediaItem) -> Unit,
  onRemoveFromContinueWatching: (MediaItem) -> Unit,
  onOpenSettings: (String) -> Unit,
) {
  fun stateOf(provider: String) = when (provider) {
    JELLYFIN_PROVIDER_ID -> jellyfinState
    EMBY_PROVIDER_ID -> embyState
    SILO_PROVIDER_ID -> siloState
    else -> plexState
  }
  fun ambientOf(provider: String) = when (provider) {
    JELLYFIN_PROVIDER_ID -> jellyfinAmbient
    EMBY_PROVIDER_ID -> embyAmbient
    SILO_PROVIDER_ID -> true
    else -> plexAmbient
  }
  val providers = remember(plexState.navigationVisible, jellyfinState.navigationVisible, embyState.navigationVisible, siloState.navigationVisible, jellyfinState.linked, embyState.linked, siloState.linked, plexState.linked) {
    buildList {
      if (plexState.navigationVisible) add(PLEX_PROVIDER_ID)
      if (jellyfinState.navigationVisible) add(JELLYFIN_PROVIDER_ID)
      if (embyState.navigationVisible) add(EMBY_PROVIDER_ID)
      if (siloState.navigationVisible) add(SILO_PROVIDER_ID)
    }.ifEmpty {
      listOf(
        when {
          plexState.linked -> PLEX_PROVIDER_ID
          jellyfinState.linked -> JELLYFIN_PROVIDER_ID
          embyState.linked -> EMBY_PROVIDER_ID
          siloState.linked -> SILO_PROVIDER_ID
          else -> PLEX_PROVIDER_ID
        },
      )
    }
  }
  val linked = plexState.linked || jellyfinState.linked || embyState.linked || siloState.linked
  LaunchedEffect(linked) { if (linked) onLoad(false) }
  val pagerState = androidx.compose.foundation.pager.rememberPagerState(
    initialPage = providers.indexOf(initialProvider).coerceAtLeast(0),
    pageCount = { providers.size },
  )
  val current = providers.getOrElse(pagerState.currentPage) { providers.first() }
  LaunchedEffect(current) { onProviderShown(current) }
  // Saved with the tab, so coming back from a title, another tab or View All lands where the viewer was.
  val listStates = rememberSaveable(saver = MediaServerListStatesSaver) { mutableMapOf<String, LazyListState>() }
  fun listStateOf(provider: String) = listStates.getOrPut(provider) { LazyListState() }
  val currentList = listStateOf(current)
  ReportScrollTop { currentList.firstVisibleItemIndex == 0 && currentList.firstVisibleItemScrollOffset == 0 }
  val loading = pageLoading || plexState.refreshing || jellyfinState.refreshing || embyState.refreshing
  val density = LocalDensity.current
  var headerHeight by remember { mutableStateOf(120.dp) }
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val currentState = stateOf(current)

  Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    // The glass samples everything in here, each page's colour wash included.
    Box(modifier = Modifier.fillMaxSize()) {
      androidx.compose.foundation.pager.HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
        key = { providers.getOrElse(it) { "provider-$it" } },
      ) { page ->
        val provider = providers.getOrNull(page) ?: return@HorizontalPager
        MediaServerProviderPage(
          provider = provider,
          state = stateOf(provider),
          listState = listStateOf(provider),
          serverContinueWatching = serverContinueWatching,
          pageRows = pageRows,
          loading = loading,
          ambient = ambientOf(provider),
          headerBottom = headerHeight,
          continueWatchingStyle = continueWatchingStyle,
          homeCardTextMode = homeCardTextMode,
          watchlist = watchlist,
          onOpen = onOpen,
          onOpenCollection = onOpenCollection,
          onPlayContinueWatching = onPlayContinueWatching,
          onViewAll = onViewAll,
          onToggleWatchlist = onToggleWatchlist,
          onMarkWatched = onMarkWatched,
          onMarkEarlierEpisodesWatched = onMarkEarlierEpisodesWatched,
          onRestartFromBeginning = onRestartFromBeginning,
          onRemoveFromContinueWatching = onRemoveFromContinueWatching,
          onOpenSettings = { onOpenSettings(provider) },
          onRetry = { onLoad(true) },
        )
      }
    }
    // The header stays put and has nothing behind it, scrolled or not: the page's colour shows
    // through. The lists begin below it and fade out at its edge, so titles pass out of sight
    // beneath it rather than behind its words.
    Box(
      modifier = Modifier.align(Alignment.TopCenter).zIndex(5f).fillMaxWidth()
        .onSizeChanged { size -> headerHeight = with(density) { size.height.toDp() } }
        .statusBarsPadding()
        .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
    ) {
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (current == PLEX_PROVIDER_ID) {
            Image(painterResource(R.drawable.plex_logo), contentDescription = null, modifier = Modifier.size(36.dp).clip(CircleShape))
          } else {
            MediaServerLogo(current, 34.dp)
          }
          Column(Modifier.weight(1f)) {
            Text(
              stringResource(mediaServerBrand(current).name),
              style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground, maxLines = 1,
            )
            val enabledServers = currentState.servers.filter { it.enabled }
            val subtitle = listOfNotNull(currentState.accountName, enabledServers.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.name }).joinToString(" · ")
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          if (loading) {
            CircularProgressIndicator(modifier = Modifier.padding(horizontal = 12.dp).size(18.dp), strokeWidth = 2.dp, color = accentOf(current))
          } else {
            IconButton(onClick = { onLoad(true) }) { Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.plex_refresh), tint = MaterialTheme.colorScheme.onBackground) }
          }
          IconButton(onClick = { onOpenSettings(current) }) { Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.plex_manage), tint = MaterialTheme.colorScheme.onBackground) }
        }
        if (providers.size > 1) {
          // Both servers connected: which one this page shows. A swipe does the same.
          Row(
            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.08f)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            providers.forEachIndexed { index, provider ->
              val selected = provider == current
              Row(
                modifier = Modifier.clip(RoundedCornerShape(50))
                  .background(if (selected) MaterialTheme.colorScheme.onBackground.copy(alpha = 0.16f) else Color.Transparent)
                  .clickable { scope.launch { pagerState.animateScrollToPage(index) } }
                  .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  mediaServerBrand(provider).mark,
                  contentDescription = null,
                  tint = if (selected) accentOf(provider) else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  stringResource(mediaServerBrand(provider).name),
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (selected) 1f else 0.7f),
                )
              }
            }
          }
        }
      }
    }
  }
}


/** Fades the top [fade] of what is drawn to nothing, so content leaving the list's top edge melts away. */
private fun Modifier.fadeTopEdge(fade: androidx.compose.ui.unit.Dp): Modifier =
  graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
      drawContent()
      val band = fade.toPx().coerceAtMost(size.height)
      drawRect(
        brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = band),
        size = androidx.compose.ui.geometry.Size(size.width, band),
        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
      )
    }

private fun accentOf(provider: String): Color = mediaServerBrand(provider).accent

/** One server's page inside the media page. */
@Composable
private fun MediaServerProviderPage(
  provider: String,
  state: MediaServerUiState,
  listState: LazyListState,
  serverContinueWatching: List<MediaServerResume>,
  pageRows: List<MediaServerRow>,
  loading: Boolean,
  ambient: Boolean,
  headerBottom: androidx.compose.ui.unit.Dp,
  continueWatchingStyle: ContinueWatchingStyle,
  homeCardTextMode: HomeCardTextMode,
  watchlist: List<MediaItem>,
  onOpen: (MediaItem) -> Unit,
  onOpenCollection: (MediaItem) -> Unit,
  onPlayContinueWatching: (MediaItem) -> Unit,
  onViewAll: (HomeRow) -> Unit,
  onToggleWatchlist: (MediaItem) -> Unit,
  onMarkWatched: (MediaItem) -> Unit,
  onMarkEarlierEpisodesWatched: (MediaItem) -> Unit,
  onRestartFromBeginning: (MediaItem) -> Unit,
  onRemoveFromContinueWatching: (MediaItem) -> Unit,
  onOpenSettings: () -> Unit,
  onRetry: () -> Unit,
) {
  val brand = mediaServerBrand(provider)
  val continueItems = remember(serverContinueWatching, provider) {
    serverContinueWatching
      .filter { MediaServerReference.providerOfSource(it.item.sourceAddonId) == provider }
      .sortedByDescending { it.lastViewedAtMs }.map { it.item }
  }
  val enabledServers = state.servers.filter { it.enabled }
  // In the order Settings shows: servers in the viewer's order, each server's libraries in the order
  // set for that server, each library's own rows together. state.servers already arrives in both
  // orders, so a move in Settings rearranges this at once without reading anything again.
  val rows = remember(pageRows, provider, state.servers) {
    pageRows.filter { it.items.isNotEmpty() && mediaServerProviderOfRowId(it.id) == provider }.inPageOrder(state.servers)
  }
  val multipleServers = enabledServers.size > 1
  val offline = enabledServers.filter { it.reachability is MediaServerReachability.Offline }
  val problem = enabledServers.firstNotNullOfOrNull { it.problem }
  // With more than one server, the server whose rows are at the top of the list stays named just
  // under the header once its own heading has scrolled away, so the viewer always knows whose
  // library they are in. Read from the list's layout, so scrolling costs no recomposition until
  // the server actually changes.
  val pinnedServer by remember(rows, multipleServers) {
    derivedStateOf {
      if (!multipleServers) return@derivedStateOf null
      val visible = listState.layoutInfo.visibleItemsInfo
      val topRow = visible.firstNotNullOfOrNull { info ->
        rows.withIndex().firstOrNull { (index, row) -> serverRowKey(row, index) == info.key }
      } ?: return@derivedStateOf null
      val (rowIndex, row) = topRow
      val headingIndex = (rowIndex downTo 0).first { it == 0 || rows[it - 1].serverId != row.serverId }
      val heading = visible.firstOrNull { it.key == serverHeadingKey(rows[headingIndex], headingIndex) }
      // Its own heading is still in view: no need to repeat it.
      if (heading != null && heading.offset + heading.size / 2 > listState.layoutInfo.viewportStartOffset) null else row
    }
  }
  Box(modifier = Modifier.fillMaxSize()) {
    // The pages sit side by side and nothing clips them, so each page's light is kept on its own page.
    if (ambient) Box(Modifier.fillMaxSize().clipToBounds().mediaServerAmbientGlow(provider))
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize().padding(top = headerBottom).fadeTopEdge(18.dp),
      contentPadding = PaddingValues(top = 10.dp, bottom = 126.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      offline.forEach { server ->
        item(key = "media-offline-${server.id}") {
          val refused = (server.reachability as? MediaServerReachability.Offline)?.reason == OfflineReason.Unauthorized
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))
              .background(Color(0xFFF59E0B).copy(alpha = 0.14f)).clickable(onClick = onOpenSettings).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Box(Modifier.size(8.dp).background(Color(0xFFF59E0B), CircleShape))
            Text(
              stringResource(
                when {
                  !refused -> R.string.plex_page_server_offline
                  else -> brand.pageServerRefused
                },
                server.name,
              ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
            )
          }
        }
      }
      if (continueItems.isNotEmpty()) {
        item(key = "media-continue") {
          HomeStrip(
            rowId = "continue", title = stringResource(R.string.plex_page_continue), items = continueItems,
            continueWatchingStyle = continueWatchingStyle, homeCardTextMode = homeCardTextMode, liveLandscapeCards = false,
            watchlistItems = watchlist, onOpen = onOpen, onViewAll = {}, onToggleWatchlist = onToggleWatchlist,
            onMarkWatched = onMarkWatched, onMarkEarlierEpisodesWatched = onMarkEarlierEpisodesWatched, onRestartFromBeginning = onRestartFromBeginning,
            onRemoveFromContinueWatching = onRemoveFromContinueWatching, onPlayContinueWatching = onPlayContinueWatching,
          )
        }
      }
      if (rows.isEmpty() && continueItems.isNotEmpty() && !loading && offline.size < enabledServers.size) {
        // Continue Watching came but the libraries did not: say so, and what the server said.
        item(key = "media-rows-missing") {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))
              .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.06f)).clickable(onClick = onRetry)
              .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(stringResource(R.string.media_server_rows_missing_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text(stringResource(R.string.media_server_rows_missing_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
            if (problem != null) Text(problem, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
          }
        }
      }
      rows.forEachIndexed { index, row ->
        if (multipleServers && (index == 0 || rows[index - 1].serverId != row.serverId)) {
          item(key = serverHeadingKey(row, index)) {
            MediaServerSectionHeading(
              name = row.serverName,
              provider = provider,
              rowCount = rows.count { it.serverId == row.serverId },
              modifier = Modifier.padding(top = if (index == 0) 0.dp else 10.dp),
            )
          }
        }
        item(key = serverRowKey(row, index)) {
          HomeStrip(
            rowId = row.id.ifEmpty { "media-collections-$index" }, title = row.title, items = row.items,
            continueWatchingStyle = continueWatchingStyle, homeCardTextMode = homeCardTextMode, liveLandscapeCards = false,
            watchlistItems = watchlist,
            onOpen = { item -> if (item.type == "collection") onOpenCollection(item) else onOpen(item) },
            onViewAll = { if (row.id.isNotEmpty()) onViewAll(HomeRow(row.id, row.title, row.items)) },
            onToggleWatchlist = onToggleWatchlist, onMarkWatched = onMarkWatched, onMarkEarlierEpisodesWatched = onMarkEarlierEpisodesWatched,
            onRestartFromBeginning = onRestartFromBeginning, onRemoveFromContinueWatching = onRemoveFromContinueWatching, onPlayContinueWatching = onPlayContinueWatching,
          )
        }
      }
      if (rows.isEmpty() && continueItems.isEmpty()) {
        item(key = "media-empty") {
          when {
            loading -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = accentOf(provider)) }
            offline.isNotEmpty() && offline.size == enabledServers.size -> LibraryEmptyState(
              icon = { Icon(Icons.Rounded.CloudOff, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
              title = stringResource(brand.pageOfflineTitle),
              subtitle = stringResource(R.string.plex_page_offline_note),
            )
            else -> LibraryEmptyState(
              icon = { Icon(brand.mark, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
              title = stringResource(R.string.plex_page_empty_title),
              subtitle = stringResource(brand.pageEmptyNote) + (problem?.let { "\n\n$it" } ?: ""),
            )
          }
        }
      }
    }
    // The pinned server name: slides in under the header as a server's own heading leaves the top
    // of the list, and changes as the next server's rows take over. The last name is held while it
    // slides out, so it never empties before it has gone.
    var lastPinned by remember { mutableStateOf<MediaServerRow?>(null) }
    SideEffect { if (pinnedServer != null) lastPinned = pinnedServer }
    AnimatedVisibility(
      visible = pinnedServer != null,
      modifier = Modifier.align(Alignment.TopStart).padding(top = headerBottom).zIndex(2f),
      enter = fadeIn() + slideInVertically { -it / 2 },
      exit = fadeOut() + slideOutVertically { -it / 2 },
    ) {
      (pinnedServer ?: lastPinned)?.let { row -> PinnedServerBar(name = row.serverName, provider = provider) }
    }
  }
}

private fun serverHeadingKey(row: MediaServerRow, index: Int): String = "media-server-${row.serverId}-$index"

private fun serverRowKey(row: MediaServerRow, index: Int): String = "media-row-$index-${row.id}"

/**
 * Where one server's rows begin on a page holding several: a band in the service's colour with its
 * mark, what kind of server it is, the server's name large, and how many rows follow. Made to be
 * seen while scrolling past at speed, not only read once stopped on it.
 */
@Composable
private fun MediaServerSectionHeading(name: String, provider: String, rowCount: Int, modifier: Modifier = Modifier) {
  val accent = accentOf(provider)
  val brand = mediaServerBrand(provider)
  val shape = RoundedCornerShape(18.dp)
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp)
      .clip(shape)
      .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.05f))))
      .border(1.dp, accent.copy(alpha = 0.32f), shape)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier.size(42.dp).clip(CircleShape).background(accent.copy(alpha = 0.24f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(brand.mark, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(
        stringResource(brand.sectionLabel).uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
        color = accent,
        maxLines = 1,
      )
      Text(
        name,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Black,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Text(
      pluralStringResource(R.plurals.media_server_section_rows, rowCount, rowCount),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
      maxLines = 1,
    )
  }
}

/**
 * The server being browsed, held under the header once its heading has scrolled away. Opaque
 * enough to read over the posters passing beneath it, and in the service's colour so it reads as
 * the same thing as the heading it stands in for.
 */
@Composable
private fun PinnedServerBar(name: String, provider: String) {
  val accent = accentOf(provider)
  val brand = mediaServerBrand(provider)
  val shape = RoundedCornerShape(50)
  Row(
    modifier = Modifier
      .padding(start = 16.dp, end = 16.dp, top = 2.dp)
      .clip(shape)
      .background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f))
      .background(accent.copy(alpha = 0.18f))
      .border(1.dp, accent.copy(alpha = 0.38f), shape)
      .padding(start = 10.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(brand.mark, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
    Text(
      stringResource(brand.sectionLabel),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
      maxLines = 1,
    )
    Text(
      name,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onBackground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Library: Continue Watching and the Watchlist on one page, shown in place of those two tabs while
 * a media server is connected so the navigation keeps its five places. In-progress titles first,
 * then the watchlist; a title in both appears once, under Continue Watching, where it resumes.
 *
 * The section heading rides in the filter row, as Discover does on Search. It reads Continue
 * Watching until the Watchlist heading arrives, and the change is carried by the scroll itself:
 * as the Watchlist heading rises toward the row it slides and shrinks into exactly the row's title
 * position and size, pushing Continue Watching up and out, and docks there. Scrolling back reverses
 * it. Everything here is read while drawing, so the hand-off costs no recomposition per frame.
 */
/** One section of the combined Library tab. */
private enum class LibrarySection { Continue, Watchlist, Downloads }

/**
 * The combined Library tab: Continue Watching, Watchlist and — when the viewer turned it on —
 * Downloads, as swipeable sections, like official 2.2.10.
 *
 * Each section is its own [LibraryPage], so the header, the filter chips and the grid density
 * behave exactly as the single-scroll Library did; the section pills above the pager are the
 * only new chrome. A section's scroll position is kept while the tab lives.
 */
@Composable
internal fun LibraryTab(
  continueWatching: List<MediaItem>,
  watchlistItems: List<MediaItem>,
  headerStyle: HeaderStyle,
  handoffDevices: List<LinkedTvDevice>,
  onOpen: (MediaItem) -> Unit,
  onPlay: (MediaItem) -> Unit,
  onOpenDetails: (MediaItem) -> Unit,
  onToggleWatchlist: (MediaItem) -> Unit,
  onMarkWatched: (MediaItem) -> Unit,
  onMarkEarlierEpisodesWatched: (MediaItem) -> Unit,
  onRestartFromBeginning: (MediaItem) -> Unit,
  onRemoveFromContinueWatching: (MediaItem) -> Unit,
  onRefreshHandoffDevices: () -> Unit,
  onHandoffContinueWatching: suspend (MediaItem, LinkedTvDevice) -> Result<PlaybackHandoffReceipt>,
  downloads: List<DownloadEntry> = emptyList(),
  showDownloads: Boolean = false,
  onRefreshDownloads: () -> Unit = {},
  onPlayDownload: (DownloadEntry) -> Unit = {},
  onOpenDownloadDetails: (DownloadEntry) -> Unit = {},
  onRemoveDownload: (String) -> Unit = {},
) {
  var filter by rememberSaveable { mutableStateOf(MediaFilter.All) }
  var columns by rememberSaveable { mutableStateOf(3) }
  val gridColumns = adaptiveMediaColumns(columns)
  var continueActionItem by remember { mutableStateOf<MediaItem?>(null) }
  var watchlistActionItem by remember { mutableStateOf<MediaItem?>(null) }
  val watchlist = remember(watchlistItems) {
    watchlistItems.sortedWith(compareByDescending<MediaItem> { it.addedAt ?: Long.MIN_VALUE }.thenByDescending { it.updatedAt ?: Long.MIN_VALUE })
  }
  val library = remember(continueWatching, watchlist, filter) { unifiedLibrary(continueWatching.filteredBy(filter), watchlist.filteredBy(filter)) }
  val downloadsFiltered = remember(downloads, filter) {
    val filtered = when (filter) {
      MediaFilter.All -> downloads
      MediaFilter.Movies -> downloads.filter { it.media.mediaType == "movie" }
      MediaFilter.Series -> downloads.filter { it.media.mediaType == "tv" || it.media.mediaType == "series" }
    }
    filtered.sortedByDescending { it.startTimeMs }
  }
  val sections = remember(showDownloads) {
    buildList {
      add(LibrarySection.Continue)
      add(LibrarySection.Watchlist)
      if (showDownloads) add(LibrarySection.Downloads)
    }
  }
  val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { sections.size })
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val listStates = remember { mutableMapOf<LibrarySection, LazyListState>() }
  fun listStateOf(section: LibrarySection) = listStates.getOrPut(section) { LazyListState() }
  val currentSection = sections.getOrElse(pagerState.currentPage) { LibrarySection.Continue }
  // The pager pre-composes the neighbouring page, so the marker only counts while this
  // section is the one on screen — otherwise a download finishing while browsing
  // Continue would hide the card for a Downloads page nobody is looking at.
  if (currentSection == LibrarySection.Downloads) MarkDownloadsScreenVisible()
  ReportScrollTop { listStateOf(currentSection).firstVisibleItemIndex == 0 && listStateOf(currentSection).firstVisibleItemScrollOffset == 0 }
  val continueTitle = stringResource(R.string.library_section_continue)
  val watchlistTitle = stringResource(R.string.library_section_watchlist)
  val downloadsTitle = stringResource(R.string.library_section_downloads)
  fun titleOf(section: LibrarySection) = when (section) {
    LibrarySection.Continue -> continueTitle
    LibrarySection.Watchlist -> watchlistTitle
    LibrarySection.Downloads -> downloadsTitle
  }
  fun countOf(section: LibrarySection) = when (section) {
    LibrarySection.Continue -> library.continueWatching.size
    LibrarySection.Watchlist -> library.watchlist.size
    LibrarySection.Downloads -> downloadsFiltered.size
  }
  // The live readings (speed, time left) move once a second while the tab is open, as Settings does.
  LaunchedEffect(showDownloads) {
    if (!showDownloads) return@LaunchedEffect
    while (true) {
      onRefreshDownloads()
      delay(1_000)
    }
  }
  Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    val tabRowState = rememberLazyListState()
    LaunchedEffect(pagerState.currentPage) {
      tabRowState.animateScrollToItem(pagerState.currentPage)
    }
    androidx.compose.foundation.lazy.LazyRow(
      state = tabRowState,
      modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, bottom = 6.dp),
      contentPadding = PaddingValues(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      itemsIndexed(sections, key = { _, section -> section.name }) { index, section ->
        FilterChip(
          selected = pagerState.currentPage == index,
          onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
          label = { Text(titleOf(section), maxLines = 1, softWrap = false) },
        )
      }
    }
    androidx.compose.foundation.pager.HorizontalPager(
      state = pagerState,
      modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
      beyondViewportPageCount = 1,
      key = { sections.getOrElse(it) { "section-$it" } },
    ) { page ->
      val section = sections.getOrNull(page) ?: return@HorizontalPager
      LibraryPage(
        title = titleOf(section),
        count = countOf(section),
        selectedFilter = filter,
        onFilterChange = { filter = it },
        columns = columns,
        onToggleColumns = { columns = if (columns == 3) 2 else 3 },
        style = headerStyle,
        listState = listStateOf(section),
        trailingAction = null,
        includeStatusBarPadding = false,
      ) {
        when (section) {
          LibrarySection.Continue -> {
            if (library.continueWatching.isEmpty()) {
              item(key = "library-continue-empty") { LibrarySectionEmptyState(filter, isWatchlist = false) }
            } else {
              mediaGridItems(
                items = library.continueWatching,
                onOpen = onPlay,
                columns = gridColumns,
                showMeta = true,
                continueWatchingActions = true,
                keyPrefix = "library-continue",
                onRefreshHandoffDevices = onRefreshHandoffDevices,
                onActionItem = { continueActionItem = it },
              )
            }
          }
          LibrarySection.Watchlist -> {
            if (library.watchlist.isEmpty()) {
              item(key = "library-watchlist-empty") { LibrarySectionEmptyState(filter, isWatchlist = true) }
            } else {
              mediaGridItems(
                items = library.watchlist,
                onOpen = onOpen,
                columns = gridColumns,
                showMeta = false,
                keyPrefix = "library-watchlist",
                onActionItem = { watchlistActionItem = it },
              )
            }
          }
          LibrarySection.Downloads -> {
            if (downloadsFiltered.isEmpty()) {
              item(key = "library-downloads-empty") {
                LibraryEmptyState(
                  icon = { Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
                  title = stringResource(R.string.library_downloads_empty_title), subtitle = stringResource(R.string.library_downloads_empty_detail),
                )
              }
            } else {
              items(downloadsFiltered, key = { it.id }) { download ->
                LibraryDownloadRow(
                  download = download,
                  onPlay = { onPlayDownload(download) },
                  onOpenDetails = { onOpenDownloadDetails(download) },
                  onRemove = { onRemoveDownload(download.id) },
                  onRefresh = onRefreshDownloads,
                )
              }
            }
          }
        }
      }
    }
  }
  continueActionItem?.let { item ->
    ContinueWatchingActionsDialog(
      item = item,
      inWatchlist = watchlistItems.containsMedia(item),
      onRestartFromBeginning = { onRestartFromBeginning(item) },
      onOpenDetails = { onOpenDetails(item) },
      onAddToWatchlist = { onToggleWatchlist(item) },
      onMarkWatched = { onMarkWatched(item) },
      onMarkEarlierEpisodesWatched = { onMarkEarlierEpisodesWatched(item) },
      onRemoveFromContinueWatching = { onRemoveFromContinueWatching(item) },
      onDismiss = { continueActionItem = null },
      handoffDevices = handoffDevices,
      onRefreshHandoffDevices = onRefreshHandoffDevices,
      onHandoffToTv = { device -> onHandoffContinueWatching(item, device) },
    )
  }
  watchlistActionItem?.let { item ->
    MediaCardActionsDialog(
      item = item,
      inWatchlist = watchlistItems.containsMedia(item),
      includeRemoveAction = true,
      onAddToWatchlist = { onToggleWatchlist(item) },
      onRemoveFromWatchlist = { onToggleWatchlist(item) },
      onMarkWatched = { onMarkWatched(item) },
      onDismiss = { watchlistActionItem = null },
    )
  }
}

/** A section's empty state: the filter message while a filter is on, its own message otherwise. */
@Composable
private fun LibrarySectionEmptyState(filter: MediaFilter, isWatchlist: Boolean) {
  if (filter != MediaFilter.All) {
    LibraryEmptyState(
      icon = { Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
      title = stringResource(R.string.library_filter_empty_title), subtitle = stringResource(R.string.library_filter_empty_detail),
    )
  } else if (isWatchlist) {
    LibraryEmptyState(
      icon = { Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
      title = stringResource(R.string.watchlist_empty_title), subtitle = stringResource(R.string.watchlist_empty_detail),
    )
  } else {
    LibraryEmptyState(
      icon = { Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(54.dp)) },
      title = stringResource(R.string.library_unified_empty), subtitle = stringResource(R.string.library_unified_empty_note),
    )
  }
}

/**
 * One downloaded title in the Library's Downloads section: the same row Settings shows —
 * tap plays a finished download, long-press opens its actions.
 */
@Composable
private fun LibraryDownloadRow(
  download: DownloadEntry,
  onPlay: () -> Unit,
  onOpenDetails: () -> Unit,
  onRemove: () -> Unit,
  onRefresh: () -> Unit,
) {
  val context = LocalContext.current
  var actionDownload by remember { mutableStateOf(false) }
  val exportDownload = rememberDownloadExport()
  if (actionDownload) {
    DownloadActionsDialog(
      download = download,
      onPlay = { actionDownload = false; onPlay() },
      onOpenDetails = { actionDownload = false; onOpenDetails() },
      onRemove = { actionDownload = false; onRemove() },
      onDismiss = { actionDownload = false },
      onExport = exportDownload,
    )
  }
  Surface(color = MaterialTheme.colorScheme.surface, shape = StreamDekRadius.cardShape) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .pointerInput(download.id, download.state) {
          detectTapGestures(
            onTap = { if (download.state == DownloadState.COMPLETED) onPlay() },
            onLongPress = { actionDownload = true },
          )
        }
        .padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text(DownloadProgressText.title(context, download.media), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            when (download.state) {
              DownloadState.COMPLETED -> DownloadProgressText.completedSize(context, download)
                ?.let { stringResource(R.string.download_status_completed_size, it) } ?: stringResource(R.string.download_status_completed)
              DownloadState.FAILED -> stringResource(R.string.download_status_failed)
              DownloadState.REMOVING -> stringResource(R.string.download_status_removing)
              DownloadState.QUEUED -> stringResource(R.string.download_status_queued)
              DownloadState.PAUSED -> stringResource(R.string.download_status_paused)
              DownloadState.DOWNLOADING -> DownloadProgressText.status(context, download)
            },
            color = if (download.state == DownloadState.DOWNLOADING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.60f),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (download.state == DownloadState.DOWNLOADING) FontWeight.SemiBold else null,
          )
        }
        if (download.state == DownloadState.COMPLETED) {
          IconButton(onClick = onPlay) { Icon(Icons.Rounded.PlayArrow, "Play download", tint = MaterialTheme.colorScheme.primary) }
        }
        if (download.state == DownloadState.DOWNLOADING || download.state == DownloadState.QUEUED) {
          IconButton(onClick = { StreamDekDownloads.pauseDownload(download.id); onRefresh() }) {
            Icon(Icons.Rounded.Pause, stringResource(R.string.action_pause), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f))
          }
        } else if (download.state == DownloadState.PAUSED) {
          IconButton(onClick = { StreamDekDownloads.resumeDownload(download.id); onRefresh() }) {
            Icon(Icons.Rounded.Download, stringResource(R.string.action_resume), tint = MaterialTheme.colorScheme.primary)
          }
        }
        IconButton(onClick = onRemove) { Icon(Icons.Rounded.Delete, "Remove download", tint = Color(0xFFEF476F)) }
      }
      if (download.state == DownloadState.DOWNLOADING) {
        LinearProgressIndicator(
          progress = { (download.percentDownloaded / 100f).coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(StreamDekRadius.pill),
        )
      }
      if (download.state == DownloadState.DOWNLOADING || download.state == DownloadState.PAUSED) {
        val downloading = download.state == DownloadState.DOWNLOADING
        val details = listOfNotNull(
          DownloadProgressText.speed(context, download)?.takeIf { downloading }?.let { Icons.Rounded.Speed to it },
          DownloadProgressText.size(context, download)?.let { Icons.Rounded.Storage to it },
          if (downloading) {
            Icons.Rounded.Schedule to (DownloadProgressText.eta(context, download) ?: stringResource(R.string.download_eta_calculating))
          } else {
            null
          },
        )
        if (details.isNotEmpty()) {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            details.forEach { (icon, text) ->
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), modifier = Modifier.size(16.dp))
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
            }
          }
        }
      }
    }
  }
}

/** The server's mark in one of its lists' search field, before the search icon, so the list reads as that server's. */
@Composable
internal fun PlexSearchBadge(provider: String = PLEX_PROVIDER_ID) {
  if (provider != PLEX_PROVIDER_ID) {
    MediaServerLogo(provider, 20.dp, contentDescription = stringResource(mediaServerBrand(provider).searchBadge))
  } else {
    Image(
      painterResource(R.drawable.plex_logo),
      contentDescription = stringResource(R.string.plex_search_badge),
      modifier = Modifier.size(22.dp).clip(CircleShape),
    )
  }
}

/**
 * Critics' reviews of a Plex title, from the viewer's own server: a second row under the Trakt
 * comments, in the same cards. A review with a link opens it in full outside the app.
 */
@Composable
internal fun PlexReviewsSection(reviews: List<net.streamdek.mobile.nativeapp.mediaserver.MediaServerReview>) {
  val context = androidx.compose.ui.platform.LocalContext.current
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      stringResource(R.string.plex_reviews_title),
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Black,
      color = MaterialTheme.colorScheme.onBackground,
      modifier = Modifier.padding(horizontal = 24.dp),
    )
    androidx.compose.foundation.lazy.LazyRow(
      contentPadding = PaddingValues(horizontal = 24.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      itemsIndexed(reviews, key = { index, review -> "${review.author}-${review.publication.orEmpty()}-$index" }) { _, review ->
        PlexReviewCard(review = review, onOpen = review.link?.let { link ->
          {
            runCatching {
              context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
                  .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
              )
            }
          }
        })
      }
    }
  }
}

@Composable
private fun PlexReviewCard(review: net.streamdek.mobile.nativeapp.mediaserver.MediaServerReview, onOpen: (() -> Unit)?) {
  val ink = MaterialTheme.colorScheme.onBackground
  Column(
    modifier = Modifier
      .width(310.dp)
      .height(206.dp)
      .clip(StreamDekRadius.panelShape)
      .background(ink.copy(alpha = 0.07f))
      .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
      .padding(18.dp),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
          Text(review.author, color = ink, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          review.publication?.let {
            Text(it, color = ink.copy(alpha = 0.62f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        review.positive?.let { fresh ->
          Box(modifier = Modifier.clip(StreamDekRadius.pill).background(ink.copy(alpha = if (fresh) 0.16f else 0.08f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
              stringResource(if (fresh) R.string.plex_review_fresh else R.string.plex_review_rotten),
              color = ink.copy(alpha = 0.80f),
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
            )
          }
        }
      }
      Text(review.text, color = ink.copy(alpha = 0.76f), fontSize = 15.sp, lineHeight = 22.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
    if (onOpen != null) {
      Text(stringResource(R.string.plex_review_read), color = ink.copy(alpha = 0.70f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
  }
}

