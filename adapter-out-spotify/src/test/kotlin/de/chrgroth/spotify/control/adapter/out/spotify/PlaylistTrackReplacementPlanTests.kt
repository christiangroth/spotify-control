package de.chrgroth.spotify.control.adapter.out.spotify

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PlaylistTrackReplacementPlanTests {

  @Test
  fun `replaces a single track at its position`() {
    val playlist = listOf("a", "old", "b")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old" to "new"))

    assertThat(plan.inserts).containsExactly(PlaylistTrackReplacementPlan.Insert(2, "new"))
    assertThat(plan.removeTrackIds).containsExactly("old")
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("a", "new", "b")
  }

  @Test
  fun `replaces several tracks keeping the playlist order, inserting from the end`() {
    val playlist = listOf("o1", "a", "o2", "b", "c", "o3")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("o1" to "n1", "o2" to "n2", "o3" to "n3"))

    assertThat(plan.inserts.map { it.position }).containsExactly(6, 3, 1)
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("n1", "a", "n2", "b", "c", "n3")
  }

  @Test
  fun `replaces a track that is in the playlist several times without creating duplicates`() {
    val playlist = listOf("old", "a", "old", "old", "b")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old" to "new"))

    assertThat(plan.inserts).containsExactly(PlaylistTrackReplacementPlan.Insert(1, "new"))
    assertThat(plan.removeTrackIds).containsExactly("old")
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("new", "a", "b")
  }

  @Test
  fun `keeps positions of non track items such as episodes and local files`() {
    val playlist = listOf(null, "old", null, "a")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old" to "new"))

    assertThat(applyLikeSpotify(playlist, plan)).containsExactly(null, "new", null, "a")
  }

  @Test
  fun `does not insert the new track again when it is already in the playlist`() {
    val playlist = listOf("new", "old", "a")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old" to "new"))

    assertThat(plan.inserts).isEmpty()
    assertThat(plan.removeTrackIds).containsExactly("old")
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("new", "a")
  }

  @Test
  fun `inserts target track only once at the first position when multiple old tracks map to it`() {
    val playlist = listOf("a", "old1", "b", "old2", "c")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old1" to "new", "old2" to "new"))

    assertThat(plan.inserts).containsExactly(PlaylistTrackReplacementPlan.Insert(2, "new"))
    assertThat(plan.removeTrackIds).containsExactlyInAnyOrder("old1", "old2")
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("a", "new", "b", "c")
  }

  @Test
  fun `removes all mapped old tracks without inserting when target track is already present`() {
    val playlist = listOf("a", "old1", "b", "old2", "new", "c")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old1" to "new", "old2" to "new"))

    assertThat(plan.inserts).isEmpty()
    assertThat(plan.removeTrackIds).containsExactlyInAnyOrder("old1", "old2")
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("a", "b", "new", "c")
  }

  @Test
  fun `skips tracks that are no longer in the playlist so a retry after success changes nothing`() {
    val plan = PlaylistTrackReplacementPlan.of(listOf("new", "a"), mapOf("old" to "new"))

    assertThat(plan.isEmpty).isTrue()
  }

  @Test
  fun `retry after an interrupted run does not insert the new track twice`() {
    // First run inserted "new" after "old" but failed before removing "old".
    val playlist = listOf("a", "old", "new", "b")

    val plan = PlaylistTrackReplacementPlan.of(playlist, mapOf("old" to "new"))

    assertThat(plan.inserts).isEmpty()
    assertThat(applyLikeSpotify(playlist, plan)).containsExactly("a", "new", "b")
  }

  @Test
  fun `ignores replacements of a track by itself`() {
    val plan = PlaylistTrackReplacementPlan.of(listOf("a", "b"), mapOf("a" to "a"))

    assertThat(plan.isEmpty).isTrue()
  }

  @Test
  fun `rejects chained replacements`() {
    assertThatThrownBy { PlaylistTrackReplacementPlan.of(listOf("a", "b"), mapOf("a" to "b", "b" to "c")) }
      .isInstanceOf(IllegalArgumentException::class.java)
  }

  /** Mimics Spotify: POST `/items` with `position` inserts there, DELETE `/items` removes all occurrences of a URI. */
  private fun applyLikeSpotify(playlist: List<String?>, plan: PlaylistTrackReplacementPlan): List<String?> {
    val items = playlist.toMutableList()
    plan.inserts.forEach { items.add(it.position, it.trackId) }
    items.removeAll { it in plan.removeTrackIds }
    return items
  }
}
