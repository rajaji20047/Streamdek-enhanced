package net.streamdek.mobile.nativeapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import net.streamdek.mobile.R

/** What a notice is about, which decides its colour. */
internal enum class AppNoticeTone { Info, Warning, Error }

/** One transient message: who it is from, what it says, optional action, and how to dismiss it. */
internal data class AppNotice(
  val id: String,
  val title: String?,
  val message: String,
  val tone: AppNoticeTone,
  val onDismiss: () -> Unit,
  val actionLabel: String? = null,
  val onAction: (() -> Unit)? = null,
)

/**
 * Every transient message in the app, at the top of the screen, with swipe-to-dismiss.
 *
 * Swiping left, right, or upward clears a card immediately instead of forcing the viewer to reach
 * for a small X button. An accessibility dismiss icon remains available as well.
 */
@Composable
internal fun AppNoticeStack(notices: List<AppNotice>, modifier: Modifier = Modifier) {
  Column(
    modifier = modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp).widthIn(max = 560.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    notices.forEach { notice ->
      key(notice.id) {
        AppNoticeCard(notice = notice)
      }
    }
  }
}

@Composable
internal fun AppNoticeCard(notice: AppNotice, modifier: Modifier = Modifier) {
  // Held so text does not blank out while the card slides away.
  var shown by remember { mutableStateOf(notice) }
  LaunchedEffect(notice.message, notice.title, notice.actionLabel) { shown = notice }
  var visible by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { visible = true }

  val density = LocalDensity.current
  val dismissHorizontalPx = with(density) { 88.dp.toPx() }
  val dismissUpPx = with(density) { 40.dp.toPx() }
  var offsetX by remember(notice.id) { mutableFloatStateOf(0f) }
  var offsetY by remember(notice.id) { mutableFloatStateOf(0f) }
  val dragAlpha = (1f - (abs(offsetX) / (dismissHorizontalPx * 2.2f))).coerceIn(0.35f, 1f) *
    (1f - ((-offsetY).coerceAtLeast(0f) / (dismissUpPx * 2.2f))).coerceIn(0.35f, 1f)

  AnimatedVisibility(
    visible = visible,
    enter = fadeIn() + slideInVertically { -it },
    exit = fadeOut() + slideOutVertically { -it },
    modifier = modifier,
  ) {
    val container = when (shown.tone) {
      AppNoticeTone.Error -> MaterialTheme.colorScheme.errorContainer
      AppNoticeTone.Warning -> MaterialTheme.colorScheme.errorContainer
      AppNoticeTone.Info -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when (shown.tone) {
      AppNoticeTone.Error, AppNoticeTone.Warning -> MaterialTheme.colorScheme.onErrorContainer
      AppNoticeTone.Info -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
        .alpha(dragAlpha)
        .pointerInput(notice.id) {
          detectHorizontalDragGestures(
            onDragEnd = {
              if (abs(offsetX) >= dismissHorizontalPx) {
                notice.onDismiss()
              } else {
                offsetX = 0f
              }
            },
            onDragCancel = { offsetX = 0f },
          ) { change, dragAmount ->
            change.consume()
            offsetX += dragAmount
          }
        }
        .pointerInput(notice.id) {
          detectVerticalDragGestures(
            onDragEnd = {
              if (offsetY <= -dismissUpPx) {
                notice.onDismiss()
              } else {
                offsetY = 0f
              }
            },
            onDragCancel = { offsetY = 0f },
          ) { change, dragAmount ->
            if (dragAmount < 0f || offsetY < 0f) {
              change.consume()
              offsetY = (offsetY + dragAmount).coerceAtMost(0f)
            }
          }
        },
      shape = StreamDekRadius.cardShape,
      color = container,
      contentColor = content,
      tonalElevation = 6.dp,
      shadowElevation = 10.dp,
    ) {
      Row(
        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        NoticeIconTile(tone = shown.tone, content = content)
        Column(modifier = Modifier.weight(1f)) {
          shown.title?.let {
            Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          Text(shown.message, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (!shown.actionLabel.isNullOrBlank() && shown.onAction != null) {
          TextButton(onClick = {
            shown.onAction?.invoke()
            notice.onDismiss()
          }) {
            Text(shown.actionLabel.orEmpty(), fontWeight = FontWeight.SemiBold, maxLines = 1)
          }
        }
        IconButton(onClick = notice.onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_dismiss), modifier = Modifier.size(18.dp))
        }
      }
    }
  }
}

@Composable
private fun NoticeIconTile(tone: AppNoticeTone, content: Color) {
  Box(
    modifier = Modifier
      .size(32.dp)
      .background(content.copy(alpha = 0.12f), StreamDekRadius.thumbShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = if (tone == AppNoticeTone.Info) Icons.Rounded.Info else Icons.Rounded.Warning,
      contentDescription = null,
      tint = content,
      modifier = Modifier.size(18.dp),
    )
  }
}

/** Observes whether the device has a validated internet connection and triggers [onReconnected]. */
@Composable
internal fun rememberIsOnline(onReconnected: () -> Unit = {}): Boolean {
  val context = LocalContext.current
  fun queryOnline(): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = manager.activeNetwork ?: return false
    val caps = manager.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  var online by remember(context) { mutableStateOf(queryOnline()) }
  val latestOnReconnected = rememberUpdatedState(onReconnected)
  DisposableEffect(context) {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    if (manager == null) return@DisposableEffect onDispose { }
    var lastOnline = queryOnline()
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        val nowOnline = queryOnline()
        if (!lastOnline && nowOnline) latestOnReconnected.value()
        lastOnline = nowOnline
        online = nowOnline
      }

      override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        val nowOnline = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
          networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!lastOnline && nowOnline) latestOnReconnected.value()
        lastOnline = nowOnline
        online = nowOnline
      }

      override fun onLost(network: Network) {
        val nowOnline = queryOnline()
        lastOnline = nowOnline
        online = nowOnline
      }
    }
    runCatching { manager.registerDefaultNetworkCallback(callback) }
    onDispose {
      runCatching { manager.unregisterNetworkCallback(callback) }
    }
  }
  return online
}

/**
 * Calm offline pill shown only while the phone actually has no internet connection, plus a brief
 * "Back online" confirmation when connectivity returns.
 */
@Composable
internal fun ConnectionBanner(online: Boolean, modifier: Modifier = Modifier) {
  var wasOffline by remember { mutableStateOf(false) }
  var showRestored by remember { mutableStateOf(false) }
  LaunchedEffect(online) {
    if (!online) {
      wasOffline = true
      showRestored = false
    } else if (wasOffline) {
      wasOffline = false
      showRestored = true
      delay(2_400)
      showRestored = false
    }
  }
  val visible = !online || showRestored
  AnimatedVisibility(
    visible = visible,
    enter = fadeIn() + slideInVertically { -it },
    exit = fadeOut() + slideOutVertically { -it },
    modifier = modifier,
  ) {
    val bg = if (online) Color(0xFF14532D) else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (online) Color(0xFFECFDF5) else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
      modifier = Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp).widthIn(max = 420.dp),
      shape = StreamDekRadius.pill,
      color = bg,
      contentColor = fg,
      tonalElevation = 4.dp,
      shadowElevation = 6.dp,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = if (online) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = if (online) {
            stringResource(R.string.connection_restored)
          } else {
            stringResource(R.string.connection_offline_title)
          },
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
