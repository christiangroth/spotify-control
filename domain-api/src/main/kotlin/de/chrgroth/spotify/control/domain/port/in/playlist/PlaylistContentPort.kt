package de.chrgroth.spotify.control.domain.port.`in`.playlist

import de.chrgroth.spotify.control.domain.model.playlist.PlaylistContent
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistOverviewItem

/** Read-only access to the known playlists and the stored content of a playlist. */
interface PlaylistContentPort {

  /** All known playlists, sorted by name. */
  fun getPlaylistOverview(): List<PlaylistOverviewItem>

  /**
   * The stored tracks of [playlistId] starting at [offset], at most [limit] tracks (all remaining if null), or null if no
   * playlist data is stored for [playlistId].
   */
  fun getPlaylistContent(playlistId: String, offset: Int = 0, limit: Int? = null): PlaylistContent?
}
