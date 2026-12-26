package de.chrgroth.spotify.control.adapter.out.spotify

/**
 * Plans replacing tracks in a playlist using only the `/items` endpoints, which cannot remove by position: removing a
 * track URI removes *all* of its occurrences. Each new track is therefore first inserted directly after the first
 * occurrence of a track it replaces (unless the new track is already in the playlist or already scheduled for
 * insertion), then all replaced tracks are removed by URI, so replacements never introduce duplicate track IDs.
 *
 * Inserts are ordered by descending position, so each insert leaves the positions of all inserts still to come
 * untouched. Inserting before removing means an interrupted run leaves duplicates rather than losing tracks; a retry
 * skips inserts whose new track is already present in the playlist.
 */
internal data class PlaylistTrackReplacementPlan(
  val inserts: List<Insert>,
  val removeTrackIds: List<String>,
) {

  data class Insert(val position: Int, val trackId: String)

  val isEmpty: Boolean get() = inserts.isEmpty() && removeTrackIds.isEmpty()

  companion object {

    /**
     * @param currentTrackIds the playlist items in order, `null` for items that are not tracks (episodes, local files)
     * @param replacements old track id to new track id; every occurrence of an old track is removed, and each new
     *   track is inserted at most once (at the first replaced position) when not already present in the playlist
     * @throws IllegalArgumentException if a new track is also replaced (removing it would remove the inserted copies too)
     */
    fun of(currentTrackIds: List<String?>, replacements: Map<String, String>): PlaylistTrackReplacementPlan {
      val present = currentTrackIds.filterNotNull().toSet()
      val effective = replacements.filter { (old, new) -> old != new && old in present }
      val chained = effective.values.filter { it in effective.keys }
      require(chained.isEmpty()) { "Replacement targets are replaced themselves: ${chained.joinToString()}" }

      val presentOrInserted = present.toMutableSet()
      val inserts = currentTrackIds.withIndex()
        .mapNotNull { (position, trackId) -> effective[trackId]?.let { newTrackId -> position to newTrackId } }
        .filter { (_, newTrackId) -> presentOrInserted.add(newTrackId) }
        .sortedByDescending { (position, _) -> position }
        .map { (position, newTrackId) -> Insert(position + 1, newTrackId) }
      return PlaylistTrackReplacementPlan(inserts, effective.keys.toList())
    }
  }
}
