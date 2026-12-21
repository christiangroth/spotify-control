package de.chrgroth.spotify.control.domain.port.out.playlist

import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack

interface PlaylistRepositoryPort {
  fun findAll(): List<PlaylistInfo>
  fun replaceAll(playlists: List<PlaylistInfo>)
  fun findByPlaylistId(playlistId: String): Playlist?
  fun findExistingIds(playlistIds: Collection<String>): Set<String>
  fun findTrackCounts(): Map<String, Int>
  fun findDistinctArtistIds(): Map<String, Set<ArtistId>>
  fun save(playlist: Playlist)
  /**
   * Appends the tracks of the page at [pageOffset] if the stored playlist currently expects exactly this page, and then
   * expects [nextPageOffset]. Returns false if the page was not applied, i.e. it belongs to a superseded sync run or was
   * already applied before.
   */
  fun appendTracks(playlistId: String, pageOffset: Int, nextPageOffset: Int?, tracks: List<PlaylistTrack>): Boolean
  fun updateLastSyncTime(playlistId: String, time: kotlin.time.Instant)
  fun setAllSyncInactive()
}
