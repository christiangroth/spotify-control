package de.chrgroth.spotify.control.domain.model.playlist

enum class PlaylistType {
  ALL,
  YEAR,
  HISTORY,
  SINGULARITY,
  SINGULARITY_STAGING,
  UNKNOWN,
  ;

  companion object {
    const val SINGULARITY_PLAYLIST_NAME = "End of the Road"
    const val SINGULARITY_STAGING_PLAYLIST_NAME = "Start of the Road"

    /** Prefix of the history playlist bundling everything heard before the first year playlist, e.g. "2017-history". */
    const val HISTORY_PLAYLIST_NAME_PREFIX = "2017-"
  }
}
