package de.chrgroth.spotify.control.domain.playlist

import de.chrgroth.spotify.control.domain.model.playlist.PlaylistContent
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistContentTrack
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistOverviewItem
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistContentPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import jakarta.enterprise.context.ApplicationScoped

@ApplicationScoped
@Suppress("Unused")
class PlaylistContentService(
  private val playlistRepository: PlaylistRepositoryPort,
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val appArtistRepository: AppArtistRepositoryPort,
) : PlaylistContentPort {

  override fun getPlaylistOverview(): List<PlaylistOverviewItem> {
    val trackCounts = playlistRepository.findTrackCounts()
    return playlistRepository.findAll()
      .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
      .map {
        PlaylistOverviewItem(
          playlistId = it.spotifyPlaylistId,
          name = it.name,
          type = it.type,
          syncStatus = it.syncStatus,
          trackCount = trackCounts[it.spotifyPlaylistId],
          lastSyncTime = it.lastSyncTime,
        )
      }
  }

  override fun getPlaylistContent(playlistId: String, offset: Int, limit: Int?): PlaylistContent? {
    val playlist = playlistRepository.findByPlaylistId(playlistId) ?: return null
    val name = playlistRepository.findAll().firstOrNull { it.spotifyPlaylistId == playlistId }?.name
    val start = offset.coerceIn(0, playlist.tracks.size)
    val end = if (limit == null) playlist.tracks.size else (start + limit.coerceAtLeast(0)).coerceAtMost(playlist.tracks.size)
    val tracks = enrich(playlist.tracks.subList(start, end), start)
    return PlaylistContent(playlistId = playlistId, name = name, total = playlist.tracks.size, offset = offset.coerceAtLeast(0), tracks = tracks)
  }

  // Exactly one batch query per catalog collection for the requested page, never one per track. Catalog fields stay
  // null for tracks that are not in the catalog.
  private fun enrich(page: List<PlaylistTrack>, start: Int): List<PlaylistContentTrack> {
    if (page.isEmpty()) return emptyList()
    val tracksById = appTrackRepository.findByTrackIds(page.map { it.trackId }.toSet()).associateBy { it.id }
    val catalogTracks = tracksById.values
    val albumIds = catalogTracks.mapNotNull { it.albumId }.toSet()
    val albumsById = if (albumIds.isEmpty()) emptyMap() else appAlbumRepository.findByAlbumIds(albumIds).associateBy { it.id }
    val unnamedArtistIds = catalogTracks.filter { it.artistName == null }.map { it.artistId }.toSet()
    val artistsById = if (unnamedArtistIds.isEmpty()) emptyMap() else appArtistRepository.findByArtistIds(unnamedArtistIds).associateBy { it.id }

    return page.mapIndexed { index, playlistTrack ->
      val appTrack = tracksById[playlistTrack.trackId]
      val album = appTrack?.albumId?.let { albumsById[it] }
      PlaylistContentTrack(
        position = start + index,
        trackId = playlistTrack.trackId,
        title = appTrack?.title,
        artistName = appTrack?.let { it.artistName ?: artistsById[it.artistId]?.artistName },
        artistIds = playlistTrack.artistIds,
        albumId = appTrack?.albumId ?: playlistTrack.albumId,
        albumTitle = appTrack?.let { album?.title ?: it.albumName },
        albumType = album?.type,
        releaseDate = album?.releaseDate,
        inCatalog = appTrack != null,
      )
    }
  }
}
