package de.chrgroth.spotify.control.domain.playlist

import arrow.core.Either
import arrow.core.right
import de.chrgroth.spotify.control.domain.catalog.release.ReleaseCatalog
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.`in`.playlist.HistoryPlaylistMigrationPort
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import de.chrgroth.spotify.control.domain.user.CurrentUserResolver
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging

/**
 * Copies the songs of the "All" playlist that are in no year playlist into the "2017-history" playlist (see
 * [HistoryPlaylistMigrationSelector]). The Spotify writes run as one [DomainOutboxEvent.AddPlaylistTracks] per batch
 * in the playlist partition, each followed by a data sync of the history playlist. The selection skips songs already
 * in the history playlist, so running the migration again only adds what is still missing.
 */
@ApplicationScoped
@Suppress("Unused")
class HistoryPlaylistMigrationService(
  private val currentUserResolver: CurrentUserResolver,
  private val playlistRepository: PlaylistRepositoryPort,
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val playlistPort: PlaylistPort,
  private val spotifyPlaylist: SpotifyPlaylistPort,
  private val spotifyAccessToken: SpotifyAccessTokenPort,
  private val outboxPort: OutboxPort,
) : HistoryPlaylistMigrationPort {

  override fun enqueueMigration() {
    // Same partition, processed in order: the metadata sync makes a freshly created history playlist known first.
    outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistInfo())
    outboxPort.enqueue(DomainOutboxEvent.MigrateAllToHistoryPlaylist())
  }

  override fun handle(event: DomainOutboxEvent.MigrateAllToHistoryPlaylist): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    val playlistInfos = playlistRepository.findAll()
    val sourceInfo = playlistInfos.find { it.type == PlaylistType.ALL }
    val targetInfo = playlistInfos.find { it.name.startsWith(PlaylistType.HISTORY_PLAYLIST_NAME_PREFIX, ignoreCase = true) }
    val source = sourceInfo?.let { playlistRepository.findByPlaylistId(it.spotifyPlaylistId) }
    if (sourceInfo == null || targetInfo == null || source == null) {
      logger.warn {
        "Skipping migration into history playlist: source playlist of type ALL ${if (source == null) "missing or not synced" else "found"}, " +
          "target playlist '${PlaylistType.HISTORY_PLAYLIST_NAME_PREFIX}*' ${if (targetInfo == null) "missing" else "found"}"
      }
      return Unit.right()
    }

    val yearTracks = playlistInfos.filter { it.type == PlaylistType.YEAR }
      .mapNotNull { playlistRepository.findByPlaylistId(it.spotifyPlaylistId) }
      .flatMap { it.tracks }
    val historyTracks = playlistRepository.findByPlaylistId(targetInfo.spotifyPlaylistId)?.tracks.orEmpty()
    val allTrackIds = (source.tracks + yearTracks + historyTracks).map { it.trackId }.toSet()
    val appTrackById = appTrackRepository.findByTrackIds(allTrackIds).associateBy { it.id }
    val catalog = ReleaseCatalog.load(source.tracks.mapNotNull { appTrackById[it.trackId] }, appAlbumRepository, appTrackRepository)

    val selection = HistoryPlaylistMigrationSelector.select(source.tracks, yearTracks, historyTracks, appTrackById, catalog)
    prepareTarget(targetInfo)
    selection.trackIdsToAdd.chunked(BATCH_SIZE).forEach { batch ->
      outboxPort.enqueue(DomainOutboxEvent.AddPlaylistTracks(targetInfo.spotifyPlaylistId, batch.map { it.value }))
    }
    if (selection.trackIdsToAdd.isEmpty()) {
      playlistPort.enqueueSyncPlaylistData(targetInfo.spotifyPlaylistId)
    }
    logger.info {
      "Migrating '${sourceInfo.name}' (${sourceInfo.spotifyPlaylistId}) into '${targetInfo.name}' (${targetInfo.spotifyPlaylistId}): " +
        "${selection.sourceTracks} source track(s), ${selection.candidates} candidate song(s) not in any year playlist, " +
        "${selection.skippedVersions} skipped version(s), ${selection.alreadyPresent} already present, ${selection.trackIdsToAdd.size} to add"
    }
    return Unit.right()
  }

  /** Activates the history playlist (the type is then derived from its name) or corrects its type if needed. */
  private fun prepareTarget(targetInfo: PlaylistInfo) {
    when {
      targetInfo.syncStatus != PlaylistSyncStatus.ACTIVE -> playlistPort.updateSyncStatus(targetInfo.spotifyPlaylistId, PlaylistSyncStatus.ACTIVE)
      targetInfo.type != PlaylistType.HISTORY -> playlistPort.updatePlaylistType(targetInfo.spotifyPlaylistId, PlaylistType.HISTORY)
      else -> Unit.right()
    }.onLeft { error -> logger.warn { "Could not prepare history playlist '${targetInfo.name}' (${targetInfo.spotifyPlaylistId}): ${error.code}" } }
  }

  override fun handle(event: DomainOutboxEvent.AddPlaylistTracks): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    if (event.trackIds.isEmpty()) return Unit.right()
    val accessToken = spotifyAccessToken.getValidAccessToken()
    return spotifyPlaylist.addPlaylistTracks(accessToken, event.playlistId, event.trackIds).onRight {
      // Processed after all batches enqueued before it; while one is pending, further ones are deduplicated.
      outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(event.playlistId))
    }
  }

  companion object : KLogging() {
    private const val BATCH_SIZE = 100
  }
}
