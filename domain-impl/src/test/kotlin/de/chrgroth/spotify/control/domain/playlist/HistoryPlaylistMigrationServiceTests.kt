package de.chrgroth.spotify.control.domain.playlist

import arrow.core.right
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
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistPort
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
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistoryPlaylistMigrationServiceTests {

  private val currentUserResolver: CurrentUserResolver = mockk()
  private val playlistRepository: PlaylistRepositoryPort = mockk()
  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val playlistPort: PlaylistPort = mockk()
  private val spotifyPlaylist: SpotifyPlaylistPort = mockk()
  private val spotifyAccessToken: SpotifyAccessTokenPort = mockk()
  private val outboxPort: OutboxPort = mockk()

  private val service = HistoryPlaylistMigrationService(
    currentUserResolver, playlistRepository, appTrackRepository, appAlbumRepository, playlistPort, spotifyPlaylist, spotifyAccessToken, outboxPort,
  )

  private val events = mutableListOf<DomainOutboxEvent>()

  init {
    every { currentUserResolver.userId() } returns UserId("user")
    every { outboxPort.enqueue(capture(events)) } just runs
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appTrackRepository.findByAlbumIds(any()) } returns emptyList()
    every { appAlbumRepository.findByArtistIds(any()) } returns emptyList()
  }

  private fun info(id: String, name: String, type: PlaylistType?, syncStatus: PlaylistSyncStatus = PlaylistSyncStatus.ACTIVE) = PlaylistInfo(
    spotifyPlaylistId = id,
    snapshotId = "snap",
    lastSnapshotIdSyncTime = Instant.fromEpochMilliseconds(0),
    name = name,
    syncStatus = syncStatus,
    type = type,
  )

  private fun playlist(id: String, vararg trackIds: String) =
    Playlist(id, trackIds.map { PlaylistTrack(trackId = TrackId(it), artistIds = listOf(ArtistId("a")), albumId = null) })

  @Test
  fun `does nothing when history playlist is missing`() {
    every { playlistRepository.findAll() } returns listOf(info("all", "All", PlaylistType.ALL))
    every { playlistRepository.findByPlaylistId("all") } returns playlist("all", "t1")

    val result = service.handle(DomainOutboxEvent.MigrateAllToHistoryPlaylist())

    assertThat(result.isRight()).isTrue()
    assertThat(events).isEmpty()
  }

  @Test
  fun `enqueues batches of at most 100 tracks and activates a passive history playlist`() {
    val sourceIds = (1..150).map { "t$it" }
    every { playlistRepository.findAll() } returns listOf(
      info("all", "All", PlaylistType.ALL),
      info("y", "2018", PlaylistType.YEAR),
      info("h", "history-2017", null, PlaylistSyncStatus.PASSIVE),
    )
    every { playlistRepository.findByPlaylistId("all") } returns playlist("all", *sourceIds.toTypedArray())
    every { playlistRepository.findByPlaylistId("y") } returns playlist("y", "t1")
    every { playlistRepository.findByPlaylistId("h") } returns null
    every { playlistPort.updateSyncStatus("h", PlaylistSyncStatus.ACTIVE) } returns Unit.right()

    val result = service.handle(DomainOutboxEvent.MigrateAllToHistoryPlaylist())

    assertThat(result.isRight()).isTrue()
    val batches = events.filterIsInstance<DomainOutboxEvent.AddPlaylistTracks>()
    assertThat(batches.map { it.trackIds.size }).containsExactly(100, 49)
    assertThat(batches.flatMap { it.trackIds }).isEqualTo(sourceIds.drop(1))
    assertThat(batches.map { it.playlistId }).containsOnly("h")
    verify { playlistPort.updateSyncStatus("h", PlaylistSyncStatus.ACTIVE) }
  }

  @Test
  fun `adding a batch enqueues a data sync of the history playlist`() {
    every { spotifyAccessToken.getValidAccessToken() } returns AccessToken("token")
    every { spotifyPlaylist.addPlaylistTracks(AccessToken("token"), "h", listOf("t1", "t2")) } returns Unit.right()

    val result = service.handle(DomainOutboxEvent.AddPlaylistTracks("h", listOf("t1", "t2")))

    assertThat(result.isRight()).isTrue()
    assertThat(events).containsExactly(DomainOutboxEvent.SyncPlaylistData("h"))
  }
}
