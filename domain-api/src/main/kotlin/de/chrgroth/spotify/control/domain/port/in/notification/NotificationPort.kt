package de.chrgroth.spotify.control.domain.port.`in`.notification

import arrow.core.Either
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId

interface NotificationPort {
  fun listRecent(): List<AppNotification>
  fun countUnread(): Long
  fun markRead(id: AppNotificationId): Either<DomainError, Unit>
  fun markAllRead()
}
