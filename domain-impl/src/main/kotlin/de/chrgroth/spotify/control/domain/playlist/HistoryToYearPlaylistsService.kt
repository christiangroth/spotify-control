package de.chrgroth.spotify.control.domain.playlist

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.`in`.playlist.HistoryToYearPlaylistsPort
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
 * Moves the songs of the history playlist (e.g. "history-2017") that were released after the history year into the year
 * playlist of their release year (see [HistoryToYearPlaylistsSelector]), based on the local playlist mirror. The Spotify
 * writes run as [DomainOutboxEvent.MovePlaylistTracks] batches in the playlist partition. A second run finds nothing to
 * move once the mirrors are synced, so the move can be repeated by bumping the starter id.
 */
@ApplicationScoped
@Suppress("Unused")
class HistoryToYearPlaylistsService(
  private val currentUserResolver: CurrentUserResolver,
  private val playlistRepository: PlaylistRepositoryPort,
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val spotifyPlaylist: SpotifyPlaylistPort,
  private val spotifyAccessToken: SpotifyAccessTokenPort,
  private val outboxPort: OutboxPort,
) : HistoryToYearPlaylistsPort {

  override fun enqueueMove() {
    outboxPort.enqueue(DomainOutboxEvent.MoveHistorySongsToYearPlaylists())
  }

  override fun handle(event: DomainOutboxEvent.MoveHistorySongsToYearPlaylists): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    val playlistInfos = playlistRepository.findAll()
    val historyInfo = playlistInfos.find { it.type == PlaylistType.HISTORY }
    val historyYear = historyInfo?.name?.substringAfterLast('-')?.toIntOrNull()
    val history = historyInfo?.let { playlistRepository.findByPlaylistId(it.spotifyPlaylistId) }
    if (historyInfo == null || historyYear == null || history == null) {
      logger.warn { "Skipping move of history songs into year playlists: no synced history playlist found" }
      return Unit.right()
    }

    val yearPlaylists = playlistInfos
      .filter { it.type == PlaylistType.YEAR }
      .mapNotNull { info ->
        val year = info.name.trim().toIntOrNull() ?: return@mapNotNull null
        playlistRepository.findByPlaylistId(info.spotifyPlaylistId)?.let { HistoryToYearPlaylistsSelector.YearPlaylist(info.spotifyPlaylistId, year, it.tracks) }
      }
    val allTrackIds = (history.tracks + yearPlaylists.flatMap { it.tracks }).map { it.trackId }.toSet()
    val appTrackById = appTrackRepository.findByTrackIds(allTrackIds).associateBy { it.id }
    val releaseYearByAlbumId = appAlbumRepository.findByAlbumIds(history.tracks.mapNotNull { it.albumId }.toSet())
      .mapNotNull { album -> album.releaseDate?.take(YEAR_LENGTH)?.toIntOrNull()?.let { album.id to it } }
      .toMap()

    val moves = HistoryToYearPlaylistsSelector.select(history.tracks, historyYear, yearPlaylists, releaseYearByAlbumId, appTrackById)
    moves.forEach { move ->
      // Each batch removes exactly the songs it adds; songs already on the year playlist only need to leave the history.
      val alreadyPresent = move.trackIdsToRemove - move.trackIdsToAdd.toSet()
      move.trackIdsToAdd.chunked(BATCH_SIZE).forEach { batch -> enqueueMove(historyInfo.spotifyPlaylistId, move.playlistId, batch, batch) }
      alreadyPresent.chunked(BATCH_SIZE).forEach { batch -> enqueueMove(historyInfo.spotifyPlaylistId, move.playlistId, batch, emptyList()) }
      logger.info {
        "Moving ${move.trackIdsToRemove.size} song(s) from '${historyInfo.name}' (${historyInfo.spotifyPlaylistId}) to '${move.year}' (${move.playlistId}): " +
          "${move.trackIdsToAdd.size} to add, ${move.trackIdsToRemove.size - move.trackIdsToAdd.size} already present"
      }
    }
    if (moves.isEmpty()) {
      logger.info { "No songs to move from '${historyInfo.name}' (${historyInfo.spotifyPlaylistId}) into year playlists" }
    }
    return Unit.right()
  }

  private fun enqueueMove(sourcePlaylistId: String, targetPlaylistId: String, toRemove: List<TrackId>, toAdd: List<TrackId>) {
    outboxPort.enqueue(DomainOutboxEvent.MovePlaylistTracks(sourcePlaylistId, targetPlaylistId, toRemove.map { it.value }, toAdd.map { it.value }))
  }

  override fun handle(event: DomainOutboxEvent.MovePlaylistTracks): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    val accessToken = spotifyAccessToken.getValidAccessToken()
    val removed = if (event.removeTrackIds.isEmpty()) Unit.right() else spotifyPlaylist.removePlaylistTracks(accessToken, event.sourcePlaylistId, event.removeTrackIds)
    return removed
      .flatMap { if (event.addTrackIds.isEmpty()) Unit.right() else spotifyPlaylist.addPlaylistTracks(accessToken, event.targetPlaylistId, event.addTrackIds) }
      .onRight {
        // Processed after all batches enqueued before it; while one is pending, further ones are deduplicated.
        outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(event.sourcePlaylistId))
        outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(event.targetPlaylistId))
      }
  }

  companion object : KLogging() {
    private const val BATCH_SIZE = 100
    private const val YEAR_LENGTH = 4
  }
}
