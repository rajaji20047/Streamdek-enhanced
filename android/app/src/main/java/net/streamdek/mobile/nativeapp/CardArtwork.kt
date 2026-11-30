package net.streamdek.mobile.nativeapp

import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.Parameters

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import kotlinx.coroutines.delay

/**
 * The small copy of a poster that paints the card at once.
 *
 * TMDB artwork URLs carry their size in the path (/t/p/w500/…), so the same picture
 * exists at w185 — a fraction of the bytes, on screen in a fraction of the time. Any
 * other URL (an add-on's own CDN file) has no smaller size to derive, so it loads as
 * before with no low-res stage.
 */
private fun lowResPosterUrl(url: String): String? {
  if (!url.contains("image.tmdb.org")) return null
  val small = Regex("/t/p/(original|w\\d{3,4}|h\\d{3,4})/").replace(url, "/t/p/w185/")
  return small.takeIf { it != url }
}

/**
 * A card's picture, placed to suit what the picture turns out to be.
 *
 * Artwork that fits the card is cropped to fill it, exactly as cards always were. A picture of
 * another shape - a wide add-on card in a portrait row, a square logo - is shown whole instead of
 * losing its title art to a crop; opaque ones sit over a dimmed copy of themselves so the card is
 * still full, and transparent ones sit on the card's own surface so their alpha is respected.
 *
 * One decode serves both layers, and the choice is made from the decoded image before it is first
 * drawn, so nothing reloads, shifts or flashes. The card's size never depends on the image.
 */
@Composable
internal fun CardArtwork(
  model: String?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  fallbackModel: String? = null,
) {
  val context = LocalContext.current
  val imageRequest = remember(model, fallbackModel) {
    if (model.isNullOrBlank()) null
    else {
      val builder = ImageRequest.Builder(context)
        .data(model)
        .crossfade(true)
        .memoryCacheKey(model)
        .diskCacheKey(model)
      // The fallback the poster interceptor retries with when this URL fails.
      // memoryCacheKey null: the parameter must not change the cache key.
      if (!fallbackModel.isNullOrBlank() && fallbackModel != model) {
        builder.parameters(Parameters.Builder().set(POSTER_FALLBACK_URL_KEY, fallbackModel, memoryCacheKey = null).build())
      }
      builder.build()
    }
  }
  val painter = rememberAsyncImagePainter(model = imageRequest, contentScale = ContentScale.Crop)
  // Progressive load: the tiny w185 copy paints the card at once, and the full-quality
  // image (already loading in the background) crossfades in over it a second or two
  // later, at exactly the quality it loads at today. The low-res layer stays mounted
  // briefly after the full image lands so the crossfade blends over it, not over the
  // bare card.
  val lowResModel = remember(model) { model?.let(::lowResPosterUrl) }
  val lowResRequest = remember(lowResModel) {
    lowResModel?.let {
      ImageRequest.Builder(context).data(it).crossfade(true).memoryCacheKey(it).diskCacheKey(it).build()
    }
  }
  val lowResPainter = rememberAsyncImagePainter(model = lowResRequest, contentScale = ContentScale.Crop)
  var fullSettled by remember(model) { mutableStateOf(false) }
  val fullLoaded = painter.state is AsyncImagePainter.State.Success
  if (fullLoaded && !fullSettled) {
    LaunchedEffect(model) {
      delay(300)
      fullSettled = true
    }
  }
  BoxWithConstraints(modifier = modifier.clipToBounds()) {
    val loaded = (painter.state as? AsyncImagePainter.State.Success)
    val scaling = loaded?.let { success ->
      val size = success.painter.intrinsicSize
      val hasAlpha = (success.result.drawable as? BitmapDrawable)?.bitmap?.hasAlpha() == true
      chooseCardArtworkScaling(size.width, size.height, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), hasAlpha)
    } ?: CardArtworkScaling.Crop
    if (lowResModel != null && !fullSettled) {
      Image(
        painter = lowResPainter,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    }
    if (scaling == CardArtworkScaling.FitOverBackdrop) {
      // Blur is a no-op before Android 12, where the dimmed crop alone still fills the card.
      Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().blur(12.dp).alpha(0.38f),
      )
    }
    Image(
      painter = painter,
      contentDescription = contentDescription,
      contentScale = if (scaling == CardArtworkScaling.Crop) ContentScale.Crop else ContentScale.Fit,
      modifier = Modifier
        .fillMaxSize()
        // A transparent logo gets a little air, as it would on the add-on's own card.
        .then(if (scaling == CardArtworkScaling.Fit) Modifier.padding(maxWidth * 0.08f) else Modifier),
    )
  }
}
