package de.chrgroth.spotify.control.domain.catalog

import de.chrgroth.spotify.control.domain.infra.CatalogStatsCache
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppArtist
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.catalog.CatalogStats
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CatalogBrowserServiceTests {

  private val appArtistRepository: AppArtistRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val catalogStatsCache: CatalogStatsCache = mockk()

  private val service = CatalogBrowserService(
    appArtistRepository,
    appAlbumRepository,
    appTrackRepository,
    catalogStatsCache,
  )

  private val triggeredAt = Instant.fromEpochSeconds(100)

  @Test
  fun `getCatalogStats reads through the shared catalog stats cache`() {
    val stats = CatalogStats(artistCount = 3L, albumCount = 5L, trackCount = 42L)
    every { catalogStatsCache.current() } returns stats

    val result = service.getCatalogStats()

    assertThat(result).isEqualTo(stats)
  }

  @Test
  fun `getAlbums returns empty list when filter is blank`() {
    val result = service.getAlbums(" ")

    assertThat(result).isEmpty()
  }

  @Test
  fun `getAlbums matches album title case-insensitively across all artists and includes artist name`() {
    every { appAlbumRepository.searchByTitle("greatest", CatalogBrowserService.SEARCH_RESULT_LIMIT) } returns listOf(
      AppAlbum(id = AlbumId("album-1"), title = "Greatest Hits", artistName = "Artist One", lastSync = triggeredAt),
    )
    every { appTrackRepository.findByAlbumIds(setOf(AlbumId("album-1"))) } returns emptyList()

    val result = service.getAlbums("greatest")

    assertThat(result).hasSize(1)
    assertThat(result.first().albumId).isEqualTo("album-1")
    assertThat(result.first().title).isEqualTo("Greatest Hits")
    assertThat(result.first().artistName).isEqualTo("Artist One")
  }

  @Test
  fun `getUndecidedArtists returns only SYNC_ASSUMPTION and SHALLOW_ASSUMPTION artists sorted by name without loading album or track counts`() {
    val syncAssumptionArtist = AppArtist(
      id = ArtistId("artist-2"), artistName = "Bravo", lastSync = triggeredAt, syncStatus = ArtistSyncStatus.SYNC_ASSUMPTION,
    )
    val shallowAssumptionArtist = AppArtist(
      id = ArtistId("artist-1"), artistName = "Alpha", lastSync = triggeredAt, syncStatus = ArtistSyncStatus.SHALLOW_ASSUMPTION,
    )
    every {
      appArtistRepository.findByStatuses(
        setOf(ArtistSyncStatus.SYNC_ASSUMPTION, ArtistSyncStatus.SHALLOW_ASSUMPTION),
        CatalogBrowserService.UNDECIDED_ARTISTS_LIMIT,
      )
    } returns listOf(syncAssumptionArtist, shallowAssumptionArtist)

    val result = service.getUndecidedArtists()

    assertThat(result.map { it.artistId }).containsExactly("artist-1", "artist-2")
    assertThat(result.first { it.artistId == "artist-1" }.isShallow).isTrue()
    assertThat(result.first { it.artistId == "artist-2" }.isShallow).isFalse()
    assertThat(result).allSatisfy { assertThat(it.isAssumption).isTrue() }
    verify(exactly = 0) { appAlbumRepository.findByArtistIds(any()) }
    verify(exactly = 0) { appTrackRepository.findByArtistIds(any()) }
  }

  @Test
  fun `getShallowArtists returns only SHALLOW artists sorted by name without loading album or track counts`() {
    val bravo = AppArtist(id = ArtistId("artist-2"), artistName = "Bravo", lastSync = triggeredAt, syncStatus = ArtistSyncStatus.SHALLOW)
    val alpha = AppArtist(id = ArtistId("artist-1"), artistName = "Alpha", lastSync = triggeredAt, syncStatus = ArtistSyncStatus.SHALLOW)
    every {
      appArtistRepository.findByStatuses(setOf(ArtistSyncStatus.SHALLOW), CatalogBrowserService.SHALLOW_ARTISTS_LIMIT)
    } returns listOf(bravo, alpha)

    val result = service.getShallowArtists()

    assertThat(result.map { it.artistId }).containsExactly("artist-1", "artist-2")
    assertThat(result).allSatisfy { assertThat(it.isShallow).isTrue() }
    verify(exactly = 0) { appAlbumRepository.findByArtistIds(any()) }
    verify(exactly = 0) { appTrackRepository.findByArtistIds(any()) }
  }

  @Test
  fun `getFollowedArtists returns followed artists sorted by name with the most recent lastFollowSync as overview timestamp`() {
    val bravo = AppArtist(
      id = ArtistId("artist-2"), artistName = "Bravo", lastSync = triggeredAt, followed = true,
      followedSince = triggeredAt, lastFollowSync = triggeredAt,
    )
    val alpha = AppArtist(
      id = ArtistId("artist-1"), artistName = "Alpha", lastSync = triggeredAt, followed = true,
      followedSince = triggeredAt, lastFollowSync = triggeredAt + 10.seconds,
    )
    every { appArtistRepository.findFollowed() } returns listOf(bravo, alpha)

    val result = service.getFollowedArtists()

    assertThat(result.artists.map { it.artistId }).containsExactly("artist-1", "artist-2")
    assertThat(result.lastSyncedAt).isEqualTo(triggeredAt + 10.seconds)
  }

  @Test
  fun `getFollowedArtists returns null overview timestamp when no artist has been synced yet`() {
    every { appArtistRepository.findFollowed() } returns listOf(
      AppArtist(id = ArtistId("artist-1"), artistName = "Alpha", lastSync = triggeredAt, followed = true),
    )

    val result = service.getFollowedArtists()

    assertThat(result.lastSyncedAt).isNull()
  }
}
