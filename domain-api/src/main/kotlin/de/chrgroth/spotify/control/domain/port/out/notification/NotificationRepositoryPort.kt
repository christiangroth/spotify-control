package de.chrgroth.spotify.control.domain.port.out.notification

import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import kotlin.time.Instant

interface NotificationRepositoryPort {
  fun insert(notification: AppNotification)
  fun findRecent(limit: Int): List<AppNotification>
  fun countUnread(): Long
  fun markRead(id: AppNotificationId): Boolean
  fun markAllRead()
  /** Deletes notifications created before [threshold], only read ones if [readOnly]; returns the number of deleted notifications. */
  fun deleteCreatedBefore(threshold: Instant, readOnly: Boolean): Long
}
