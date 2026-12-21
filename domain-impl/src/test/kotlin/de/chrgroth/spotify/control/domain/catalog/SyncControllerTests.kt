package de.chrgroth.spotify.control.domain.catalog

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppArtist
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.catalog.SyncCause
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.SyncTraceRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Instant
import org.junit.jupiter.api.Test

class SyncControllerTests {

  private val appTrackRepository: AppTrackRepositoryPort = mockk(relaxed = true)
  private val appArtistRepository: AppArtistRepositoryPort = mockk(relaxed = true)
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk(relaxed = true)
  private val syncTraceRepository: SyncTraceRepositoryPort = mockk(relaxed = true)
  private val outboxPort: OutboxPort = mockk(relaxed = true)

  private val controller = SyncController(
    appTrackRepository,
    appArtistRepository,
    appAlbumRepository,
    syncTraceRepository,
    outboxPort,
  )

  private val syncTime = Instant.fromEpochSeconds(1)

  private fun track(id: String) = AppTrack(
    id = TrackId(id),
    title = "Track $id",
    artistId = ArtistId("artist-$id"),
    lastSync = syncTime,
  )

  private fun artist(id: String, syncStatus: ArtistSyncStatus = ArtistSyncStatus.SYNC) = AppArtist(
    id = ArtistId(id),
    artistName = "Artist $id",
    syncStatus = syncStatus,
    lastSync = syncTime,
  )

  private val playlistCause = SyncCause.Playlist("playlist-1", "t1")

  // --- syncForTracks ---

  @Test
  fun `syncForTracks with empty list does nothing`() {
    controller.syncForTracks(emptyList())

    verify(exactly = 0) { appTrackRepository.findByTrackIds(any()) }
    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncForTracks skips tracks already present in catalog`() {
    every { appTrackRepository.findByTrackIds(any()) } returns listOf(track("t1"))

    controller.syncForTracks(
      listOf(CatalogSyncRequest("t1", listOf("artist-1"), SyncCause.ManualResync)),
    )

    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncForTracks enqueues SyncArtistDetails for missing artist`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()

    controller.syncForTracks(
      listOf(CatalogSyncRequest("t1", listOf("artist-1"), SyncCause.ManualResync)),
    )

    verify { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-1")) }
  }

  @Test
  fun `syncForTracks does not enqueue SyncArtistDetails when artist already in catalog`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns listOf(artist("artist-1"))

    controller.syncForTracks(
      listOf(CatalogSyncRequest("t1", listOf("artist-1"), SyncCause.ManualResync)),
    )

    verify(exactly = 0) { outboxPort.enqueue(match { it is DomainOutboxEvent.SyncArtistDetails }) }
  }

  @Test
  fun `syncForTracks does nothing when all tracks are in catalog`() {
    every { appTrackRepository.findByTrackIds(any()) } returns listOf(track("t1"), track("t2"))

    controller.syncForTracks(
      listOf(
        CatalogSyncRequest("t1", listOf("artist-1"), SyncCause.ManualResync),
        CatalogSyncRequest("t2", listOf("artist-2"), SyncCause.ManualResync),
      ),
    )

    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncForTracks deduplicates artists across multiple missing tracks`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()

    controller.syncForTracks(
      listOf(
        CatalogSyncRequest("t1", listOf("artist-shared"), SyncCause.ManualResync),
        CatalogSyncRequest("t2", listOf("artist-shared"), SyncCause.ManualResync),
      ),
    )

    verify(exactly = 1) { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-shared")) }
  }

  @Test
  fun `syncForTracks enqueues SyncAlbumDetails for missing track of synced artist when album is unknown`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns listOf(artist("artist-1"))
    every { appAlbumRepository.findByAlbumIds(any()) } returns emptyList()

    controller.syncForTracks(listOf(CatalogSyncRequest("t1", listOf("artist-1"), playlistCause, "album-1")))

    verify(exactly = 1) { outboxPort.enqueue(DomainOutboxEvent.SyncAlbumDetails("album-1")) }
    verify(exactly = 0) { outboxPort.enqueue(match { it is DomainOutboxEvent.SyncArtistDetails }) }
  }

  @Test
  fun `syncForTracks does not enqueue SyncAlbumDetails when album is already in catalog`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns listOf(artist("artist-1"))
    every { appAlbumRepository.findByAlbumIds(any()) } returns listOf(AppAlbum(id = AlbumId("album-1"), lastSync = syncTime))

    controller.syncForTracks(listOf(CatalogSyncRequest("t1", listOf("artist-1"), playlistCause, "album-1")))

    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncForTracks does not enqueue SyncAlbumDetails for shallow artist`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns listOf(artist("artist-1", ArtistSyncStatus.SHALLOW))
    every { appAlbumRepository.findByAlbumIds(any()) } returns emptyList()

    controller.syncForTracks(listOf(CatalogSyncRequest("t1", listOf("artist-1"), playlistCause, "album-1")))

    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncForTracks only enqueues SyncArtistDetails for unknown artist even when album is known`() {
    every { appTrackRepository.findByTrackIds(any()) } returns emptyList()
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()
    every { appAlbumRepository.findByAlbumIds(any()) } returns emptyList()

    controller.syncForTracks(listOf(CatalogSyncRequest("t1", listOf("artist-1"), playlistCause, "album-1")))

    verify(exactly = 1) { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-1", fromPlaylist = true)) }
    verify(exactly = 0) { outboxPort.enqueue(match { it is DomainOutboxEvent.SyncAlbumDetails }) }
  }

  // --- syncArtists ---

  @Test
  fun `syncArtists enqueues SyncArtistDetails for missing artists`() {
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()

    controller.syncArtists(listOf("artist-1", "artist-2"), SyncCause.ManualResync)

    verify { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-1")) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-2")) }
  }

  @Test
  fun `syncArtists enqueues SyncArtistDetails with fromPlaylist true when cause is Playlist`() {
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()

    controller.syncArtists(listOf("artist-1"), SyncCause.Playlist("playlist-1", "track-1"))

    verify { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-1", fromPlaylist = true)) }
  }

  @Test
  fun `syncArtists enqueues SyncArtistDetails with fromPlaylist false when cause is Playback`() {
    every { appArtistRepository.findByArtistIds(any()) } returns emptyList()

    controller.syncArtists(listOf("artist-1"), SyncCause.Playback("track-1"))

    verify { outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails("artist-1", fromPlaylist = false)) }
  }

  @Test
  fun `syncArtists skips artists already in catalog`() {
    every { appArtistRepository.findByArtistIds(any()) } returns listOf(artist("artist-1"))

    controller.syncArtists(listOf("artist-1"), SyncCause.ManualResync)

    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `syncArtists with empty list does nothing`() {
    controller.syncArtists(emptyList(), SyncCause.ManualResync)

    verify(exactly = 0) { appArtistRepository.findByArtistIds(any()) }
    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }
}
