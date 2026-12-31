package net.streamdek.mobile.nativeapp

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.streamdek.mobile.R

/**
 * The in-app half of a finished download: the system notification says it in the shade, this
 * says it inside the app. Official 2.2.10's DownloadReadyNotice.kt (~139 lines) does the same:
 * a bus the completion posts to, a notice card at the app root, and a chip in the Downloads rows.
 *
 * The fork has no MotionLab, so this ships ungated: every completion shows the card, unless the
 * viewer is already looking at a Downloads screen — there the row chip says it instead.
 */
internal object DownloadReadyBus {
  /** One emission per finished download; replay 0, so a screen that was not open misses nothing. */
  private val completionsFlow = MutableSharedFlow<DownloadEntry>(replay = 0, extraBufferCapacity = 5)
  val completions: SharedFlow<DownloadEntry> = completionsFlow.asSharedFlow()

  /** How many Downloads screens are composed right now; the host hides while this is non-zero. */
  private val visibleCountFlow = MutableStateFlow(0)
  val visibleCount: StateFlow<Int> = visibleCountFlow.asStateFlow()

  /** Called from [DownloadNotifications] when a download reaches STATE_COMPLETED. */
  fun emit(entry: DownloadEntry) {
    completionsFlow.tryEmit(entry)
  }

  fun markVisible() {
    visibleCountFlow.update { it + 1 }
  }

  fun markHidden() {
    visibleCountFlow.update { (it - 1).coerceAtLeast(0) }
  }
}

/** In-app confirmation when a download begins, with a "See progress" jump straight to Downloads. */
internal fun downloadStartedNotice(
  context: Context,
  onSeeProgress: () -> Unit,
  onDismiss: () -> Unit,
): AppNotice = AppNotice(
  id = "download-started",
  title = null,
  message = context.getString(R.string.download_started),
  tone = AppNoticeTone.Info,
  onDismiss = onDismiss,
  actionLabel = context.getString(R.string.download_see_progress),
  onAction = onSeeProgress,
)

/**
 * Marks a Downloads screen as visible, ref-counted: entering increments, leaving decrements,
 * so two Downloads screens at once (Settings and Library, during a transition) still count.
 * Mirrors official's `tb0$c` dispose, which decrements the same counter on dispose.
 */
@Composable
internal fun MarkDownloadsScreenVisible() {
  DisposableEffect(Unit) {
    DownloadReadyBus.markVisible()
    onDispose { DownloadReadyBus.markHidden() }
  }
}

/**
 * The notice card at the app root, right after [AppNoticeStack] — the same top-of-screen spot,
 * so it reads over the launch screen, the player and the home grid alike.
 *
 * A new completion replaces the card and restarts the 12 s clock; tapping the card plays the
 * download, Play does the same, Close dismisses it. While a Downloads screen is visible the
 * card stays hidden — the row chip is the notice there.
 */
@Composable
internal fun DownloadReadyNoticeHost(
  downloadsVisible: Boolean,
  onPlay: (DownloadEntry) -> Unit,
  modifier: Modifier = Modifier,
) {
  var current by remember { mutableStateOf<DownloadEntry?>(null) }
  var visible by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    DownloadReadyBus.completions.collect { entry ->
      current = entry
      visible = true
    }
  }
  // A new completion restarts the clock; dismissing or playing clears it for good.
  LaunchedEffect(current) {
    if (current == null) return@LaunchedEffect
    delay(12_000)
    visible = false
  }
  val context = LocalContext.current
  val entry = current
  AnimatedVisibility(
    visible = entry != null && visible && !downloadsVisible,
    enter = fadeIn() + slideInVertically { -it },
    exit = fadeOut() + slideOutVertically { -it },
    modifier = modifier,
  ) {
    if (entry == null) return@AnimatedVisibility
    val play = {
      onPlay(entry)
      visible = false
    }
    Surface(
      modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp).clickable(onClick = play),
      shape = StreamDekRadius.cardShape,
      color = MaterialTheme.colorScheme.surfaceVariant,
      contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
      tonalElevation = 6.dp,
      shadowElevation = 10.dp,
    ) {
      Row(
        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // Official shows the 40x60 poster here; the fork's download rows carry no artwork, so
        // the card uses the same download mark instead of wiring a new image load.
        Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), shape = StreamDekRadius.thumbShape) {
          Icon(Icons.Rounded.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp).padding(10.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(stringResource(R.string.download_ready_to_watch), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(DownloadProgressText.title(context, entry.media), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = play) { Text(stringResource(R.string.action_play)) }
        IconButton(onClick = { visible = false }) {
          Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_dismiss), modifier = Modifier.size(20.dp))
        }
      }
    }
  }
}

/**
 * True for 4 s after this download finishes, once per id per visit: the chip in a Settings row.
 * A download that finished before the row was open never fires, and a second completion of the
 * same id while the row is still open does not re-show it.
 */
@Composable
internal fun rememberDownloadCompletionCue(downloadId: String): Boolean {
  var cue by remember { mutableStateOf(false) }
  var alreadyShown by remember { mutableStateOf(false) }
  LaunchedEffect(downloadId) {
    DownloadReadyBus.completions.collect { entry ->
      if (entry.id == downloadId && !alreadyShown) {
        alreadyShown = true
        cue = true
        delay(4_000)
        cue = false
      }
    }
  }
  return cue
}

/** The small "Ready to watch" pill a Settings row shows while its cue is on. */
@Composable
internal fun DownloadReadyChip(visible: Boolean, modifier: Modifier = Modifier) {
  AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), shape = StreamDekRadius.pill) {
      Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Text(stringResource(R.string.download_ready_to_watch), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
      }
    }
  }
}
