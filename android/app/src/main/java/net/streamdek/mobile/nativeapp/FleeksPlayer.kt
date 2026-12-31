package net.streamdek.mobile.nativeapp

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Lightweight ExoPlayer surface for vertical Fleeks trailer previews.
 * Reuses [trailerDataSourceFactory] so googlevideo chunking and request headers work identically
 * to hero and detail trailers.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun FleeksVideoSurface(
  source: TrailerPlaybackSource,
  playing: Boolean,
  muted: Boolean,
  fit: FleeksVideoFit,
  replayToken: Int,
  modifier: Modifier = Modifier,
  onReady: () -> Unit = {},
  onError: () -> Unit = {},
  onEnded: () -> Unit = {},
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val exoPlayer = remember(context) {
    ExoPlayer.Builder(context).build().apply {
      repeatMode = Player.REPEAT_MODE_OFF
      volume = if (muted) 0f else 1f
    }
  }

  LaunchedEffect(source.url, source.audioUrl, source.kind, replayToken) {
    val factory = trailerDataSourceFactory(context, source.requestHeaders)
    val videoItem = Media3MediaItem.fromUri(Uri.parse(source.url))
    val mediaSource = when {
      source.kind == TrailerSourceKind.HLS -> {
        HlsMediaSource.Factory(factory).createMediaSource(videoItem)
      }
      source.kind == TrailerSourceKind.ADAPTIVE && !source.audioUrl.isNullOrBlank() -> {
        val videoSource = ProgressiveMediaSource.Factory(factory).createMediaSource(videoItem)
        val audioSource = ProgressiveMediaSource.Factory(factory)
          .createMediaSource(Media3MediaItem.fromUri(Uri.parse(source.audioUrl)))
        MergingMediaSource(videoSource, audioSource)
      }
      else -> ProgressiveMediaSource.Factory(factory).createMediaSource(videoItem)
    }
    exoPlayer.setMediaSource(mediaSource)
    if (source.seekable && source.startPositionMs > 0L) {
      exoPlayer.seekTo(source.startPositionMs)
    }
    exoPlayer.prepare()
    exoPlayer.playWhenReady = playing
  }

  LaunchedEffect(playing) {
    exoPlayer.playWhenReady = playing
  }

  LaunchedEffect(muted) {
    exoPlayer.volume = if (muted) 0f else 1f
  }

  DisposableEffect(exoPlayer) {
    val listener = object : Player.Listener {
      override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
          Player.STATE_READY -> onReady()
          Player.STATE_ENDED -> onEnded()
          else -> Unit
        }
      }

      override fun onPlayerError(error: PlaybackException) {
        onError()
      }
    }
    exoPlayer.addListener(listener)
    onDispose {
      exoPlayer.removeListener(listener)
      exoPlayer.release()
    }
  }

  DisposableEffect(lifecycleOwner, exoPlayer) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.playWhenReady = false
        Lifecycle.Event.ON_RESUME -> if (playing) exoPlayer.playWhenReady = true
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val resizeMode = when (fit) {
    FleeksVideoFit.Fill -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    FleeksVideoFit.Whole, FleeksVideoFit.Cinematic -> AspectRatioFrameLayout.RESIZE_MODE_FIT
  }

  AndroidView(
    modifier = modifier.fillMaxSize(),
    factory = { ctx ->
      PlayerView(ctx).apply {
        useController = false
        player = exoPlayer
        this.resizeMode = resizeMode
        layoutParams = ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
      }
    },
    update = { view ->
      view.player = exoPlayer
      view.resizeMode = resizeMode
    },
  )
}
