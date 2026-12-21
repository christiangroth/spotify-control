package de.chrgroth.spotify.control.domain.notification

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.error.NotificationError
import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationSettings
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushDeliveryResult
import de.chrgroth.spotify.control.domain.model.notification.PushMessage
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.model.notification.PushTestResult
import de.chrgroth.spotify.control.domain.model.notification.StoredVapidKeys
import de.chrgroth.spotify.control.domain.model.notification.VapidKeys
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationCleanupPort
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationPort
import de.chrgroth.spotify.control.domain.port.`in`.notification.PushSettingsPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRefreshPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationSettingsRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.PushSubscriptionRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.WebPushPort
import de.chrgroth.spotify.control.domain.port.out.user.TokenEncryptionPort
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Central place for user-facing notifications: every notification is stored for the in-app notification menu and,
 * if enabled for its type, pushed to all registered devices via Web Push.
 */
@ApplicationScoped
@Suppress("Unused", "TooManyFunctions")
class NotificationService(
  private val notificationRepository: NotificationRepositoryPort,
  private val subscriptionRepository: PushSubscriptionRepositoryPort,
  private val settingsRepository: NotificationSettingsRepositoryPort,
  private val webPush: WebPushPort,
  private val tokenEncryption: TokenEncryptionPort,
  private val refresh: NotificationRefreshPort,
) : NotificationPort, PushSettingsPort, NotificationCleanupPort {

  @Volatile
  private var cachedVapidKeys: VapidKeys? = null

  /** Stores [content], informs open browser tabs and pushes it to all devices if enabled. */
  fun publish(content: NotificationContent, tag: String = content.type.name.lowercase()): PushTestResult {
    val now = Clock.System.now()
    val id = AppNotificationId(UUID.randomUUID().toString())
    notificationRepository.insert(
      AppNotification(
        id = id,
        type = content.type,
        title = content.title,
        body = content.body,
        link = content.link,
        createdAt = now,
        read = false,
      ),
    )
    refresh.notifyNotificationsChanged()
    if (!settingsRepository.load().isPushEnabled(content.type)) return PushTestResult(devices = 0, delivered = 0)
    return push(PushMessage(id.value, content.title, content.body, content.link, tag, notificationRepository.countUnread()))
  }

  private fun push(message: PushMessage): PushTestResult {
    val subscriptions = subscriptionRepository.findAll()
    if (subscriptions.isEmpty()) return PushTestResult(devices = 0, delivered = 0)
    val keys = vapidKeys().getOrNull() ?: return PushTestResult(devices = subscriptions.size, delivered = 0)
    val delivered = subscriptions.count { subscription ->
      when (webPush.send(subscription, message, keys)) {
        PushDeliveryResult.DELIVERED -> true
        PushDeliveryResult.SUBSCRIPTION_GONE -> {
          logger.info { "Removing expired push subscription of device '${subscription.deviceLabel}'" }
          subscriptionRepository.delete(subscription.endpoint)
          false
        }
        PushDeliveryResult.FAILED -> false
      }
    }
    return PushTestResult(devices = subscriptions.size, delivered = delivered)
  }

  override fun deleteExpired() {
    val now = Clock.System.now()
    val read = notificationRepository.deleteCreatedBefore(now - READ_RETENTION, readOnly = true)
    val unread = notificationRepository.deleteCreatedBefore(now - UNREAD_RETENTION, readOnly = false)
    if (read + unread > 0) {
      logger.info { "Deleted $read read and $unread unread expired notification(s)" }
      refresh.notifyNotificationsChanged()
    }
  }

  override fun listRecent(): List<AppNotification> = notificationRepository.findRecent(LIST_LIMIT)

  override fun countUnread(): Long = notificationRepository.countUnread()

  override fun markRead(id: AppNotificationId): Either<DomainError, Unit> =
    if (notificationRepository.markRead(id)) {
      refresh.notifyNotificationsChanged()
      Unit.right()
    } else {
      NotificationError.NOTIFICATION_NOT_FOUND.left()
    }

  override fun markAllRead() {
    notificationRepository.markAllRead()
    refresh.notifyNotificationsChanged()
  }

  override fun getPublicKey(): Either<DomainError, String> = vapidKeys().map { it.publicKey }

  override fun getSettings(): NotificationSettings = settingsRepository.load()

  override fun setPushEnabled(type: NotificationType, enabled: Boolean): Either<DomainError, Unit> {
    if (!type.configurable) return NotificationError.NOT_CONFIGURABLE.left()
    settingsRepository.setPushEnabled(type, enabled)
    logger.info { "Push notifications for $type ${if (enabled) "enabled" else "disabled"}" }
    return Unit.right()
  }

  override fun listSubscriptions(): List<PushSubscription> = subscriptionRepository.findAll()

  override fun subscribe(endpoint: String, p256dh: String, auth: String, deviceLabel: String): Either<DomainError, Unit> {
    if (!endpoint.startsWith("https://") || p256dh.isBlank() || auth.isBlank()) return NotificationError.INVALID_SUBSCRIPTION.left()
    val label = deviceLabel.trim().take(MAX_DEVICE_LABEL_LENGTH).ifBlank { "Unknown device" }
    subscriptionRepository.upsert(PushSubscription(endpoint, p256dh, auth, label, Clock.System.now()))
    logger.info { "Registered push subscription for device '$label'" }
    return Unit.right()
  }

  override fun unsubscribe(endpoint: String) {
    subscriptionRepository.delete(endpoint)
    logger.info { "Removed push subscription" }
  }

  override fun sendTest(): PushTestResult =
    publish(NotificationContent(NotificationType.TEST, "Test notification", "Push notifications are working on this device.", NOTIFICATIONS_LINK))
      .also { logger.info { "Sent test notification to ${it.delivered}/${it.devices} device(s)" } }

  /** Loads the VAPID key pair, generating and storing one on first use so no deployment configuration is needed. */
  @Synchronized
  private fun vapidKeys(): Either<DomainError, VapidKeys> {
    cachedVapidKeys?.let { return it.right() }
    val stored = settingsRepository.loadVapidKeys()
    val keys = if (stored != null) {
      tokenEncryption.decrypt(stored.encryptedPrivateKey).map { VapidKeys(stored.publicKey, it) }
        .onLeft { logger.error { "Failed to decrypt stored VAPID private key: ${it.code}" } }
        .getOrNull() ?: return NotificationError.VAPID_KEYS_UNAVAILABLE.left()
    } else {
      val generated = webPush.generateVapidKeys()
      val encrypted = tokenEncryption.encrypt(generated.privateKey).getOrNull() ?: return NotificationError.VAPID_KEYS_UNAVAILABLE.left()
      settingsRepository.saveVapidKeys(StoredVapidKeys(generated.publicKey, encrypted))
      logger.info { "Generated new VAPID key pair for web push" }
      generated
    }
    cachedVapidKeys = keys
    return keys.right()
  }

  companion object : KLogging() {
    const val NOTIFICATIONS_LINK = "/notifications"
    private const val LIST_LIMIT = 100
    private const val MAX_DEVICE_LABEL_LENGTH = 100
    private val READ_RETENTION = 7.days
    private val UNREAD_RETENTION = 90.days
  }
}
