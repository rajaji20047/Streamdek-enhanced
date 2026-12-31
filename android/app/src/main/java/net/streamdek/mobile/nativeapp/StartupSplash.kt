package net.streamdek.mobile.nativeapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import kotlin.math.min
import kotlin.math.roundToInt
import net.streamdek.mobile.R

private const val SPLASH_TAG = "StartupSplash"
private const val SPLASH_BACKGROUND_COLOR = 0xFF030A1A.toInt()
private const val SPLASH_MAX_LOGO_DP = 288f
private const val SPLASH_FADE_MS = 300f
private const val SPLASH_DEFAULT_DURATION_MS = 2500f

private fun prefersReducedMotion(context: Context): Boolean = runCatching {
  Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/**
 * Full-screen Lottie launch animation ("StreamDek splash - press play") rendered on a translucent
 * SurfaceView above the first composition so it stays smooth even while the app finishes starting.
 * Respects reduced motion by showing the finished logo briefly and handing straight over.
 */
@Composable
internal fun StartupSplashOverlay(
  modifier: Modifier = Modifier,
  onFinished: () -> Unit = {},
) {
  val context = LocalContext.current
  var gone by remember { mutableStateOf(false) }
  if (gone) return

  val reducedMotion = remember(context) { prefersReducedMotion(context) }

  Box(modifier = modifier.fillMaxSize()) {
    AndroidView(
      modifier = Modifier.fillMaxSize(),
      factory = { ctx ->
        StartupSplashSurfaceView(
          context = ctx,
          backgroundColor = SPLASH_BACKGROUND_COLOR,
          reducedMotion = reducedMotion,
          onPlayed = { },
          onGone = {
            if (!gone) {
              gone = true
              onFinished()
            }
          },
        )
      },
      onRelease = { view -> view.release() },
    )
  }
}

private class StartupSplashSurfaceView(
  context: Context,
  private val backgroundColor: Int,
  private val reducedMotion: Boolean,
  private val onPlayed: () -> Unit,
  private val onGone: () -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val renderThread = HandlerThread("StartupSplash").apply { start() }
  private val renderHandler = Handler(renderThread.looper)
  private val lock = Object()

  @Volatile private var surfaceReady = false
  @Volatile private var compositionReady = false
  @Volatile private var released = false
  private var scheduling = false
  private var playedSent = false
  private var goneSent = false
  private var startNanos = -1L
  private var fadeStartNanos = -1L
  private var durationMs = SPLASH_DEFAULT_DURATION_MS

  private val lottie = LottieDrawable()
  private val maxLogoPx = (SPLASH_MAX_LOGO_DP * resources.displayMetrics.density).roundToInt()

  private val frameCallback = object : Choreographer.FrameCallback {
    override fun doFrame(frameTimeNanos: Long) {
      scheduling = false
      if (released || goneSent) return
      tick(frameTimeNanos)
    }
  }

  init {
    holder.setFormat(PixelFormat.TRANSLUCENT)
    setZOrderOnTop(true)
    holder.addCallback(this)
    renderHandler.post { loadComposition() }
    // Hard safety net: never let a splash trap the viewer even if a device drops callbacks.
    mainHandler.postDelayed({ finishOnce() }, 4500L)
  }

  private fun loadComposition() {
    val result = runCatching {
      LottieCompositionFactory.fromRawResSync(context, R.raw.streamdek_splash).value
    }.onFailure {
      Log.w(SPLASH_TAG, "Splash animation could not be read", it)
    }
    val composition = result.getOrNull()
    if (composition == null) {
      Log.w(SPLASH_TAG, "Splash animation could not be read")
      finishOnce()
      return
    }
    lottie.composition = composition
    lottie.repeatCount = 0
    durationMs = composition.duration.takeIf { it > 0f } ?: SPLASH_DEFAULT_DURATION_MS
    compositionReady = true
    mainHandler.post { scheduleFrame() }
  }

  private fun scheduleFrame() {
    if (released || goneSent || scheduling) return
    scheduling = true
    Choreographer.getInstance().postFrameCallback(frameCallback)
  }

  private fun tick(frameTimeNanos: Long) {
    if (!compositionReady) {
      scheduleFrame()
      return
    }
    if (startNanos < 0L) startNanos = frameTimeNanos
    val elapsedMs = ((frameTimeNanos - startNanos) / 1_000_000f).coerceAtLeast(0f)

    val progress: Float
    val fadeFraction: Float
    if (reducedMotion) {
      progress = 1f
      if (fadeStartNanos < 0L) fadeStartNanos = frameTimeNanos
      val fadeElapsedMs = ((frameTimeNanos - fadeStartNanos) / 1_000_000f).coerceAtLeast(0f)
      // Hold finished mark briefly (~180ms), then fade cleanly over SPLASH_FADE_MS.
      fadeFraction = ((fadeElapsedMs - 180f) / SPLASH_FADE_MS).coerceIn(0f, 1f)
    } else {
      progress = (elapsedMs / durationMs).coerceIn(0f, 1f)
      if (progress >= 1f && fadeStartNanos < 0L) {
        fadeStartNanos = frameTimeNanos
      }
      fadeFraction = if (fadeStartNanos < 0L) {
        0f
      } else {
        ((frameTimeNanos - fadeStartNanos) / 1_000_000f / SPLASH_FADE_MS).coerceIn(0f, 1f)
      }
    }

    drawFrame(progress, 1f - fadeFraction)

    if (progress >= 1f && !playedSent) {
      playedSent = true
      mainHandler.post { onPlayed() }
    }
    if (fadeFraction >= 1f) {
      finishOnce()
    } else {
      scheduleFrame()
    }
  }

  private fun drawFrame(progress: Float, alpha: Float) {
    synchronized(lock) {
      if (!surfaceReady || released) return
      val surface = holder.surface ?: return
      if (!surface.isValid) return
      var canvas: Canvas? = null
      try {
        canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          surface.lockHardwareCanvas()
        } else {
          surface.lockCanvas(null)
        }
        if (canvas != null) {
          canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
          val clampedAlpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
          val bg = Color.argb(
            clampedAlpha,
            Color.red(backgroundColor),
            Color.green(backgroundColor),
            Color.blue(backgroundColor),
          )
          canvas.drawColor(bg)
          val size = min(min(canvas.width, canvas.height), maxLogoPx)
          val left = (canvas.width - size) / 2
          val top = (canvas.height - size) / 2
          lottie.setBounds(left, top, left + size, top + size)
          lottie.progress = progress
          lottie.alpha = clampedAlpha
          lottie.draw(canvas)
        }
      } catch (t: Throwable) {
        Log.w(SPLASH_TAG, "Splash could not be drawn", t)
        finishOnce()
      } finally {
        if (canvas != null) {
          runCatching { surface.unlockCanvasAndPost(canvas) }
        }
      }
    }
  }

  private fun finishOnce() {
    if (goneSent) return
    goneSent = true
    mainHandler.post {
      release()
      onGone()
    }
  }

  fun release() {
    if (released) return
    released = true
    Choreographer.getInstance().removeFrameCallback(frameCallback)
    mainHandler.removeCallbacksAndMessages(null)
    renderHandler.removeCallbacksAndMessages(null)
    runCatching { renderThread.quitSafely() }
  }

  override fun surfaceCreated(holder: SurfaceHolder) {
    synchronized(lock) { surfaceReady = true }
    if (compositionReady) scheduleFrame()
  }

  override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
    synchronized(lock) { surfaceReady = true }
    if (compositionReady) scheduleFrame()
  }

  override fun surfaceDestroyed(holder: SurfaceHolder) {
    synchronized(lock) { surfaceReady = false }
  }
}
