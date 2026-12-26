package de.chrgroth.spotify.control.adapter.out.spotify

import de.chrgroth.spotify.control.adapter.out.spotify.model.PagingPlaylistTrackObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.PlaylistTrackObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.TrackObject
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.port.out.infra.OutgoingRequestStatsObserver
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import jakarta.enterprise.inject.Instance
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class SpotifyPlaylistAdapterTests {

  private val observers: Instance<OutgoingRequestStatsObserver> = mockk {
    every { iterator() } returns mutableListOf<OutgoingRequestStatsObserver>().iterator()
  }
  private val httpMetrics = SpotifyHttpMetrics(SimpleMeterRegistry(), observers)
  private val throttler: SpotifyRequestThrottler = mockk()
  private val spotifyAccessToken: SpotifyAccessTokenPort = mockk()
  private val apiClient: SpotifyApiRestClient = mockk()
  private val adapter = SpotifyPlaylistAdapter(httpMetrics, throttler, spotifyAccessToken, apiClient)

  private val playlistId = "playlist-1"

  init {
    every { throttler.throttle(any()) } just runs
  }

  private fun trackItem(id: String) = PlaylistTrackObject(
    item = spotifyJson.encodeToJsonElement(TrackObject.serializer(), TrackObject(id = id, type = TrackObject.Type.TRACK)),
  )

  @Test
  fun `replacePlaylistTracks refreshes access token before every request`() {
    val tokensUsed = mutableListOf<String>()
    every { spotifyAccessToken.getValidAccessToken() } returnsMany listOf(
      AccessToken("token-1"),
      AccessToken("token-2"),
      AccessToken("token-3"),
    )
    every { apiClient.getPlaylistItems(playlistId, any(), any()) } answers {
      tokensUsed += SpotifyApiAuthContext.get()
      PagingPlaylistTrackObject(items = listOf(trackItem("old")), next = null)
    }
    every { apiClient.addPlaylistItems(playlistId, any()) } answers {
      tokensUsed += SpotifyApiAuthContext.get()
      "{\"snapshot_id\":\"s1\"}"
    }
    every { apiClient.removePlaylistItems(playlistId, any()) } answers {
      tokensUsed += SpotifyApiAuthContext.get()
      "{\"snapshot_id\":\"s2\"}"
    }

    val result = adapter.replacePlaylistTracks(AccessToken("stale-token"), playlistId, mapOf("old" to "new"))

    assertThat(result.isRight()).isTrue()
    assertThat(tokensUsed).containsExactly("Bearer token-1", "Bearer token-2", "Bearer token-3")
    verify(exactly = 3) { spotifyAccessToken.getValidAccessToken() }
    assertThatThrownBy { SpotifyApiAuthContext.get() }.isInstanceOf(IllegalStateException::class.java)
  }

  @Test
  fun `addPlaylistTracks refreshes access token before every batch`() {
    val tokensUsed = mutableListOf<String>()
    every { spotifyAccessToken.getValidAccessToken() } returnsMany listOf(
      AccessToken("token-1"),
      AccessToken("token-2"),
    )
    every { apiClient.addPlaylistItems(playlistId, any()) } answers {
      tokensUsed += SpotifyApiAuthContext.get()
      "{\"snapshot_id\":\"s1\"}"
    }

    val trackIds = (1..101).map { "t$it" }
    val result = adapter.addPlaylistTracks(AccessToken("stale-token"), playlistId, trackIds)

    assertThat(result.isRight()).isTrue()
    assertThat(tokensUsed).containsExactly("Bearer token-1", "Bearer token-2")
    verify(exactly = 2) { spotifyAccessToken.getValidAccessToken() }
  }

  @Test
  fun `removePlaylistTracks refreshes access token before every batch`() {
    val tokensUsed = mutableListOf<String>()
    every { spotifyAccessToken.getValidAccessToken() } returnsMany listOf(
      AccessToken("token-1"),
      AccessToken("token-2"),
    )
    every { apiClient.removePlaylistItems(playlistId, any()) } answers {
      tokensUsed += SpotifyApiAuthContext.get()
      "{\"snapshot_id\":\"s1\"}"
    }

    val trackIds = (1..101).map { "t$it" }
    val result = adapter.removePlaylistTracks(AccessToken("stale-token"), playlistId, trackIds)

    assertThat(result.isRight()).isTrue()
    assertThat(tokensUsed).containsExactly("Bearer token-1", "Bearer token-2")
    verify(exactly = 2) { spotifyAccessToken.getValidAccessToken() }
  }
}
