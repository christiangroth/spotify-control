package de.chrgroth.spotify.control.domain.model.playlist

import kotlin.time.Instant

data class PlaylistOverviewItem(
  val playlistId: String,
  val name: String,
  val type: PlaylistType?,
  val syncStatus: PlaylistSyncStatus,
  // Number of stored tracks, null if no playlist data has been synced yet.
  val trackCount: Int?,
  val lastSyncTime: Instant?,
)
