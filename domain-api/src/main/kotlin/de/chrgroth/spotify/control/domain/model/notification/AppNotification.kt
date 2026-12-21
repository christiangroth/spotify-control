package de.chrgroth.spotify.control.domain.model.notification

import kotlin.time.Instant

@JvmInline
value class AppNotificationId(val value: String)

/**
 * User-facing notification types. Every notification lands in the in-app notification menu; whether it is also sent
 * as push notification is decided per type by the user ([NotificationSettings]).
 */
enum class NotificationType(val pushDefault: Boolean, val configurable: Boolean = true) {
  PLAYLIST_CHECK_VIOLATIONS_CHANGED(pushDefault = true),
  PLAYLIST_CHECK_PASSED(pushDefault = true),
  PLAYLIST_SYNC_FAILED(pushDefault = true),
  SPOTIFY_LOGIN_INVALID(pushDefault = true),
  WEEKLY_DIGEST(pushDefault = true),
  ARTIST_DISCOGRAPHY_GAP_DETECTED(pushDefault = true),
  OUTBOX_PARTITION_PAUSED(pushDefault = true),
  OUTBOX_PARTITION_RESUMED(pushDefault = false),
  OUTBOX_TASK_FAILED(pushDefault = true),

  /** Triggered from the config page to verify the setup; always pushed, therefore not configurable. */
  TEST(pushDefault = true, configurable = false),
}

data class AppNotification(
  val id: AppNotificationId,
  val type: NotificationType,
  val title: String,
  val body: String,
  /** Relative app URL opened when the notification is tapped. */
  val link: String,
  val createdAt: Instant,
  val read: Boolean,
)

/** Content of a new notification, before it is persisted. */
data class NotificationContent(
  val type: NotificationType,
  val title: String,
  val body: String,
  val link: String,
)
