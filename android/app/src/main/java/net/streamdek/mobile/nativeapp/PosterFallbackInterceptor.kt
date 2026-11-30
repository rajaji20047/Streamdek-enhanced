package net.streamdek.mobile.nativeapp

import coil.intercept.Interceptor
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.Parameters

/** The request parameter carrying the URL to try when the card's artwork fails. */
internal const val POSTER_FALLBACK_URL_KEY = "poster_fallback_url"

/**
 * Infuse-style poster fallback, second level.
 *
 * When a card's artwork URL fails, Coil retries once with the fallback URL the card
 * stored in the request's parameters (usually the backdrop). The retry is guarded
 * so it can only happen once: once the request is already showing the fallback
 * URL, there is nothing else to try, so a failing fallback just returns its error.
 *
 * The first level is the parse-time fallback (a title with no poster gets its
 * backdrop as its poster); this interceptor is for a URL that exists but fails
 * to load.
 */
internal class PosterFallbackInterceptor : Interceptor {
  override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
    val request = chain.request
    val result = chain.proceed(request)
    if (result !is ErrorResult) return result
    val fallback = request.parameters.value<String>(POSTER_FALLBACK_URL_KEY)?.takeIf { it.isNotBlank() } ?: return result
    val current = request.data as? String ?: return result
    if (fallback == current) return result
    val retry = request.newBuilder()
      .data(fallback)
      .memoryCacheKey(fallback)
      .diskCacheKey(fallback)
      .parameters(Parameters.Builder().set(POSTER_FALLBACK_URL_KEY, fallback, memoryCacheKey = null).build())
      .build()
    return chain.proceed(retry)
  }
}
