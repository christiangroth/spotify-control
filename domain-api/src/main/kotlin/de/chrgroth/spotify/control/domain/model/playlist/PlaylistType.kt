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

    /** Name of the history playlist bundling everything heard before the first year playlist, e.g. "history-2017" (full match, case-insensitive). */
    val HISTORY_PLAYLIST_NAME_REGEX = Regex("""history-\d{4}""", RegexOption.IGNORE_CASE)

    fun isHistoryPlaylistName(name: String) = HISTORY_PLAYLIST_NAME_REGEX.matches(name)
  }
}
