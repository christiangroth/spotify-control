package de.chrgroth.spotify.control.domain.model.playlist

data class Playlist(
  val spotifyPlaylistId: String,
  val tracks: List<PlaylistTrack>,
  // Spotify offset of the next page the running data sync expects, null once the sync completed. Pages are only applied
  // if their offset matches, so overlapping sync runs or retried pages cannot append the same tracks twice.
  val syncNextPageOffset: Int? = null,
) {
  val numberOfTracks: Int get() = tracks.size
}
