package de.chrgroth.spotify.control.domain.notification

import arrow.core.right
import de.chrgroth.spotify.control.domain.error.NotificationError
import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationSettings
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushDeliveryResult
import de.chrgroth.spotify.control.domain.model.notification.PushMessage
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.model.notification.StoredVapidKeys
import de.chrgroth.spotify.control.domain.model.notification.VapidKeys
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRefreshPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationSettingsRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.PushSubscriptionRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.WebPushPort
import de.chrgroth.spotify.control.domain.port.out.user.TokenEncryptionPort
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Instant

class NotificationServiceTests {

  private val notificationRepository: NotificationRepositoryPort = mockk(relaxUnitFun = true) {
    every { countUnread() } returns 2
  }
  private val subscriptionRepository: PushSubscriptionRepositoryPort = mockk(relaxUnitFun = true)
  private val settingsRepository: NotificationSettingsRepositoryPort = mockk(relaxUnitFun = true) {
    every { load() } returns NotificationSettings(emptyMap())
    every { loadVapidKeys() } returns StoredVapidKeys("public", "encrypted-private")
  }
  private val webPush: WebPushPort = mockk()
  private val tokenEncryption: TokenEncryptionPort = mockk {
    every { decrypt("encrypted-private") } returns "private".right()
  }
  private val refresh: NotificationRefreshPort = mockk(relaxUnitFun = true)

  private val service = NotificationService(notificationRepository, subscriptionRepository, settingsRepository, webPush, tokenEncryption, refresh)

  private val content = NotificationContent(NotificationType.PLAYLIST_SYNC_FAILED, "Playlist sync failed", "Reason: X", "/playlists")

  private fun subscription(endpoint: String) = PushSubscription(endpoint, "p256dh", "auth", "iPhone", Clock.System.now())

  @Test
  fun `publish stores the notification, refreshes open tabs and pushes to all devices`() {
    val stored = slot<AppNotification>()
    every { notificationRepository.insert(capture(stored)) } just runs
    every { subscriptionRepository.findAll() } returns listOf(subscription("https://push/1"), subscription("https://push/2"))
    val message = slot<PushMessage>()
    every { webPush.send(any(), capture(message), VapidKeys("public", "private")) } returns PushDeliveryResult.DELIVERED

    val result = service.publish(content)

    assertThat(stored.captured.title).isEqualTo("Playlist sync failed")
    assertThat(stored.captured.read).isFalse()
    assertThat(message.captured.link).isEqualTo("/playlists")
    assertThat(message.captured.unreadCount).isEqualTo(2)
    assertThat(result.delivered).isEqualTo(2)
    verify { refresh.notifyNotificationsChanged() }
  }

  @Test
  fun `publish does not push when push is disabled for the type`() {
    every { settingsRepository.load() } returns NotificationSettings(mapOf(NotificationType.PLAYLIST_SYNC_FAILED to false))

    service.publish(content)

    verify { notificationRepository.insert(any()) }
    verify(exactly = 0) { webPush.send(any(), any(), any()) }
  }

  @Test
  fun `test notification is pushed even if every type is disabled`() {
    every { settingsRepository.load() } returns NotificationSettings(NotificationType.entries.associateWith { false })
    every { subscriptionRepository.findAll() } returns listOf(subscription("https://push/1"))
    every { webPush.send(any(), any(), any()) } returns PushDeliveryResult.DELIVERED

    val result = service.sendTest()

    assertThat(result.devices).isEqualTo(1)
    assertThat(result.delivered).isEqualTo(1)
  }

  @Test
  fun `expired subscriptions are removed`() {
    every { subscriptionRepository.findAll() } returns listOf(subscription("https://push/gone"))
    every { webPush.send(any(), any(), any()) } returns PushDeliveryResult.SUBSCRIPTION_GONE

    val result = service.publish(content)

    assertThat(result.delivered).isZero()
    verify { subscriptionRepository.delete("https://push/gone") }
  }

  @Test
  fun `vapid keys are generated and stored encrypted on first use`() {
    every { settingsRepository.loadVapidKeys() } returns null
    every { webPush.generateVapidKeys() } returns VapidKeys("new-public", "new-private")
    every { tokenEncryption.encrypt("new-private") } returns "new-encrypted".right()

    val publicKey = service.getPublicKey()

    assertThat(publicKey.getOrNull()).isEqualTo("new-public")
    verify { settingsRepository.saveVapidKeys(StoredVapidKeys("new-public", "new-encrypted")) }
    // cached afterwards
    service.getPublicKey()
    verify(exactly = 1) { webPush.generateVapidKeys() }
  }

  @Test
  fun `subscribe rejects non https endpoints and missing keys`() {
    assertThat(service.subscribe("http://push/1", "p", "a", "iPhone").leftOrNull()).isEqualTo(NotificationError.INVALID_SUBSCRIPTION)
    assertThat(service.subscribe("https://push/1", "", "a", "iPhone").leftOrNull()).isEqualTo(NotificationError.INVALID_SUBSCRIPTION)
    verify(exactly = 0) { subscriptionRepository.upsert(any()) }
  }

  @Test
  fun `subscribe stores the subscription with a fallback label`() {
    val stored = slot<PushSubscription>()
    every { subscriptionRepository.upsert(capture(stored)) } just runs

    assertThat(service.subscribe("https://push/1", "p", "a", "  ").isRight()).isTrue()

    assertThat(stored.captured.deviceLabel).isEqualTo("Unknown device")
  }

  @Test
  fun `test type cannot be configured`() {
    assertThat(service.setPushEnabled(NotificationType.TEST, false).leftOrNull()).isEqualTo(NotificationError.NOT_CONFIGURABLE)
  }

  @Test
  fun `markRead reports unknown notifications`() {
    every { notificationRepository.markRead(AppNotificationId("missing")) } returns false

    assertThat(service.markRead(AppNotificationId("missing")).leftOrNull()).isEqualTo(NotificationError.NOTIFICATION_NOT_FOUND)
    verify(exactly = 0) { refresh.notifyNotificationsChanged() }
  }

  @Test
  fun `cleanup deletes read notifications after 7 days and unread ones after 90 days`() {
    val readThreshold = slot<Instant>()
    val unreadThreshold = slot<Instant>()
    every { notificationRepository.deleteCreatedBefore(capture(readThreshold), true) } returns 3
    every { notificationRepository.deleteCreatedBefore(capture(unreadThreshold), false) } returns 1

    service.deleteExpired()

    assertThat((Clock.System.now() - readThreshold.captured).inWholeDays).isEqualTo(7)
    assertThat((Clock.System.now() - unreadThreshold.captured).inWholeDays).isEqualTo(90)
    verify { refresh.notifyNotificationsChanged() }
  }

  @Test
  fun `settings fall back to the type default`() {
    val settings = NotificationSettings(mapOf(NotificationType.WEEKLY_DIGEST to false))

    assertThat(settings.isPushEnabled(NotificationType.WEEKLY_DIGEST)).isFalse()
    assertThat(settings.isPushEnabled(NotificationType.PLAYLIST_SYNC_FAILED)).isTrue()
  }
}
