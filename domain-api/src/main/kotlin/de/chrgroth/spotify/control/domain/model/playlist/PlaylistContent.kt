package de.chrgroth.spotify.control.domain.model.playlist

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId

/** One page of the stored tracks of a playlist, in playlist order and enriched with catalog data. */
data class PlaylistContent(
  val playlistId: String,
  // Null if the playlist data is stored but the playlist is no longer part of the known playlists.
  val name: String?,
  val total: Int,
  val offset: Int,
  val tracks: List<PlaylistContentTrack>,
)

data class PlaylistContentTrack(
  // 0-based position within the whole playlist, not within the page.
  val position: Int,
  val trackId: TrackId,
  val title: String?,
  val artistName: String?,
  val artistIds: List<ArtistId>,
  val albumId: AlbumId?,
  val albumTitle: String?,
  // Spotify album_type, e.g. album, single or compilation.
  val albumType: String?,
  val releaseDate: String?,
  val inCatalog: Boolean,
)
