package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckDashboardSummary
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckViolation
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistId
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseClassification
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseIneligibleReason
import de.chrgroth.spotify.control.domain.model.playlist.ViolationRelease
import de.chrgroth.spotify.control.domain.port.out.readmodel.PlaylistCheckDashboardRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import kotlin.time.Clock
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@QuarkusTest
class PlaylistCheckDashboardRepositoryTests {

  @Inject
  lateinit var playlistCheckDashboardRepository: PlaylistCheckDashboardRepositoryPort

  @Inject
  lateinit var playlistCheckDashboardDocumentRepository: PlaylistCheckDashboardDocumentRepository

  @Inject
  lateinit var playlistCheckDashboardRepositoryAdapter: PlaylistCheckDashboardRepositoryAdapter

  @BeforeEach
  fun cleanUp() {
    playlistCheckDashboardDocumentRepository.deleteAll()
    playlistCheckDashboardRepositoryAdapter.invalidateCache()
  }

  private fun buildSummary(lastCheck: Instant) = PlaylistCheckDashboardSummary(
    checks = listOf(
      AppPlaylistCheck(
        checkId = "playlist-1:test-check",
        playlistId = PlaylistId("playlist-1"),
        lastCheck = lastCheck,
        succeeded = false,
        violations = listOf(PlaylistCheckViolation(id = "t1", message = "Artist – Track")),
      ),
    ),
    playlistNameById = mapOf("playlist-1" to "Playlist One"),
  )

  @Test
  fun `find returns null when no dashboard has been saved yet`() {
    assertThat(playlistCheckDashboardRepository.find()).isNull()
  }

  @Test
  fun `save and find round-trips the dashboard summary`() {
    val lastCheck = Clock.System.now().let { Instant.fromEpochMilliseconds(it.toEpochMilliseconds()) }
    val summary = buildSummary(lastCheck)

    playlistCheckDashboardRepository.save(summary)

    assertThat(playlistCheckDashboardRepository.find()).isEqualTo(summary)
  }

  @Test
  fun `save and find round-trips the release details of a violation`() {
    val lastCheck = Clock.System.now().let { Instant.fromEpochMilliseconds(it.toEpochMilliseconds()) }
    val releases = listOf(
      ViolationRelease("single", "Song", "1999", "single", ReleaseClassification.SINGLE, null, current = true, chosen = false),
      ViolationRelease("live", null, null, null, ReleaseClassification.ALBUM, ReleaseIneligibleReason.LIVE, current = false, chosen = false),
      ViolationRelease("album", "Album", "2000-03-01", "album", ReleaseClassification.ALBUM, null, current = false, chosen = true),
    )
    val base = buildSummary(lastCheck)
    val summary = base.copy(checks = base.checks.map { check -> check.copy(violations = check.violations.map { it.copy(releases = releases) }) })

    playlistCheckDashboardRepository.save(summary)
    playlistCheckDashboardRepositoryAdapter.invalidateCache()

    assertThat(playlistCheckDashboardRepository.find()).isEqualTo(summary)
  }

  @Test
  fun `save overwrites the previously stored dashboard summary`() {
    val lastCheck = Clock.System.now().let { Instant.fromEpochMilliseconds(it.toEpochMilliseconds()) }
    playlistCheckDashboardRepository.save(buildSummary(lastCheck))

    val updated = PlaylistCheckDashboardSummary(checks = emptyList(), playlistNameById = emptyMap())
    playlistCheckDashboardRepository.save(updated)

    assertThat(playlistCheckDashboardRepository.find()).isEqualTo(updated)
  }
}
