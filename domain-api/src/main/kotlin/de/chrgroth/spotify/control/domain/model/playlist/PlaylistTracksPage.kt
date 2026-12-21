package de.chrgroth.spotify.control.domain.model.playlist

data class PlaylistTracksPage(
  val snapshotId: String,
  val tracks: List<PlaylistTrack>,
  val nextUrl: String?,
  // Spotify offset of this page and of the next page (null if this is the last page).
  val offset: Int = 0,
  val nextOffset: Int? = null,
)
