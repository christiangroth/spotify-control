package de.chrgroth.spotify.control.domain.catalog

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.catalog.SyncCause
import de.chrgroth.spotify.control.domain.model.catalog.SyncTrace
import de.chrgroth.spotify.control.domain.model.catalog.SyncTraceEntityType
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.SyncTraceRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import jakarta.enterprise.context.ApplicationScoped
import kotlin.time.Clock

@ApplicationScoped
class SyncController(
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appArtistRepository: AppArtistRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val syncTraceRepository: SyncTraceRepositoryPort,
  private val outboxPort: OutboxPort,
) {
  /**
   * For each track in the list:
   * - Checks which tracks are missing from app_track.
   * - For missing tracks: enqueues SyncArtistDetails for any artists not yet in the catalog.
   * - For missing tracks of already synced artists with a known album: enqueues SyncAlbumDetails if that album is not yet
   *   in the catalog. The artist discography only covers the artist's own albums and singles, so tracks on compilations or
   *   other artists' albums would otherwise never reach the catalog.
   */
  fun syncForTracks(tracks: List<CatalogSyncRequest>) {
    if (tracks.isEmpty()) return
    val trackIds = tracks.map { TrackId(it.trackId) }.toSet()
    val existingTrackIds = appTrackRepository.findByTrackIds(trackIds).map { it.id }.toSet()
    val missingTracks = tracks.filter { TrackId(it.trackId) !in existingTrackIds }
    if (missingTracks.isEmpty()) return
    val artistCauses = missingTracks.flatMap { request -> request.artistIds.map { it to request.cause } }.toMap()
    val knownArtists = syncArtists(artistCauses)
    syncAlbumsOfKnownArtists(missingTracks, knownArtists)
  }

  private fun syncAlbumsOfKnownArtists(missingTracks: List<CatalogSyncRequest>, knownArtists: Map<String, ArtistSyncStatus>) {
    val albumCauses = missingTracks
      .filter { request -> request.artistIds.firstOrNull()?.let { knownArtists[it] }?.isSyncable() == true }
      .mapNotNull { request -> request.albumId?.let { it to request.cause } }
      .toMap()
    if (albumCauses.isEmpty()) return
    // Albums already in the catalog either have their tracks synced already or have a SyncAlbumDetails pending.
    val existingAlbumIds = appAlbumRepository.findByAlbumIds(albumCauses.keys.map { AlbumId(it) }.toSet()).map { it.id.value }.toSet()
    val now = Clock.System.now()
    albumCauses.filterKeys { it !in existingAlbumIds }.forEach { (albumId, cause) ->
      syncTraceRepository.upsert(SyncTrace(SyncTraceEntityType.ALBUM, albumId, cause, now))
      outboxPort.enqueue(DomainOutboxEvent.SyncAlbumDetails(albumId))
    }
  }

  /**
   * Checks which artists are missing from app_artist and enqueues SyncArtistDetails.
   */
  fun syncArtists(artistIds: List<String>, cause: SyncCause) {
    if (artistIds.isEmpty()) return
    syncArtists(artistIds.associateWith { cause })
  }

  /**
   * Returns the sync status of all artists that were already in the catalog.
   */
  private fun syncArtists(artistCauses: Map<String, SyncCause>): Map<String, ArtistSyncStatus> {
    if (artistCauses.isEmpty()) return emptyMap()
    val existingArtists = appArtistRepository.findByArtistIds(artistCauses.keys.map { ArtistId(it) }.toSet()).associate { it.id.value to it.syncStatus }
    val newArtistIds = artistCauses.keys.filter { it !in existingArtists }
    if (newArtistIds.isEmpty()) return existingArtists
    val now = Clock.System.now()
    newArtistIds.forEach { artistId ->
      val cause = artistCauses.getValue(artistId)
      syncTraceRepository.upsert(SyncTrace(SyncTraceEntityType.ARTIST, artistId, cause, now))
      outboxPort.enqueue(DomainOutboxEvent.SyncArtistDetails(artistId, fromPlaylist = cause is SyncCause.Playlist))
    }
    return existingArtists
  }

  private fun ArtistSyncStatus.isSyncable() = this == ArtistSyncStatus.SYNC || this == ArtistSyncStatus.SYNC_ASSUMPTION
}
