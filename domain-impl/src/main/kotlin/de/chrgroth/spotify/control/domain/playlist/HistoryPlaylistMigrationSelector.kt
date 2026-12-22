package de.chrgroth.spotify.control.domain.playlist

import de.chrgroth.spotify.control.domain.catalog.release.ReleaseCatalog
import de.chrgroth.spotify.control.domain.catalog.release.TrackTitleNormalizer
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack

/**
 * Selects the tracks of the "All" playlist to copy into the "history-2017" playlist: every *song* of "All" that is in
 * no year playlist and not yet in the history playlist, one version per song, in the order of its first occurrence.
 *
 * Songs are compared by main artist (first artist id) and normalized title ([TrackTitleNormalizer]) instead of track
 * id, because Spotify keeps different track ids for the single, EP and album version of the same song. Tracks without
 * catalog data are compared by track id only. Among several versions of a song in "All" the original release wins
 * ([ReleaseCatalog.preferredVersion]).
 */
object HistoryPlaylistMigrationSelector {

  data class Selection(
    val sourceTracks: Int,
    val candidates: Int,
    val skippedVersions: Int,
    val alreadyPresent: Int,
    val trackIdsToAdd: List<TrackId>,
  )

  fun select(
    sourceTracks: List<PlaylistTrack>,
    yearTracks: List<PlaylistTrack>,
    historyTracks: List<PlaylistTrack>,
    appTrackById: Map<TrackId, AppTrack>,
    catalog: ReleaseCatalog,
  ): Selection {
    val year = SongIndex(yearTracks, appTrackById)
    val history = SongIndex(historyTracks, appTrackById)

    val candidateTracks = sourceTracks.filterNot { year.contains(it, appTrackById) }
    // LinkedHashMap keeps the order of the first occurrence of each song in "All".
    val tracksBySong = candidateTracks.groupByTo(LinkedHashMap()) { songKey(it, appTrackById) }
    val (presentSongs, missingSongs) = tracksBySong.values.partition { versions -> versions.any { history.contains(it, appTrackById) } }

    val trackIdsToAdd = missingSongs.map { versions -> preferredVersion(versions, appTrackById, catalog) }
    return Selection(
      sourceTracks = sourceTracks.size,
      candidates = tracksBySong.size,
      skippedVersions = candidateTracks.size - tracksBySong.size,
      alreadyPresent = presentSongs.size,
      trackIdsToAdd = trackIdsToAdd,
    )
  }

  private fun preferredVersion(versions: List<PlaylistTrack>, appTrackById: Map<TrackId, AppTrack>, catalog: ReleaseCatalog): TrackId {
    val appTracks = versions.mapNotNull { appTrackById[it.trackId] }.distinctBy { it.id }
    return if (appTracks.isEmpty()) versions.first().trackId else catalog.preferredVersion(appTracks).id
  }

  /** Main artist + normalized title, or the track id for tracks without catalog data. */
  private fun songKey(track: PlaylistTrack, appTrackById: Map<TrackId, AppTrack>): String =
    appTrackById[track.trackId]
      ?.let { "song:${track.mainArtistId.value}:${TrackTitleNormalizer.normalize(it.title)}" }
      ?: "track:${track.trackId.value}"

  /** Songs of a set of playlists, matched by song key and additionally by track id. */
  private class SongIndex(tracks: List<PlaylistTrack>, appTrackById: Map<TrackId, AppTrack>) {
    private val trackIds = tracks.map { it.trackId }.toSet()
    private val songKeys = tracks.map { songKey(it, appTrackById) }.toSet()

    fun contains(track: PlaylistTrack, appTrackById: Map<TrackId, AppTrack>): Boolean =
      track.trackId in trackIds || songKey(track, appTrackById) in songKeys
  }
}
