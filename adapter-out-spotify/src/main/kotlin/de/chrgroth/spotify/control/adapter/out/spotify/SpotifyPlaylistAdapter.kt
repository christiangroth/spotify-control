package de.chrgroth.spotify.control.adapter.out.spotify

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.adapter.out.spotify.model.PagingPlaylistObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.PagingPlaylistTrackObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.PlaylistTrackObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.SpotifyAddPlaylistTracksRequest
import de.chrgroth.spotify.control.adapter.out.spotify.model.SpotifyRemovePlaylistTracksRequest
import de.chrgroth.spotify.control.adapter.out.spotify.model.SpotifyRemoveTrackObject
import de.chrgroth.spotify.control.adapter.out.spotify.model.TrackObject
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.error.PlaylistFixError
import de.chrgroth.spotify.control.domain.error.PlaylistSyncError
import de.chrgroth.spotify.control.domain.error.SpotifyRateLimitError
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTracksPage
import de.chrgroth.spotify.control.domain.model.playlist.SpotifyPlaylistItem
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxPartition
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import jakarta.enterprise.context.ApplicationScoped
import kotlinx.serialization.json.JsonElement
import mu.KLogging
import org.eclipse.microprofile.rest.client.inject.RestClient
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@ApplicationScoped
@Suppress("Unused", "TooGenericExceptionCaught")
class SpotifyPlaylistAdapter(
  private val httpMetrics: SpotifyHttpMetrics,
  private val throttler: SpotifyRequestThrottler,
  private val spotifyAccessToken: SpotifyAccessTokenPort,
  @param:RestClient private val apiClient: SpotifyApiRestClient,
) : SpotifyPlaylistPort {

  override fun getPlaylists(accessToken: AccessToken): Either<DomainError, List<SpotifyPlaylistItem>> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val items = mutableListOf<SpotifyPlaylistItem>()
      var offset: Int? = null
      var hasNext = true
      while (hasNext) {
        val playlistsResponse = executor.execute {
          apiClient.getUserPlaylists(PLAYLISTS_PAGE_SIZE, offset)
        }
        items += playlistsResponse.items.map { playlist ->
          SpotifyPlaylistItem(
            id = playlist.id ?: "",
            name = playlist.name ?: "",
            snapshotId = playlist.snapshotId ?: "",
            ownerId = playlist.owner?.id ?: "",
          )
        }
        val nextUrl = playlistsResponse.next
        if (nextUrl == null) {
          hasNext = false
        } else {
          offset = nextUrl.queryParamInt("offset")
          if (offset == null) hasNext = false
        }
      }
      items.right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify playlist fetch failed: ${e.statusCode}" }
      PlaylistSyncError.PLAYLIST_FETCH_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during playlist fetch" }
      PlaylistSyncError.PLAYLIST_FETCH_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  override fun getPlaylistTracks(accessToken: AccessToken, playlistId: String): Either<DomainError, Playlist> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val tracks = mutableListOf<PlaylistTrack>()
      var offset: Int? = null
      var hasNext = true
      while (hasNext) {
        val tracksResponse = executor.execute {
          httpMetrics.timed("/v1/playlists/{id}/items") {
            apiClient.getPlaylistItems(playlistId, PLAYLIST_TRACKS_PAGE_SIZE, offset)
          }
        }
        tracks += parsePlaylistTracks(tracksResponse.items)
        val nextUrl = tracksResponse.next
        if (nextUrl == null) {
          hasNext = false
        } else {
          offset = nextUrl.queryParamInt("offset")
          if (offset == null) hasNext = false
        }
      }
      Playlist(
        spotifyPlaylistId = playlistId,
        tracks = tracks,
      ).right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify playlist tracks fetch failed for $playlistId: ${e.statusCode}" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during playlist tracks fetch for playlist $playlistId" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  override fun getPlaylistTracksPage(accessToken: AccessToken, playlistId: String, pageUrl: String?): Either<DomainError, PlaylistTracksPage> {
    return try {
      SpotifyApiAuthContext.set(accessToken)
      val offset = pageUrl?.queryParamInt("offset")
      throttler.throttle(DomainOutboxPartition.ToSpotifyPlaylist.key)
      val tracksResponse = httpMetrics.timed("/v1/playlists/{id}/items") {
        apiClient.getPlaylistItems(playlistId, PLAYLIST_TRACKS_PAGE_SIZE, offset)
      }
      PlaylistTracksPage(
        snapshotId = tracksResponse.snapshotId ?: "",
        tracks = parsePlaylistTracks(tracksResponse.items),
        nextUrl = tracksResponse.next,
        offset = offset ?: 0,
        nextOffset = tracksResponse.next?.let { it.queryParamInt("offset") ?: ((offset ?: 0) + PLAYLIST_TRACKS_PAGE_SIZE) },
      ).right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify playlist tracks page fetch failed for $playlistId: ${e.statusCode}" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during playlist tracks page fetch for playlist $playlistId" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  override fun getPlaylistTrackAddedAtByArtist(accessToken: AccessToken, playlistId: String): Either<DomainError, Map<ArtistId, Instant>> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val addedAtByArtist = mutableMapOf<ArtistId, Instant>()
      var offset: Int? = null
      var hasNext = true
      while (hasNext) {
        val tracksResponse = executor.execute {
          httpMetrics.timed("/v1/playlists/{id}/items") {
            apiClient.getPlaylistItems(playlistId, PLAYLIST_TRACKS_PAGE_SIZE, offset)
          }
        }
        addedAtByArtist += parsePlaylistTrackAddedAtByArtist(tracksResponse.items)
        val nextUrl = tracksResponse.next
        if (nextUrl == null) {
          hasNext = false
        } else {
          offset = nextUrl.queryParamInt("offset")
          if (offset == null) hasNext = false
        }
      }
      addedAtByArtist.right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify playlist track added_at fetch failed for $playlistId: ${e.statusCode}" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during playlist track added_at fetch for playlist $playlistId" }
      PlaylistSyncError.PLAYLIST_TRACKS_FETCH_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  private fun parsePlaylistTrackAddedAtByArtist(items: List<PlaylistTrackObject?>): Map<ArtistId, Instant> =
    items.mapNotNull { item ->
      if (item == null) return@mapNotNull null
      val addedAt = item.addedAt ?: return@mapNotNull null
      val itemElement = item.item ?: return@mapNotNull null
      val track = decodeTrack(itemElement) ?: return@mapNotNull null
      if (track.type != TrackObject.Type.TRACK || track.id == null) return@mapNotNull null
      val mainArtistId = (track.artists ?: emptyList()).firstNotNullOfOrNull { artist -> artist.id?.let { ArtistId(it) } } ?: return@mapNotNull null
      mainArtistId to Instant.parse(addedAt)
    }.toMap()

  private fun parsePlaylistTracks(items: List<PlaylistTrackObject?>): List<PlaylistTrack> =
    items.mapNotNull { item ->
      if (item == null) return@mapNotNull null
      val itemElement = item.item ?: return@mapNotNull null
      val track = decodeTrack(itemElement) ?: return@mapNotNull null
      if (track.type != TrackObject.Type.TRACK) {
        return@mapNotNull null
      }
      if (track.id == null) {
        return@mapNotNull null
      }
      val albumId = track.album?.id
      if (albumId == null) {
        logger.warn { "Track ${track.id} has no albumId in playlist, saving track without album" }
      }
      val artistIds = (track.artists ?: emptyList()).mapNotNull { artist ->
        if (artist.id == null) {
          logger.warn { "Artist '${artist.name}' has no id in track ${track.id}, skipping artist" }
          null
        } else {
          ArtistId(artist.id)
        }
      }
      if (artistIds.isEmpty()) {
        logger.warn { "Track ${track.id} has no artists, skipping track" }
        return@mapNotNull null
      }
      PlaylistTrack(
        trackId = TrackId(track.id),
        artistIds = artistIds,
        albumId = albumId?.let { AlbumId(it) },
      )
    }

  override fun removePlaylistTracks(
    accessToken: AccessToken,
    playlistId: String,
    trackIds: List<String>,
  ): Either<DomainError, Unit> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val allItems = trackIds.map { trackId -> SpotifyRemoveTrackObject(uri = "spotify:track:$trackId") }
      allItems.chunked(REMOVE_TRACKS_BATCH_SIZE).forEach { batch ->
        executor.execute {
          val requestBody = spotifyJson.encodeToString(SpotifyRemovePlaylistTracksRequest(items = batch))
          apiClient.removePlaylistItems(playlistId, requestBody)
        }
      }
      Unit.right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify track removal failed for playlist $playlistId: ${e.statusCode}" }
      PlaylistFixError.FIX_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during track removal from playlist $playlistId" }
      PlaylistFixError.FIX_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  override fun addPlaylistTracks(
    accessToken: AccessToken,
    playlistId: String,
    trackIds: List<String>,
  ): Either<DomainError, Unit> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val uris = trackIds.map { "spotify:track:$it" }
      uris.chunked(ADD_TRACKS_BATCH_SIZE).forEach { batch ->
        executor.execute {
          val requestBody = spotifyJson.encodeToString(SpotifyAddPlaylistTracksRequest(uris = batch))
          apiClient.addPlaylistItems(playlistId, requestBody)
        }
      }
      Unit.right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify track addition failed for playlist $playlistId: ${e.statusCode}" }
      PlaylistFixError.FIX_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during track addition to playlist $playlistId" }
      PlaylistFixError.FIX_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  override fun replacePlaylistTracks(
    accessToken: AccessToken,
    playlistId: String,
    replacements: Map<String, String>,
  ): Either<DomainError, Unit> {
    return try {
      val executor = PlaylistRequestExecutor(accessToken)
      val plan = PlaylistTrackReplacementPlan.of(fetchPlaylistItemTrackIds(playlistId, executor), replacements)
      plan.inserts.forEach { insert ->
        executor.execute {
          val addBody = spotifyJson.encodeToString(SpotifyAddPlaylistTracksRequest(uris = listOf("spotify:track:${insert.trackId}"), position = insert.position))
          httpMetrics.timed("/v1/playlists/{id}/items") { apiClient.addPlaylistItems(playlistId, addBody) }
        }
      }
      plan.removeTrackIds.map { SpotifyRemoveTrackObject(uri = "spotify:track:$it") }.chunked(REMOVE_TRACKS_BATCH_SIZE).forEach { batch ->
        executor.execute {
          val removeBody = spotifyJson.encodeToString(SpotifyRemovePlaylistTracksRequest(items = batch))
          httpMetrics.timed("/v1/playlists/{id}/items") { apiClient.removePlaylistItems(playlistId, removeBody) }
        }
      }
      Unit.right()
    } catch (e: SpotifyRateLimitException) {
      SpotifyRateLimitError(e.retryAfterSeconds.seconds).left()
    } catch (e: SpotifyApiException) {
      logger.error { "Spotify track replacement failed for playlist $playlistId: ${e.statusCode}" }
      PlaylistFixError.FIX_FAILED.left()
    } catch (e: Exception) {
      logger.error(e) { "Unexpected error during track replacement in playlist $playlistId" }
      PlaylistFixError.FIX_FAILED.left()
    } finally {
      SpotifyApiAuthContext.clear()
    }
  }

  /** All items of the playlist in order, `null` for items that are not tracks, so list indices are Spotify positions. */
  private fun fetchPlaylistItemTrackIds(playlistId: String, executor: PlaylistRequestExecutor): List<String?> {
    val trackIds = mutableListOf<String?>()
    var offset: Int? = null
    var hasNext = true
    while (hasNext) {
      val tracksResponse = executor.execute {
        httpMetrics.timed("/v1/playlists/{id}/items") {
          apiClient.getPlaylistItems(playlistId, PLAYLIST_TRACKS_PAGE_SIZE, offset)
        }
      }
      trackIds += tracksResponse.items.map { item ->
        item?.item?.let { decodeTrack(it) }?.takeIf { it.type == TrackObject.Type.TRACK }?.id
      }
      val nextUrl = tracksResponse.next
      if (nextUrl == null) {
        hasNext = false
      } else {
        offset = nextUrl.queryParamInt("offset")
        if (offset == null) hasNext = false
      }
    }
    return trackIds
  }

  /** Uses the caller's token for the first request and refreshes it after throttling for every subsequent request. */
  private inner class PlaylistRequestExecutor(private val initialToken: AccessToken) {
    private var firstRequest = true

    fun <T> execute(block: () -> T): T {
      throttler.throttle(DomainOutboxPartition.ToSpotifyPlaylist.key)
      val token = if (firstRequest) {
        firstRequest = false
        initialToken
      } else {
        spotifyAccessToken.getValidAccessToken()
      }
      SpotifyApiAuthContext.set(token)
      return block()
    }
  }

  private fun decodeTrack(element: JsonElement): TrackObject? =
    runCatching { spotifyJson.decodeFromJsonElement(TrackObject.serializer(), element) }.getOrNull()

  companion object : KLogging() {
    private const val PLAYLISTS_PAGE_SIZE = 50
    private const val PLAYLIST_TRACKS_PAGE_SIZE = 50
    private const val REMOVE_TRACKS_BATCH_SIZE = 100
    private const val ADD_TRACKS_BATCH_SIZE = 100
  }
}
