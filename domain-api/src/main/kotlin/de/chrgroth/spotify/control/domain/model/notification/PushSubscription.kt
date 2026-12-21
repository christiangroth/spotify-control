package de.chrgroth.spotify.control.domain.model.notification

import kotlin.time.Instant

/**
 * A Web Push subscription of one browser / home screen app, as delivered by `PushManager.subscribe()`.
 * [p256dh] and [auth] are the base64url encoded client keys used to encrypt the payload.
 */
data class PushSubscription(
  val endpoint: String,
  val p256dh: String,
  val auth: String,
  val deviceLabel: String,
  val createdAt: Instant,
)

/** VAPID key pair identifying this server against the push services, both base64url encoded (raw EC P-256 format). */
data class VapidKeys(
  val publicKey: String,
  val privateKey: String,
)

/** Persisted form of [VapidKeys]: the private key is encrypted at rest. */
data class StoredVapidKeys(
  val publicKey: String,
  val encryptedPrivateKey: String,
)

data class PushMessage(
  val notificationId: String,
  val title: String,
  val body: String,
  val link: String,
  /** Notifications with the same tag replace each other on the device. */
  val tag: String,
  val unreadCount: Long,
)

enum class PushDeliveryResult {
  DELIVERED,

  /** The push service reports the subscription as expired or unsubscribed; it should be removed. */
  SUBSCRIPTION_GONE,
  FAILED,
}

data class PushTestResult(
  val devices: Int,
  val delivered: Int,
)

data class NotificationSettings(
  val pushEnabled: Map<NotificationType, Boolean>,
) {
  fun isPushEnabled(type: NotificationType): Boolean = !type.configurable || (pushEnabled[type] ?: type.pushDefault)
}
