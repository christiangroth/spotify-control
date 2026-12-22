package de.chrgroth.spotify.control.domain.playlist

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
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PlaylistContentServiceTests {

  private val playlistRepository: PlaylistRepositoryPort = mockk()
  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val appArtistRepository: AppArtistRepositoryPort = mockk()

  private val service = PlaylistContentService(playlistRepository, appTrackRepository, appAlbumRepository, appArtistRepository)

  private val now = Instant.fromEpochSeconds(1_000)

  private fun info(id: String, name: String, type: PlaylistType? = null, lastSyncTime: Instant? = null) = PlaylistInfo(
    spotifyPlaylistId = id,
    snapshotId = "snap",
    lastSnapshotIdSyncTime = now,
    name = name,
    syncStatus = PlaylistSyncStatus.ACTIVE,
    type = type,
    lastSyncTime = lastSyncTime,
  )

  private fun playlistTrack(id: String, artistId: String = "a-$id", albumId: String? = null) =
    PlaylistTrack(trackId = TrackId(id), artistIds = listOf(ArtistId(artistId)), albumId = albumId?.let { AlbumId(it) })

  @Test
  fun `overview is sorted by name and carries track counts`() {
    every { playlistRepository.findAll() } returns listOf(
      info("p2", "beta", PlaylistType.YEAR, now),
      info("p1", "Alpha"),
    )
    every { playlistRepository.findTrackCounts() } returns mapOf("p2" to 7)

    val result = service.getPlaylistOverview()

    assertThat(result.map { it.playlistId }).containsExactly("p1", "p2")
    assertThat(result[0].trackCount).isNull()
    assertThat(result[0].type).isNull()
    assertThat(result[1].trackCount).isEqualTo(7)
    assertThat(result[1].type).isEqualTo(PlaylistType.YEAR)
    assertThat(result[1].lastSyncTime).isEqualTo(now)
  }

  @Test
  fun `content returns null for unknown playlist`() {
    every { playlistRepository.findByPlaylistId("missing") } returns null

    assertThat(service.getPlaylistContent("missing")).isNull()
  }

  @Test
  fun `content keeps order and enriches tracks with one batch query per collection`() {
    every { playlistRepository.findByPlaylistId("p1") } returns Playlist(
      spotifyPlaylistId = "p1",
      tracks = listOf(
        playlistTrack("t1", albumId = "al1"),
        playlistTrack("t2", artistId = "a2", albumId = "al-unknown"),
        playlistTrack("t3"),
      ),
    )
    every { playlistRepository.findAll() } returns listOf(info("p1", "My Playlist"))
    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"), TrackId("t2"), TrackId("t3"))) } returns listOf(
      AppTrack(id = TrackId("t1"), title = "Song One", albumId = AlbumId("al1"), artistId = ArtistId("a-t1"), artistName = "Artist One", lastSync = now),
      AppTrack(id = TrackId("t2"), title = "Song Two", albumId = AlbumId("al2"), albumName = "Album Two", artistId = ArtistId("a2"), lastSync = now),
    )
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("al1"), AlbumId("al2"))) } returns listOf(
      AppAlbum(id = AlbumId("al1"), title = "Album One", type = "single", releaseDate = "2020-01-01", lastSync = now),
    )
    every { appArtistRepository.findByArtistIds(setOf(ArtistId("a2"))) } returns listOf(AppArtist(id = ArtistId("a2"), artistName = "Artist Two", lastSync = now))

    val content = service.getPlaylistContent("p1")!!

    assertThat(content.name).isEqualTo("My Playlist")
    assertThat(content.total).isEqualTo(3)
    assertThat(content.offset).isEqualTo(0)
    assertThat(content.tracks.map { it.position }).containsExactly(0, 1, 2)
    assertThat(content.tracks.map { it.trackId.value }).containsExactly("t1", "t2", "t3")

    val first = content.tracks[0]
    assertThat(first.title).isEqualTo("Song One")
    assertThat(first.artistName).isEqualTo("Artist One")
    assertThat(first.albumTitle).isEqualTo("Album One")
    assertThat(first.albumType).isEqualTo("single")
    assertThat(first.releaseDate).isEqualTo("2020-01-01")
    assertThat(first.inCatalog).isTrue()

    val second = content.tracks[1]
    assertThat(second.artistName).isEqualTo("Artist Two")
    assertThat(second.albumId).isEqualTo(AlbumId("al2"))
    assertThat(second.albumTitle).isEqualTo("Album Two")
    assertThat(second.albumType).isNull()

    val third = content.tracks[2]
    assertThat(third.inCatalog).isFalse()
    assertThat(third.title).isNull()
    assertThat(third.artistName).isNull()
    assertThat(third.albumTitle).isNull()
    assertThat(third.artistIds).containsExactly(ArtistId("a-t3"))

    verify(exactly = 1) { appTrackRepository.findByTrackIds(any()) }
    verify(exactly = 1) { appAlbumRepository.findByAlbumIds(any()) }
    verify(exactly = 1) { appArtistRepository.findByArtistIds(any()) }
  }

  @Test
  fun `content pages by offset and limit and only queries the catalog for the page`() {
    every { playlistRepository.findByPlaylistId("p1") } returns Playlist(
      spotifyPlaylistId = "p1",
      tracks = (0 until 5).map { playlistTrack("t$it") },
    )
    every { playlistRepository.findAll() } returns emptyList()
    every { appTrackRepository.findByTrackIds(setOf(TrackId("t2"), TrackId("t3"))) } returns emptyList()

    val content = service.getPlaylistContent("p1", offset = 2, limit = 2)!!

    assertThat(content.name).isNull()
    assertThat(content.total).isEqualTo(5)
    assertThat(content.offset).isEqualTo(2)
    assertThat(content.tracks.map { it.position }).containsExactly(2, 3)
    verify(exactly = 0) { appAlbumRepository.findByAlbumIds(any()) }
    verify(exactly = 0) { appArtistRepository.findByArtistIds(any()) }
  }

  @Test
  fun `content beyond the end is empty without catalog queries`() {
    every { playlistRepository.findByPlaylistId("p1") } returns Playlist(spotifyPlaylistId = "p1", tracks = listOf(playlistTrack("t0")))
    every { playlistRepository.findAll() } returns emptyList()

    val content = service.getPlaylistContent("p1", offset = 10)!!

    assertThat(content.offset).isEqualTo(10)
    assertThat(content.tracks).isEmpty()
    verify(exactly = 0) { appTrackRepository.findByTrackIds(any()) }
  }
}
