package de.chrgroth.spotify.control.domain.notification

import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushTestResult
import de.chrgroth.spotify.control.domain.model.playback.aggregation.ActivityEntry
import de.chrgroth.spotify.control.domain.model.playback.aggregation.ActivityTimeWindow
import de.chrgroth.spotify.control.domain.model.playback.aggregation.AggregationPeriodType
import de.chrgroth.spotify.control.domain.model.playback.aggregation.AggregationRankEntry
import de.chrgroth.spotify.control.domain.model.playback.aggregation.PlaybackAggregation
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckViolation
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistId
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.datetime.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import kotlin.time.Clock

class UserNotificationAdapterTests {

  private val content = slot<NotificationContent>()
  private val tag = slot<String>()
  private val notifications: NotificationService = mockk {
    every { publish(capture(content), capture(tag)) } returns PushTestResult(0, 0)
  }
  private val adapter = UserNotificationAdapter(notifications)

  @Test
  fun `violations changed includes count delta and links to playlist checks`() {
    adapter.notifyViolationsChanged(check(violations = 3), "My Playlist", previousViolationCount = 1)

    assertThat(content.captured.type).isEqualTo(NotificationType.PLAYLIST_CHECK_VIOLATIONS_CHANGED)
    assertThat(content.captured.body).isEqualTo("'My Playlist': playlist-1:duplicate-tracks now has 3 violation(s) (+2).")
    assertThat(content.captured.link).isEqualTo("/playlists/checks")
    assertThat(tag.captured).isEqualTo("playlist-check-playlist-1-playlist-1:duplicate-tracks")
  }

  @Test
  fun `first failed check and passed check fall back to the playlist id`() {
    adapter.notifyViolationsChanged(check(violations = 1), null, previousViolationCount = null)
    assertThat(content.captured.title).isEqualTo("Playlist check failed")
    assertThat(content.captured.body).startsWith("'playlist-1'")

    adapter.notifyCheckPassed(check(violations = 0), null)
    assertThat(content.captured.type).isEqualTo(NotificationType.PLAYLIST_CHECK_PASSED)
  }

  @Test
  fun `weekly digest summarizes the week`() {
    adapter.notifyWeeklyDigest(
      aggregation(
        activityEntries = listOf(
          ActivityEntry(DayOfWeek.MONDAY, ActivityTimeWindow.H06_12, 120L),
          ActivityEntry(DayOfWeek.SATURDAY, ActivityTimeWindow.H12_18, 600L),
        ),
      ),
    )

    assertThat(content.captured.type).isEqualTo(NotificationType.WEEKLY_DIGEST)
    assertThat(content.captured.title).isEqualTo("Your week in music (2024-01-15)")
    assertThat(content.captured.body).isEqualTo("60 minute(s) played, top artist: Top Artist, top track: Top Track (Track Artist), most active day: Saturday")
    assertThat(content.captured.link).isEqualTo("/stats")
  }

  @Test
  fun `discography gap names the artist and links to the artist catalog`() {
    adapter.notifyDiscographyGapDetected(ArtistId("artist-1"), "Some Artist", 25, 12L)

    assertThat(content.captured.type).isEqualTo(NotificationType.ARTIST_DISCOGRAPHY_GAP_DETECTED)
    assertThat(content.captured.body).isEqualTo("'Some Artist': Spotify lists 25 release(s), catalog has 12. Loading the full discography.")
    assertThat(content.captured.link).isEqualTo("/catalog?filter=Some+Artist")
    assertThat(tag.captured).isEqualTo("discography-gap-artist-1")

    adapter.notifyDiscographyGapDetected(ArtistId("artist-2"), null, 3, 1L)
    assertThat(content.captured.body).startsWith("'artist-2'")
    assertThat(content.captured.link).isEqualTo("/catalog")
  }

  @Test
  fun `empty weekly digest is not published`() {
    adapter.notifyWeeklyDigest(aggregation(eventCount = 0))

    verify(exactly = 0) { notifications.publish(any(), any()) }
  }

  @Test
  fun `sync failure and invalid login are published`() {
    adapter.notifySyncFailed("SYNC-001")
    assertThat(content.captured.type).isEqualTo(NotificationType.PLAYLIST_SYNC_FAILED)
    assertThat(content.captured.body).isEqualTo("Reason: SYNC-001")
    assertThat(content.captured.link).isEqualTo("/playlists/settings")

    adapter.notifyTokenRefreshFailed()
    assertThat(content.captured.type).isEqualTo(NotificationType.SPOTIFY_LOGIN_INVALID)
  }

  private fun check(violations: Int) = AppPlaylistCheck(
    checkId = "playlist-1:duplicate-tracks",
    playlistId = PlaylistId("playlist-1"),
    lastCheck = Clock.System.now(),
    succeeded = violations == 0,
    violations = (1..violations).map { PlaylistCheckViolation("t$it", "Artist – Track $it") },
  )

  private fun aggregation(eventCount: Long = 5L, activityEntries: List<ActivityEntry> = emptyList()) = PlaybackAggregation(
    type = AggregationPeriodType.WEEK,
    periodStart = LocalDate(2024, 1, 15),
    totalPlaybackSeconds = 3600L,
    eventCount = eventCount,
    distinctArtistCount = 1,
    distinctTrackCount = 1,
    distinctAlbumCount = 0,
    artistEntries = listOf(AggregationRankEntry("artist-1", "Top Artist", 300L)),
    albumEntries = emptyList(),
    trackEntries = listOf(AggregationRankEntry("track-1", "Top Track", 300L, artistName = "Track Artist")),
    activityEntries = activityEntries,
  )
}
