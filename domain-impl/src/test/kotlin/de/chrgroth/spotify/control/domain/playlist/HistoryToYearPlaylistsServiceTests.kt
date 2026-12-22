package de.chrgroth.spotify.control.domain.playlist

import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.PlaylistFixError
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.model.user.UserId
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import de.chrgroth.spotify.control.domain.user.CurrentUserResolver
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistoryToYearPlaylistsServiceTests {

  private val currentUserResolver: CurrentUserResolver = mockk()
  private val playlistRepository: PlaylistRepositoryPort = mockk()
  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val spotifyPlaylist: SpotifyPlaylistPort = mockk()
  private val spotifyAccessToken: SpotifyAccessTokenPort = mockk()
  private val outboxPort: OutboxPort = mockk()

  private val service = HistoryToYearPlaylistsService(
    currentUserResolver, playlistRepository, appTrackRepository, appAlbumRepository, spotifyPlaylist, spotifyAccessToken, outboxPort,
  )

  private val events = mutableListOf<DomainOutboxEvent>()
  private val accessToken = AccessToken("token")

  init {
    every { currentUserResolver.userId() } returns UserId("user")
    every { outboxPort.enqueue(capture(events)) } just runs
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appAlbumRepository.findByAlbumIds(any()) } returns listOf(
      AppAlbum(id = AlbumId("y17"), releaseDate = "2017-05-01", lastSync = Instant.fromEpochMilliseconds(0)),
      AppAlbum(id = AlbumId("y18"), releaseDate = "2018", lastSync = Instant.fromEpochMilliseconds(0)),
    )
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
  }

  private fun info(id: String, name: String, type: PlaylistType?) = PlaylistInfo(
    spotifyPlaylistId = id,
    snapshotId = "snap",
    lastSnapshotIdSyncTime = Instant.fromEpochMilliseconds(0),
    name = name,
    syncStatus = PlaylistSyncStatus.ACTIVE,
    type = type,
  )

  private fun playlist(id: String, vararg tracks: Pair<String, String>) =
    Playlist(id, tracks.map { (trackId, albumId) -> PlaylistTrack(TrackId(trackId), listOf(ArtistId("a")), AlbumId(albumId)) })

  @Test
  fun `does nothing without history playlist`() {
    every { playlistRepository.findAll() } returns listOf(info("p18", "2018", PlaylistType.YEAR))

    assertThat(service.handle(DomainOutboxEvent.MoveHistorySongsToYearPlaylists()).isRight()).isTrue()
    assertThat(events).isEmpty()
  }

  @Test
  fun `enqueues move batches for songs released after the history year`() {
    every { playlistRepository.findAll() } returns listOf(info("h", "history-2017", PlaylistType.HISTORY), info("p18", "2018", PlaylistType.YEAR))
    every { playlistRepository.findByPlaylistId("h") } returns playlist("h", "t17" to "y17", "t18" to "y18", "dup" to "y18")
    every { playlistRepository.findByPlaylistId("p18") } returns playlist("p18", "dup" to "y18")

    assertThat(service.handle(DomainOutboxEvent.MoveHistorySongsToYearPlaylists()).isRight()).isTrue()

    assertThat(events).containsExactly(
      DomainOutboxEvent.MovePlaylistTracks("h", "p18", listOf("t18"), listOf("t18")),
      DomainOutboxEvent.MovePlaylistTracks("h", "p18", listOf("dup"), emptyList()),
    )
  }

  @Test
  fun `move removes from the source first, then adds to the target and syncs both`() {
    every { spotifyPlaylist.removePlaylistTracks(accessToken, "h", listOf("t1")) } returns Unit.right()
    every { spotifyPlaylist.addPlaylistTracks(accessToken, "p18", listOf("t1")) } returns Unit.right()

    assertThat(service.handle(DomainOutboxEvent.MovePlaylistTracks("h", "p18", listOf("t1"), listOf("t1"))).isRight()).isTrue()

    verifyOrder {
      spotifyPlaylist.removePlaylistTracks(accessToken, "h", listOf("t1"))
      spotifyPlaylist.addPlaylistTracks(accessToken, "p18", listOf("t1"))
    }
    assertThat(events).containsExactly(DomainOutboxEvent.SyncPlaylistData("h"), DomainOutboxEvent.SyncPlaylistData("p18"))
  }

  @Test
  fun `move does not add when removing fails`() {
    every { spotifyPlaylist.removePlaylistTracks(accessToken, "h", listOf("t1")) } returns PlaylistFixError.FIX_FAILED.left()

    assertThat(service.handle(DomainOutboxEvent.MovePlaylistTracks("h", "p18", listOf("t1"), listOf("t1"))).isLeft()).isTrue()

    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
    assertThat(events).isEmpty()
  }
}
