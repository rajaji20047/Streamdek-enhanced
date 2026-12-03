package net.streamdek.mobile.nativeapp

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The India home mapping: every default row's TMDB discover query.
 *
 * The mapping is pure — no network, no key — so the whole table is pinned here: which rows are
 * India-filtered, which have no India form, and the exact filters each one carries.
 */
class IndiaHomeDiscoverTest {

  private val day = LocalDate.of(2026, 12, 3)

  @Test
  fun `every discoverable default row maps to an India query`() {
    val discoverable = listOf(
      "trending_movies", "trending_series", "new_movies", "in_theatres", "new_series",
      "tmdb_airing_today", "tmdb_popular_movies", "tmdb_popular_series", "top_100_movies",
      "top_100_series", "acclaimed_this_year", "action_movies", "comedy_movies", "crime_series",
      "horror_movies", "scifi_movies", "animated_movies", "animated_series", "family_movies",
      "family_series", "studio_a24", "studio_blumhouse", "studio_20th_century",
      "documentary_movies", "hidden_gems_movies", "classic_movies",
    )

    for (id in discoverable) {
      val query = indiaDiscoverQueryFor(id, day)
      assertTrue("$id must map to a query", query != null)
      assertEquals("$id must filter to India", "IN", query!!.params["with_origin_country"])
    }
  }

  @Test
  fun `trending rows sort by popularity`() {
    val movies = indiaDiscoverQueryFor("trending_movies", day)!!
    assertEquals("movie", movies.mediaType)
    assertEquals("Trending Movies", movies.title)
    assertEquals("popularity.desc", movies.params["sort_by"])

    val series = indiaDiscoverQueryFor("trending_series", day)!!
    assertEquals("tv", series.mediaType)
    assertEquals("popularity.desc", series.params["sort_by"])
  }

  @Test
  fun `new rows only list what has already released`() {
    val movies = indiaDiscoverQueryFor("new_movies", day)!!
    assertEquals("primary_release_date.desc", movies.params["sort_by"])
    assertEquals("2026-12-03", movies.params["primary_release_date.lte"])

    val series = indiaDiscoverQueryFor("new_series", day)!!
    assertEquals("first_air_date.desc", series.params["sort_by"])
    assertEquals("2026-12-03", series.params["first_air_date.lte"])
  }

  @Test
  fun `in theatres is the last sixty days in India`() {
    val query = indiaDiscoverQueryFor("in_theatres", day)!!

    assertEquals("2026-10-04", query.params["primary_release_date.gte"])
    assertEquals("2026-12-03", query.params["primary_release_date.lte"])
    assertEquals("IN", query.params["region"])
  }

  @Test
  fun `airing today is exactly today`() {
    val query = indiaDiscoverQueryFor("tmdb_airing_today", day)!!

    assertEquals("2026-12-03", query.params["air_date.gte"])
    assertEquals("2026-12-03", query.params["air_date.lte"])
  }

  @Test
  fun `top 100 rows cap at five pages`() {
    val movies = indiaDiscoverQueryFor("top_100_movies", day)!!
    assertEquals("vote_average.desc", movies.params["sort_by"])
    assertEquals("300", movies.params["vote_count.gte"])
    assertEquals(5, movies.totalPagesCap)

    val series = indiaDiscoverQueryFor("top_100_series", day)!!
    assertEquals(5, series.totalPagesCap)
  }

  @Test
  fun `acclaimed this year uses the current year`() {
    val query = indiaDiscoverQueryFor("acclaimed_this_year", day)!!

    assertEquals("2026", query.params["primary_release_year"])
    assertEquals("vote_average.desc", query.params["sort_by"])
  }

  @Test
  fun `genre and studio rows carry their TMDB ids`() {
    assertEquals("28", indiaDiscoverQueryFor("action_movies", day)!!.params["with_genres"])
    assertEquals("878,14", indiaDiscoverQueryFor("scifi_movies", day)!!.params["with_genres"])
    assertEquals("99", indiaDiscoverQueryFor("documentary_movies", day)!!.params["with_genres"])
    assertEquals("41077", indiaDiscoverQueryFor("studio_a24", day)!!.params["with_companies"])
    assertEquals("3172", indiaDiscoverQueryFor("studio_blumhouse", day)!!.params["with_companies"])
    assertEquals("25", indiaDiscoverQueryFor("studio_20th_century", day)!!.params["with_companies"])
  }

  @Test
  fun `hidden gems and classics carry their vote and date bounds`() {
    val gems = indiaDiscoverQueryFor("hidden_gems_movies", day)!!
    assertEquals("7.0", gems.params["vote_average.gte"])
    assertEquals("1000", gems.params["vote_count.lte"])

    val classics = indiaDiscoverQueryFor("classic_movies", day)!!
    assertEquals("2000-12-31", classics.params["primary_release_date.lte"])
  }

  @Test
  fun `networks anime and unknown rows have no India query`() {
    assertNull(indiaDiscoverQueryFor("streaming_networks", day))
    assertNull(indiaDiscoverQueryFor("anime_series", day))
    assertNull(indiaDiscoverQueryFor("no_such_row", day))
  }
}
