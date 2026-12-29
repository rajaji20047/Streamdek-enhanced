package net.streamdek.mobile.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Test

class InAppLoggerRedactionTest {
  @Test
  fun `bearer tokens are masked`() {
    assertEquals(
      "GET /account Authorization: Bearer ***",
      redactLogMessage("GET /account Authorization: Bearer abc123.DEF-456_xyz"),
    )
  }

  @Test
  fun `secret query parameters are masked but the address stays`() {
    assertEquals(
      "https://api.example.com/3/movie?api_key=***&language=en",
      redactLogMessage("https://api.example.com/3/movie?api_key=0123456789abcdef&language=en"),
    )
    assertEquals(
      "https://cdn.example.com/video.mkv?token=***&exp=123",
      redactLogMessage("https://cdn.example.com/video.mkv?token=signed.value&exp=123"),
    )
  }

  @Test
  fun `json secret fields are masked`() {
    assertEquals(
      """{"apiKey": ***, "quality": "1080p"}""",
      redactLogMessage("""{"apiKey": "rd-secret-value", "quality": "1080p"}"""),
    )
  }

  @Test
  fun `ordinary log lines are untouched`() {
    val line = "Streams ranked 42 sources for tmdb:603 in 812ms"
    assertEquals(line, redactLogMessage(line))
  }
}
