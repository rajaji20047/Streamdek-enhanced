package net.streamdek.mobile.nativeapp

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.opacity
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.isRuntimeShaderSupported
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Authentic Kyant0 AndroidLiquidGlass implementation with exact Nuvio styling and blur intensity.
 *
 * Implements:
 * 1. Kyant0 Backdrop real-time graphics layer sampling and coordinate translation.
 * 2. Real-time vibrancy, blur, and lens refraction via AGSL runtime shaders.
 * 3. 45-degree angle specular highlight bevel (Highlight.Default) catching ambient light.
 * 4. Inner glass depth shadow (Shadow.Default) for tangible physical volume.
 * 5. Nuvio 0.75dp specular rim stroke with LiquidGlassBarEdgeBrush.
 * 6. Graceful fallbacks for older Android versions and reduced effects modes.
 */
object LiquidGlassSettings {
  // Liquid glass is REMOVED (2026-11-26): Kyant0 glass segfaulted on launch on some
  // Adreno devices (phone-proven on realme RMX3371), and the switch, lens, blur
  // slider, guard and sync are all gone with it. This object stays so the glass
  // call sites keep compiling; nothing ever turns it on.
  var enabled: Boolean by mutableStateOf(false)
}

fun isLiquidGlassAvailable(): Boolean = isRenderEffectSupported()
// Liquid glass is removed (2026-11-26): Kyant0 glass segfaulted (native SIGSEGV,
// status 11) on launch ~800ms after the first composition on some Adreno devices
// (phone-proven 2026-11-26 on realme RMX3371). Returning false here keeps every
// glass call site on its Haze/plain fallback, so the UI keeps rendering.
fun isLiquidGlassSupported(): Boolean = false
fun isLiquidRefractionSupported(): Boolean = isRuntimeShaderSupported()

interface LiquidGlassBackdropHost {
  val isReady: Boolean
  fun acquire() {}
  fun release() {}
}

val LocalLiquidGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Stable
class StreamDekBackdrop internal constructor(
  internal val graphicsLayer: GraphicsLayer,
) : Backdrop, LiquidGlassBackdropHost {

  override val isCoordinatesDependent: Boolean = true
  internal var sourceCoordinates: LayoutCoordinates? by mutableStateOf(null)

  @Volatile
  internal var isRecording: Boolean = false

  override val isReady: Boolean
    get() = sourceCoordinates != null

  override fun DrawScope.drawBackdrop(
    density: Density,
    coordinates: LayoutCoordinates?,
    layerBlock: (GraphicsLayerScope.() -> Unit)?,
  ) {
    if (isRecording) return
    val target = coordinates ?: return
    val source = sourceCoordinates ?: return
    if (!target.isAttached || !source.isAttached) return
    if (target.size.width <= 0 || target.size.height <= 0 || source.size.width <= 0 || source.size.height <= 0) return
    val offset = offsetBetween(source, target)
    translate(-offset.x, -offset.y) {
      drawLayer(graphicsLayer)
    }
  }

  private fun offsetBetween(source: LayoutCoordinates, target: LayoutCoordinates): Offset {
    if (!source.isAttached || !target.isAttached) return Offset.Zero
    if (source.findRootCoordinates() === target.findRootCoordinates()) {
      try {
        return source.localPositionOf(target, Offset.Zero)
      } catch (_: Exception) {
      }
    }
    return try {
      val targetOnScreen = target.positionOnScreen()
      val sourceOnScreen = source.positionOnScreen()
      if (targetOnScreen.isSpecified && sourceOnScreen.isSpecified) {
        targetOnScreen - sourceOnScreen
      } else {
        target.positionInWindow() - source.positionInWindow()
      }
    } catch (_: Exception) {
      Offset.Zero
    }
  }
}

@Composable
fun rememberStreamDekBackdrop(): StreamDekBackdrop {
  val graphicsLayer = rememberGraphicsLayer()
  return remember(graphicsLayer) { StreamDekBackdrop(graphicsLayer) }
}

fun Modifier.streamDekBackdropSource(backdrop: StreamDekBackdrop?): Modifier =
  if (backdrop == null) this else this then StreamDekBackdropSourceElement(backdrop)

private class StreamDekBackdropSourceElement(
  val backdrop: StreamDekBackdrop,
) : ModifierNodeElement<StreamDekBackdropSourceNode>() {

  override fun create(): StreamDekBackdropSourceNode = StreamDekBackdropSourceNode(backdrop)

  override fun update(node: StreamDekBackdropSourceNode) {
    if (node.backdrop != backdrop) {
      node.backdrop.sourceCoordinates = null
      node.backdrop = backdrop
    }
    node.invalidateDraw()
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "streamDekBackdropSource"
    properties["backdrop"] = backdrop
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is StreamDekBackdropSourceElement) return false
    return backdrop == other.backdrop
  }

  override fun hashCode(): Int = backdrop.hashCode()
}

private class StreamDekBackdropSourceNode(
  var backdrop: StreamDekBackdrop,
) : DrawModifierNode, GlobalPositionAwareModifierNode, Modifier.Node() {

  override fun ContentDrawScope.draw() {
    drawContent()
    if (size.width <= 0f || size.height <= 0f) return
    if (backdrop.isRecording) return
    val nodeDensity = requireDensity()
    val contentScope = this
    backdrop.isRecording = true
    try {
      backdrop.graphicsLayer.record {
        val previousDensity = drawContext.density
        drawContext.density = nodeDensity
        try {
          contentScope.drawContent()
        } finally {
          drawContext.density = previousDensity
        }
      }
    } finally {
      backdrop.isRecording = false
    }
  }

  override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
    if (coordinates.isAttached) {
      backdrop.sourceCoordinates = coordinates
    }
  }

  override fun onDetach() {
    backdrop.sourceCoordinates = null
  }
}

/**
 * Nuvio authentic specular rim stroke brush.
 */
val LiquidGlassBarEdgeBrush = Brush.verticalGradient(
  listOf(Color.White.copy(alpha = 0.27f), Color.White.copy(alpha = 0.02f)),
)

val DefaultGlassHighlight: () -> Highlight? = { Highlight.Default }
val DefaultGlassShadow: () -> Shadow? = { Shadow.Default }

object LiquidGlassTokens {
  const val SPECULAR_ANGLE_DEG = 45f
  const val SPECULAR_FALLOFF = 1.25f

  val defaultCardShape: Shape = StreamDekRadius.panelShape
  val defaultSheetShape: Shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
  val defaultDialogShape: Shape = StreamDekRadius.panelShape
  val defaultBadgeShape: Shape = StreamDekRadius.controlShape
  val defaultPillShape: Shape = StreamDekRadius.pill
}

/**
 * AGSL RuntimeShader cache for Android 13+ (API 33+).
 */
internal object LiquidGlassShaders {
  private const val HighlightShaderSource = """
    uniform float2 size;
    uniform float cornerRadius;
    layout(color) uniform half4 highlightColor;
    uniform float angle;
    uniform float falloff;

    float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
        float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
        float outside = length(max(cornerCoord, 0.0)) - radius;
        float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
        return outside + inside;
    }

    float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
        float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
        if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
            return sign(coord) * normalize(max(cornerCoord, 0.0));
        } else {
            float gradX = step(cornerCoord.y, cornerCoord.x);
            return sign(coord) * float2(gradX, 1.0 - gradX);
        }
    }

    half4 main(float2 coord) {
        float2 halfSize = size * 0.5;
        float2 centeredCoord = coord - halfSize;
        float gradRadius = min(cornerRadius * 1.5, min(halfSize.x, halfSize.y));
        float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
        float2 normal = float2(cos(angle), sin(angle));
        float d = dot(grad, normal);
        float intensity = pow(max(abs(d), 0.0), falloff);
        return highlightColor * intensity;
    }
  """

  @Volatile
  private var cachedHighlightShader: android.graphics.RuntimeShader? = null
  private var shaderInitFailed = false

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  fun obtainHighlightShader(
    width: Float,
    height: Float,
    cornerRadius: Float,
    color: Color,
    angleDeg: Float = LiquidGlassTokens.SPECULAR_ANGLE_DEG,
    falloff: Float = LiquidGlassTokens.SPECULAR_FALLOFF,
  ): android.graphics.RuntimeShader? {
    if (shaderInitFailed) return null
    return try {
      var shader = cachedHighlightShader
      if (shader == null) {
        shader = android.graphics.RuntimeShader(HighlightShaderSource)
        cachedHighlightShader = shader
      }
      shader.setFloatUniform("size", width, height)
      shader.setFloatUniform("cornerRadius", cornerRadius.coerceAtLeast(1f))
      shader.setColorUniform("highlightColor", color.toArgb())
      shader.setFloatUniform("angle", (angleDeg * (PI / 180.0)).toFloat())
      shader.setFloatUniform("falloff", falloff)
      shader
    } catch (_: Throwable) {
      shaderInitFailed = true
      null
    }
  }
}

/**
 * Creates a 45-degree angle specular bevel border brush catching ambient light.
 */
fun liquidSpecularBorderBrush(
  accentColor: Color,
  lightSurface: Boolean,
  alphaMultiplier: Float = 1.0f,
): Brush {
  val topWhiteAlpha = (if (lightSurface) 0.52f else 0.40f) * alphaMultiplier
  val topAccentAlpha = (if (lightSurface) 0.36f else 0.28f) * alphaMultiplier
  val midAccentAlpha = (if (lightSurface) 0.16f else 0.12f) * alphaMultiplier
  val midSurfaceAlpha = (if (lightSurface) 0.08f else 0.05f) * alphaMultiplier
  val shadowAlpha = (if (lightSurface) 0.06f else 0.22f) * alphaMultiplier

  return Brush.linearGradient(
    colors = listOf(
      Color.White.copy(alpha = topWhiteAlpha),
      accentColor.copy(alpha = topAccentAlpha),
      accentColor.copy(alpha = midAccentAlpha),
      (if (lightSurface) Color(0xFF6B7280) else Color(0xFF94A3B8)).copy(alpha = midSurfaceAlpha),
      Color.Black.copy(alpha = shadowAlpha),
    ),
    start = Offset(0f, 0f),
    end = Offset.Infinite,
  )
}

/**
 * Applies the authentic Kyant0 AndroidLiquidGlass surface with exact Nuvio blur intensity.
 */
fun Modifier.liquidGlassSurface(
  backdrop: Backdrop?,
  shape: Shape,
  tint: Color,
  fallback: Color = tint,
  blurRadius: Dp = 16.dp,
  refractionHeight: Dp = 10.dp,
  refractionAmount: Dp = refractionHeight * 1.6f,
  withVibrancy: Boolean = true,
  withHighlight: Boolean = true,
  withShadow: Boolean = false,
  fallbackBrush: Brush? = null,
  backdropOpacity: Float = 1f,
): Modifier =
  if (backdrop == null || !isLiquidGlassSupported() || shape !is CornerBasedShape) {
    if (fallbackBrush != null) clip(shape).background(fallbackBrush) else clip(shape).background(fallback)
  } else {
    drawBackdrop(
      backdrop = backdrop,
      shape = { shape },
      effects = {
        if (size.minDimension >= 4f) {
          if (withVibrancy) vibrancy()
          if (blurRadius > 0.dp) blur(blurRadius.toPx())
          if (isLiquidRefractionSupported() && refractionHeight > 0.dp && refractionAmount > 0.dp && size.minDimension >= 8f) {
            val heightPx = refractionHeight.toPx().coerceAtMost(size.minDimension / 2f)
            val amountPx = refractionAmount.toPx()
            if (heightPx > 0.5f && amountPx > 0.5f) {
              lens(
                refractionHeight = heightPx,
                refractionAmount = amountPx,
              )
            }
          }
          if (backdropOpacity < 1f) opacity(backdropOpacity.coerceIn(0f, 1f))
        }
      },
      highlight = if (withHighlight) DefaultGlassHighlight else null,
      shadow = if (withShadow) DefaultGlassShadow else null,
      onDrawSurface = if (tint.alpha > 0f) {
        { drawRect(tint) }
      } else {
        null
      },
      onDrawFront = if (withHighlight) {
        {
          val width = 0.75.dp.toPx()
          if (size.width > width * 2f && size.height > width * 2f) {
            val strokeOffset = Offset(width / 2, width / 2)
            val strokeSize = Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f))
            if (shape is RoundedCornerShape) {
              val cr = shape.topStart.toPx(size, this)
              drawRoundRect(
                brush = LiquidGlassBarEdgeBrush,
                topLeft = strokeOffset,
                size = strokeSize,
                cornerRadius = CornerRadius((cr - width / 2).coerceAtLeast(0f)),
                style = Stroke(width),
              )
            } else {
              drawRect(
                brush = LiquidGlassBarEdgeBrush,
                topLeft = strokeOffset,
                size = strokeSize,
                style = Stroke(width),
              )
            }
          }
        }
      } else null,
    )
  }

/**
 * Draws liquid glass sampling from LocalLiquidGlassBackdrop with Nuvio's exact defaults.
 */
@Composable
fun Modifier.ambientLiquidGlass(
  shape: Shape,
  tint: Color,
  fallback: Color = tint,
  blurRadius: Dp = 16.dp,
  refractionHeight: Dp = 10.dp,
  refractionAmount: Dp = refractionHeight * 1.6f,
  withVibrancy: Boolean = true,
  withHighlight: Boolean = true,
  withShadow: Boolean = false,
  fallbackBrush: Brush? = null,
  backdropOpacity: Float = 1f,
): Modifier {
  val backdrop = LocalLiquidGlassBackdrop.current
  val host = backdrop as? LiquidGlassBackdropHost
  if (host != null) {
    DisposableEffect(host) {
      host.acquire()
      onDispose { host.release() }
    }
  }
  val ready = backdrop != null && (host?.isReady ?: true)
  return liquidGlassSurface(
    backdrop = if (ready) backdrop else null,
    shape = shape,
    tint = tint,
    fallback = fallback,
    blurRadius = blurRadius,
    refractionHeight = refractionHeight,
    refractionAmount = refractionAmount,
    withVibrancy = withVibrancy,
    withHighlight = withHighlight,
    withShadow = withShadow,
    fallbackBrush = fallbackBrush,
    backdropOpacity = backdropOpacity,
  )
}

/**
 * Backward-compatible overload for components calling liquidGlassSurface with accentColor and lightSurface.
 */
fun Modifier.liquidGlassSurface(
  shape: Shape,
  accentColor: Color,
  lightSurface: Boolean,
  accentTinted: Boolean = true,
  baseAlpha: Float = if (lightSurface) 0.65f else 0.45f,
  borderWidth: Dp = 1.dp,
  showLensSheen: Boolean = true,
  showCausticGlow: Boolean = true,
  cornerRadiusPx: Float = 52f,
): Modifier {
  val baseGroundColor = if (lightSurface) Color(0xFFF7F8FA) else Color(0xFF0C0E14)
  val specularBorder = liquidSpecularBorderBrush(accentColor, lightSurface)

  return this
    .clip(shape)
    .background(baseGroundColor.copy(alpha = baseAlpha))
    .then(
      if (accentTinted) {
        Modifier.background(accentColor.copy(alpha = if (lightSurface) 0.035f else 0.045f))
      } else Modifier
    )
    .then(
      if (showCausticGlow) {
        Modifier.drawBehind {
          val maxDim = maxOf(size.width, size.height)
          if (maxDim > 0f) {
            drawRect(
              brush = Brush.radialGradient(
                colors = listOf(
                  accentColor.copy(alpha = if (lightSurface) 0.07f else 0.08f),
                  accentColor.copy(alpha = if (lightSurface) 0.02f else 0.025f),
                  Color.Transparent,
                ),
                center = Offset(size.width * 0.15f, size.height * 0.08f),
                radius = maxDim * 0.85f,
              ),
            )
          }
        }
      } else Modifier
    )
    .then(
      if (showLensSheen) {
        Modifier.drawBehind {
          val sheenHeight = minOf(size.height * 0.38f, 48.dp.toPx())
          if (sheenHeight > 0f) {
            drawRect(
              brush = Brush.verticalGradient(
                colors = listOf(
                  Color.White.copy(alpha = if (lightSurface) 0.20f else 0.14f),
                  accentColor.copy(alpha = if (lightSurface) 0.10f else 0.07f),
                  Color.Transparent,
                ),
                startY = 0f,
                endY = sheenHeight,
              ),
              size = Size(size.width, sheenHeight),
            )
          }
        }
      } else Modifier
    )
    .border(borderWidth, specularBorder, shape)
    .then(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Modifier.drawWithContent {
          drawContent()
          if (size.width > 1f && size.height > 1f) {
            val agslShader = LiquidGlassShaders.obtainHighlightShader(
              width = size.width,
              height = size.height,
              cornerRadius = cornerRadiusPx,
              color = Color.White.copy(alpha = if (lightSurface) 0.38f else 0.28f),
            )
            if (agslShader != null) {
              val paint = android.graphics.Paint().apply {
                shader = agslShader
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 1.dp.toPx()
                isAntiAlias = true
              }
              drawContext.canvas.nativeCanvas.drawRoundRect(
                0f,
                0f,
                size.width,
                size.height,
                cornerRadiusPx,
                cornerRadiusPx,
                paint,
              )
            }
          }
        }
      } else Modifier
    )
}

/**
 * Nuvio authentic Floating Pill Bar glass with 10dp blur, 20dp refraction, and 0.75dp edge rim.
 */
@Composable
fun LiquidGlassFrostedBar(
  backdrop: Backdrop?,
  modifier: Modifier = Modifier,
  shape: Shape = StreamDekRadius.pill,
  glowStrength: Float = 1f,
  blurRadius: Dp = 10.dp,
  refractionHeight: Dp = 20.dp,
  refractionAmount: Dp = 20.dp,
  tint: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.40f),
  withVibrancy: Boolean = true,
  withHighlight: Boolean = true,
  withShadow: Boolean = true,
  content: @Composable BoxScope.() -> Unit = {},
) {
  if (backdrop == null || !isLiquidGlassSupported() || shape !is CornerBasedShape) {
    Box(
      modifier = modifier
        .clip(shape)
        .background(tint.copy(alpha = tint.alpha.coerceAtLeast(0.72f)), shape)
        .border(0.75.dp, LiquidGlassBarEdgeBrush, shape),
      content = content,
    )
    return
  }

  Box(
    modifier = modifier
      .drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
          if (size.minDimension >= 4f) {
            if (withVibrancy) vibrancy()
            if (blurRadius > 0.dp) blur(blurRadius.toPx())
            if (isLiquidRefractionSupported() && refractionHeight > 0.dp && refractionAmount > 0.dp && size.minDimension >= 8f) {
              val heightPx = refractionHeight.toPx().coerceAtMost(size.minDimension / 2f)
              val amountPx = refractionAmount.toPx()
              if (heightPx > 0.5f && amountPx > 0.5f) {
                lens(
                  refractionHeight = heightPx,
                  refractionAmount = amountPx,
                )
              }
            }
          }
        },
        highlight = if (withHighlight) DefaultGlassHighlight else null,
        shadow = if (withShadow) DefaultGlassShadow else null,
        onDrawSurface = {
          if (shape is RoundedCornerShape) {
            val cr = shape.topStart.toPx(size, this)
            drawRoundRect(
              color = tint,
              cornerRadius = CornerRadius(cr),
            )
          } else {
            drawRect(color = tint)
          }
        },
        onDrawFront = {
          val width = 0.75.dp.toPx()
          if (size.width > width * 2f && size.height > width * 2f) {
            val strokeOffset = Offset(width / 2, width / 2)
            val strokeSize = Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f))
            if (shape is RoundedCornerShape) {
              val cr = shape.topStart.toPx(size, this)
              drawRoundRect(
                brush = LiquidGlassBarEdgeBrush,
                topLeft = strokeOffset,
                size = strokeSize,
                cornerRadius = CornerRadius((cr - width / 2).coerceAtLeast(0f)),
                style = Stroke(width),
                alpha = glowStrength,
              )
            } else {
              drawRect(
                brush = LiquidGlassBarEdgeBrush,
                topLeft = strokeOffset,
                size = strokeSize,
                style = Stroke(width),
                alpha = glowStrength,
              )
            }
          }
        },
      ),
    content = content,
  )
}

/**
 * Optical lens selection pill overlay used inside LiquidGlassFrostedBar (matches Nuvio's LiquidGlassSelectionSurface).
 */
@Composable
fun LiquidGlassSelectionSurface(
  backdrop: Backdrop?,
  modifier: Modifier = Modifier,
  shape: Shape = StreamDekRadius.pill,
  glowStrength: Float = 1f,
  blurRadius: Dp = 0.dp,
  refractionHeight: Dp = 12.dp,
  refractionAmount: Dp = 20.dp,
  tint: Color = Color.White.copy(alpha = 0.14f),
  withDepthEffect: Boolean = true,
  withHighlight: Boolean = true,
  content: @Composable BoxScope.() -> Unit = {},
) {
  val host = backdrop as? LiquidGlassBackdropHost
  val ready = backdrop != null && (host?.isReady ?: true)
  if (!ready || !isLiquidGlassSupported() || shape !is CornerBasedShape || glowStrength <= 0.01f) {
    Box(
      modifier = modifier
        .clip(shape)
        .background(tint, shape)
        .border(0.75.dp, Color.White.copy(alpha = 0.24f * glowStrength.coerceIn(0f, 1f)), shape),
      content = content,
    )
    return
  }

  Box(
    modifier = modifier
      .drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
          if (size.minDimension >= 4f) {
            vibrancy()
            if (blurRadius > 0.dp) blur(blurRadius.toPx())
            if (isLiquidRefractionSupported() && refractionHeight > 0.dp && refractionAmount > 0.dp && size.minDimension >= 8f) {
              val heightPx = refractionHeight.toPx().coerceAtMost(size.minDimension / 2f)
              val amountPx = refractionAmount.toPx()
              if (heightPx > 0.5f && amountPx > 0.5f) {
                lens(
                  refractionHeight = heightPx,
                  refractionAmount = amountPx,
                  depthEffect = withDepthEffect,
                )
              }
            }
          }
        },
        highlight = if (withHighlight) DefaultGlassHighlight else null,
        onDrawSurface = {
          if (shape is RoundedCornerShape) {
            val cr = shape.topStart.toPx(size, this)
            drawRoundRect(color = tint, cornerRadius = CornerRadius(cr))
          } else {
            drawRect(color = tint)
          }
        },
        onDrawFront = {
          val width = 0.75.dp.toPx()
          if (size.width > width * 2f && size.height > width * 2f) {
            val strokeOffset = Offset(width / 2, width / 2)
            val strokeSize = Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f))
            if (shape is RoundedCornerShape) {
              val cr = shape.topStart.toPx(size, this)
              drawRoundRect(
                brush = LiquidGlassBarEdgeBrush,
                topLeft = strokeOffset,
                size = strokeSize,
                cornerRadius = CornerRadius((cr - width / 2).coerceAtLeast(0f)),
                style = Stroke(width),
                alpha = glowStrength.coerceIn(0f, 1f),
              )
            }
          }
        },
      ),
    content = content,
  )
}

@Composable
fun rememberNavigationLayerBackdrop(): StreamDekBackdrop = rememberStreamDekBackdrop()

fun Modifier.navigationLayerBackdrop(backdrop: StreamDekBackdrop): Modifier =
  streamDekBackdropSource(backdrop)

/**
 * Nuvio-matched Player Liquid Glass tokens & modifier.
 */
object PlayerLiquidGlassTokens {
  val GlassBlur: Dp = 6.dp
  val RefractionHeight: Dp = 8.dp
  val RefractionAmount: Dp = 12.dp
  val SurfaceTint: Color = Color.White.copy(alpha = 0.05f)
  const val BackdropOpacity: Float = 0.55f
  val FallbackColor: Color = Color(0xCC111319)
  val RimColor: Color = Color.White.copy(alpha = 0.22f)
  val RimWidth: Dp = 0.75.dp
}

@Composable
fun Modifier.playerLiquidGlass(
  shape: Shape,
  backdrop: Backdrop? = LocalLiquidGlassBackdrop.current,
  tint: Color = PlayerLiquidGlassTokens.SurfaceTint,
  fallback: Color = PlayerLiquidGlassTokens.FallbackColor,
  blurRadius: Dp = PlayerLiquidGlassTokens.GlassBlur,
  refractionHeight: Dp = PlayerLiquidGlassTokens.RefractionHeight,
  refractionAmount: Dp = PlayerLiquidGlassTokens.RefractionAmount,
  backdropOpacity: Float = PlayerLiquidGlassTokens.BackdropOpacity,
  withHighlight: Boolean = true,
  withShadow: Boolean = false,
): Modifier {
  val host = backdrop as? LiquidGlassBackdropHost
  if (host != null) {
    DisposableEffect(host) {
      host.acquire()
      onDispose { host.release() }
    }
  }
  val ready = backdrop != null && (host?.isReady ?: true) && isLiquidGlassSupported() && shape is CornerBasedShape
  if (!ready) {
    return this
      .clip(shape)
      .background(fallback, shape)
      .border(PlayerLiquidGlassTokens.RimWidth, PlayerLiquidGlassTokens.RimColor, shape)
  }
  return this.liquidGlassSurface(
    backdrop = backdrop,
    shape = shape,
    tint = tint,
    fallback = fallback,
    blurRadius = blurRadius,
    refractionHeight = refractionHeight,
    refractionAmount = refractionAmount,
    withVibrancy = true,
    withHighlight = withHighlight,
    withShadow = withShadow,
    backdropOpacity = backdropOpacity,
  )
}
