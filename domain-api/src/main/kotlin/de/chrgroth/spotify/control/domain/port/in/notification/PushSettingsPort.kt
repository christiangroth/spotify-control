package de.chrgroth.spotify.control.domain.port.`in`.notification

import arrow.core.Either
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.notification.NotificationSettings
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.model.notification.PushTestResult

interface PushSettingsPort {
  /** Public VAPID key the browser needs as `applicationServerKey` to subscribe. */
  fun getPublicKey(): Either<DomainError, String>
  fun getSettings(): NotificationSettings
  fun setPushEnabled(type: NotificationType, enabled: Boolean): Either<DomainError, Unit>
  fun listSubscriptions(): List<PushSubscription>
  fun subscribe(endpoint: String, p256dh: String, auth: String, deviceLabel: String): Either<DomainError, Unit>
  fun unsubscribe(endpoint: String)

  /** Creates a test notification and pushes it to every registered device, regardless of the per-type settings. */
  fun sendTest(): PushTestResult
}
