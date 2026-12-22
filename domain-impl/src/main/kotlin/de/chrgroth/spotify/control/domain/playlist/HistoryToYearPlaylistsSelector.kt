package de.chrgroth.spotify.control.domain.playlist

import de.chrgroth.spotify.control.domain.catalog.release.TrackTitleNormalizer
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack

/**
 * Selects the songs of the history playlist whose release year (year of the album the playlist track belongs to) is
 * after the history year and has a year playlist. Every such track leaves the history playlist; it is only added to the
 * year playlist if the song is not on it yet. Songs are compared by track id and by main artist plus normalized title
 * ([TrackTitleNormalizer]), so another version of a song already on the year playlist counts as present.
 */
internal object HistoryToYearPlaylistsSelector {

  data class YearPlaylist(val playlistId: String, val year: Int, val tracks: List<PlaylistTrack>)

  data class YearMove(val playlistId: String, val year: Int, val trackIdsToRemove: List<TrackId>, val trackIdsToAdd: List<TrackId>)

  fun select(
    historyTracks: List<PlaylistTrack>,
    historyYear: Int,
    yearPlaylists: List<YearPlaylist>,
    releaseYearByAlbumId: Map<AlbumId, Int>,
    appTrackById: Map<TrackId, AppTrack>,
  ): List<YearMove> {
    val playlistByYear = yearPlaylists.associateBy { it.year }
    return historyTracks
      .distinctBy { it.trackId }
      .mapNotNull { track ->
        val year = track.albumId?.let { releaseYearByAlbumId[it] }?.takeIf { it > historyYear } ?: return@mapNotNull null
        playlistByYear[year]?.let { it to track }
      }
      .groupBy({ it.first }, { it.second })
      .map { (yearPlaylist, tracks) ->
        val presentTrackIds = yearPlaylist.tracks.map { it.trackId }.toMutableSet()
        val presentSongKeys = yearPlaylist.tracks.map { songKey(it, appTrackById) }.toMutableSet()
        val toAdd = tracks.filter { track ->
          val present = track.trackId in presentTrackIds || songKey(track, appTrackById) in presentSongKeys
          presentTrackIds += track.trackId
          presentSongKeys += songKey(track, appTrackById)
          !present
        }
        YearMove(yearPlaylist.playlistId, yearPlaylist.year, tracks.map { it.trackId }, toAdd.map { it.trackId })
      }
      .sortedBy { it.year }
  }

  /** Main artist + normalized title, or the track id for tracks without catalog data. */
  private fun songKey(track: PlaylistTrack, appTrackById: Map<TrackId, AppTrack>): String =
    appTrackById[track.trackId]
      ?.let { "song:${track.mainArtistId.value}:${TrackTitleNormalizer.normalize(it.title)}" }
      ?: "track:${track.trackId.value}"
}
