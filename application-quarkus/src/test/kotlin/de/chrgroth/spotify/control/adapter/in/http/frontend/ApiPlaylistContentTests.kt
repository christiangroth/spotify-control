package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppArtist
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import de.chrgroth.spotify.control.domain.model.user.ApiTokenScope
import de.chrgroth.spotify.control.domain.port.`in`.user.ApiTokenPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import org.hamcrest.CoreMatchers.endsWith
import org.hamcrest.CoreMatchers.equalTo
import org.hamcrest.CoreMatchers.hasItem
import org.hamcrest.CoreMatchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import java.util.UUID

@QuarkusTest
class ApiPlaylistContentTests {

  @Inject
  lateinit var apiTokens: ApiTokenPort

  @Inject
  lateinit var playlistRepository: PlaylistRepositoryPort

  @Inject
  lateinit var appTrackRepository: AppTrackRepositoryPort

  @Inject
  lateinit var appAlbumRepository: AppAlbumRepositoryPort

  @Inject
  lateinit var appArtistRepository: AppArtistRepositoryPort

  private lateinit var readToken: String
  private val suffix = UUID.randomUUID().toString()
  private val playlistId = "api-content-$suffix"
  private val trackOne = "api-content-t1-$suffix"
  private val trackTwo = "api-content-t2-$suffix"
  private val trackUnknown = "api-content-t3-$suffix"
  private val albumId = "api-content-al-$suffix"
  private val artistOne = "api-content-a1-$suffix"
  private val artistTwo = "api-content-a2-$suffix"

  @BeforeEach
  fun setUp() {
    readToken = apiTokens.createToken("test-$suffix", setOf(ApiTokenScope.READ)).getOrNull()!!.plainToken
    val now = Clock.System.now()
    playlistRepository.replaceAll(
      listOf(
        PlaylistInfo(
          spotifyPlaylistId = playlistId,
          snapshotId = "snap-1",
          lastSnapshotIdSyncTime = now,
          name = "API Content Playlist",
          syncStatus = PlaylistSyncStatus.ACTIVE,
          type = PlaylistType.YEAR,
          lastSyncTime = now,
        ),
      ),
    )
    playlistRepository.save(
      Playlist(
        spotifyPlaylistId = playlistId,
        tracks = listOf(
          PlaylistTrack(trackId = TrackId(trackTwo), artistIds = listOf(ArtistId(artistTwo)), albumId = null),
          PlaylistTrack(trackId = TrackId(trackOne), artistIds = listOf(ArtistId(artistOne), ArtistId(artistTwo)), albumId = AlbumId(albumId)),
          PlaylistTrack(trackId = TrackId(trackUnknown), artistIds = listOf(ArtistId(artistOne)), albumId = null),
        ),
      ),
    )
    appTrackRepository.upsertAll(
      listOf(
        AppTrack(id = TrackId(trackOne), title = "Track One", albumId = AlbumId(albumId), artistId = ArtistId(artistOne), artistName = "Artist One", lastSync = now),
        AppTrack(id = TrackId(trackTwo), title = "Track Two", artistId = ArtistId(artistTwo), lastSync = now),
      ),
    )
    appAlbumRepository.upsertAll(listOf(AppAlbum(id = AlbumId(albumId), title = "Album One", type = "compilation", releaseDate = "1999-05-01", lastSync = now)))
    appArtistRepository.upsertAll(listOf(AppArtist(id = ArtistId(artistTwo), artistName = "Artist Two", lastSync = now)))
  }

  @Test
  fun `playlist endpoints reject requests without or with a wrong token`() {
    listOf("/api/v1/playlists", "/api/v1/playlists/$playlistId/tracks").forEach { path ->
      // Without a Bearer header the session cookie mechanism challenges with a redirect to the login page.
      given().redirects().follow(false)
        .`when`().get(path)
        .then().statusCode(307).header("Location", endsWith("/"))

      given().auth().oauth2("spctl_wrong").redirects().follow(false)
        .`when`().get(path)
        .then().statusCode(401)
    }
  }

  @Test
  fun `playlists lists known playlists with track count`() {
    given().auth().oauth2(readToken)
      .`when`().get("/api/v1/playlists")
      .then().statusCode(200)
      .body("find { it.playlistId == '$playlistId' }.name", equalTo("API Content Playlist"))
      .body("find { it.playlistId == '$playlistId' }.type", equalTo("YEAR"))
      .body("find { it.playlistId == '$playlistId' }.syncStatus", equalTo("ACTIVE"))
      .body("find { it.playlistId == '$playlistId' }.trackCount", equalTo(3))
      .body("playlistId", hasItem(playlistId))
  }

  @Test
  fun `tracks returns the playlist content in order with catalog data`() {
    given().auth().oauth2(readToken)
      .`when`().get("/api/v1/playlists/$playlistId/tracks")
      .then().statusCode(200)
      .body("playlistId", equalTo(playlistId))
      .body("name", equalTo("API Content Playlist"))
      .body("total", equalTo(3))
      .body("offset", equalTo(0))
      .body("tracks.position", equalTo(listOf(0, 1, 2)))
      .body("tracks.trackId", equalTo(listOf(trackTwo, trackOne, trackUnknown)))
      .body("tracks[0].title", equalTo("Track Two"))
      .body("tracks[0].artistName", equalTo("Artist Two"))
      .body("tracks[0].inCatalog", equalTo(true))
      .body("tracks[1].title", equalTo("Track One"))
      .body("tracks[1].artistName", equalTo("Artist One"))
      .body("tracks[1].artistIds", equalTo(listOf(artistOne, artistTwo)))
      .body("tracks[1].albumId", equalTo(albumId))
      .body("tracks[1].albumTitle", equalTo("Album One"))
      .body("tracks[1].albumType", equalTo("compilation"))
      .body("tracks[1].releaseDate", equalTo("1999-05-01"))
      .body("tracks[2].inCatalog", equalTo(false))
      .body("tracks[2].title", nullValue())
      .body("tracks[2].artistName", nullValue())
      .body("tracks[2].albumTitle", nullValue())
  }

  @Test
  fun `tracks supports offset and limit`() {
    given().auth().oauth2(readToken)
      .`when`().get("/api/v1/playlists/$playlistId/tracks?offset=1&limit=1")
      .then().statusCode(200)
      .body("total", equalTo(3))
      .body("offset", equalTo(1))
      .body("tracks.position", equalTo(listOf(1)))
      .body("tracks.trackId", equalTo(listOf(trackOne)))
  }

  @Test
  fun `tracks of an unknown playlist is not found`() {
    given().auth().oauth2(readToken)
      .`when`().get("/api/v1/playlists/unknown-$suffix/tracks")
      .then().statusCode(404)
      .body("error", equalTo("No playlist data stored"))
  }
}
