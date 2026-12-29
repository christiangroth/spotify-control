package de.chrgroth.spotify.control.domain.notification

import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.playback.aggregation.PlaybackAggregation
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.port.out.catalog.CatalogNotificationPort
import de.chrgroth.spotify.control.domain.port.out.playback.PlaybackDigestNotificationPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistCheckNotificationPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistSyncNotificationPort
import de.chrgroth.spotify.control.domain.port.out.user.AuthNotificationPort
import jakarta.enterprise.context.ApplicationScoped
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek

/** Turns the domain's user-facing events into notifications (menu + push). Slack only receives system notifications. */
@ApplicationScoped
@Suppress("Unused")
class UserNotificationAdapter(
  private val notifications: NotificationService,
) : PlaylistCheckNotificationPort, PlaylistSyncNotificationPort, AuthNotificationPort, PlaybackDigestNotificationPort, CatalogNotificationPort {

  override fun notifyCheckPassed(check: AppPlaylistCheck, playlistName: String?) {
    val name = playlistName ?: check.playlistId.value
    notifications.publish(
      NotificationContent(NotificationType.PLAYLIST_CHECK_PASSED, "Playlist check passed", "'$name': ${check.checkId} has no violations anymore.", CHECKS_LINK),
      tag = checkTag(check),
    )
  }

  override fun notifyViolationsChanged(check: AppPlaylistCheck, playlistName: String?, previousViolationCount: Int?) {
    val name = playlistName ?: check.playlistId.value
    val count = check.violations.size
    val (title, body) = if (previousViolationCount == null) {
      "Playlist check failed" to "'$name': ${check.checkId} found $count violation(s)."
    } else {
      val delta = count - previousViolationCount
      val deltaText = if (delta > 0) "+$delta" else "$delta"
      "Playlist check violations changed" to "'$name': ${check.checkId} now has $count violation(s) ($deltaText)."
    }
    notifications.publish(NotificationContent(NotificationType.PLAYLIST_CHECK_VIOLATIONS_CHANGED, title, body, CHECKS_LINK), tag = checkTag(check))
  }

  override fun notifySyncFailed(reason: String) {
    notifications.publish(NotificationContent(NotificationType.PLAYLIST_SYNC_FAILED, "Playlist sync failed", "Reason: $reason", PLAYLISTS_LINK))
  }

  override fun notifyTokenRefreshFailed() {
    notifications.publish(
      NotificationContent(NotificationType.SPOTIFY_LOGIN_INVALID, "Spotify login invalid", "Please log in again to keep syncing your data.", HOME_LINK),
    )
  }

  override fun notifyWeeklyDigest(aggregation: PlaybackAggregation) {
    if (aggregation.eventCount == 0L) return
    val minutes = aggregation.totalPlaybackSeconds / SECONDS_PER_MINUTE
    val topArtist = aggregation.artistEntries.firstOrNull()?.name
    val topTrack = aggregation.trackEntries.firstOrNull()
    val topDay = aggregation.activityEntries
      .groupingBy { it.dayOfWeek }
      .fold(0L) { total, entry -> total + entry.totalSeconds }
      .maxByOrNull { it.value }
    val body = buildList {
      add("$minutes minute(s) played")
      if (topArtist != null) add("top artist: $topArtist")
      if (topTrack != null) add("top track: ${topTrack.name}" + (topTrack.artistName?.let { " ($it)" } ?: ""))
      if (topDay != null) add("most active day: ${topDay.key.dayName()}")
    }.joinToString(", ")
    notifications.publish(
      NotificationContent(NotificationType.WEEKLY_DIGEST, "Your week in music (${aggregation.periodStart})", body.replaceFirstChar { it.uppercase() }, STATS_LINK),
    )
  }

  override fun notifyDiscographyGapDetected(artistId: ArtistId, artistName: String?, spotifyTotal: Int, localCount: Long) {
    val name = artistName ?: artistId.value
    notifications.publish(
      NotificationContent(
        NotificationType.ARTIST_DISCOGRAPHY_GAP_DETECTED,
        "Artist discography incomplete",
        "'$name': Spotify lists $spotifyTotal release(s), catalog has $localCount. Loading the full discography.",
        artistName?.let { "$CATALOG_LINK?filter=${URLEncoder.encode(it, StandardCharsets.UTF_8)}" } ?: CATALOG_LINK,
      ),
      tag = "discography-gap-${artistId.value}",
    )
  }

  private fun checkTag(check: AppPlaylistCheck) = "playlist-check-${check.playlistId.value}-${check.checkId}"

  private fun DayOfWeek.dayName(): String = name.lowercase().replaceFirstChar { it.uppercase() }

  companion object {
    private const val CHECKS_LINK = "/playlists/checks"
    private const val PLAYLISTS_LINK = "/playlists/settings"
    private const val STATS_LINK = "/stats"
    private const val CATALOG_LINK = "/catalog"
    private const val HOME_LINK = "/"
    private const val SECONDS_PER_MINUTE = 60L
  }
}
