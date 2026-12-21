package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationSettingsRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.notification.PushSubscriptionRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@QuarkusTest
class NotificationRepositoryAdapterTests {

  @Inject
  lateinit var notificationRepository: NotificationRepositoryPort

  @Inject
  lateinit var subscriptionRepository: PushSubscriptionRepositoryPort

  @Inject
  lateinit var settingsRepository: NotificationSettingsRepositoryPort

  private fun notification(createdAt: Instant = Clock.System.now()) = AppNotification(
    id = AppNotificationId(UUID.randomUUID().toString()),
    type = NotificationType.WEEKLY_DIGEST,
    title = "title",
    body = "body",
    link = "/stats",
    createdAt = Instant.fromEpochMilliseconds(createdAt.toEpochMilliseconds()),
    read = false,
  )

  @Test
  fun `notifications round-trip, can be marked read and old ones are deleted`() {
    val recent = notification()
    val old = notification(Clock.System.now() - 400.days)
    notificationRepository.insert(recent)
    notificationRepository.insert(old)

    assertThat(notificationRepository.findRecent(1000)).contains(recent, old)
    assertThat(notificationRepository.markRead(recent.id)).isTrue()
    assertThat(notificationRepository.findRecent(1000).first { it.id == recent.id }.read).isTrue()

    notificationRepository.deleteCreatedBefore(Clock.System.now() - 90.days)
    assertThat(notificationRepository.findRecent(1000).map { it.id }).contains(recent.id).doesNotContain(old.id)
  }

  @Test
  fun `subscriptions are upserted by endpoint`() {
    val endpoint = "https://push.example.org/${UUID.randomUUID()}"
    val createdAt = Instant.fromEpochSeconds(1_000)
    subscriptionRepository.upsert(PushSubscription(endpoint, "p1", "a1", "iPhone", createdAt))
    subscriptionRepository.upsert(PushSubscription(endpoint, "p2", "a2", "iPhone", createdAt))

    assertThat(subscriptionRepository.findAll().filter { it.endpoint == endpoint }).containsExactly(PushSubscription(endpoint, "p2", "a2", "iPhone", createdAt))

    subscriptionRepository.delete(endpoint)
    assertThat(subscriptionRepository.findAll().map { it.endpoint }).doesNotContain(endpoint)
  }

  @Test
  fun `push settings are stored per type`() {
    settingsRepository.setPushEnabled(NotificationType.PLAYLIST_CHECK_PASSED, false)
    assertThat(settingsRepository.load().isPushEnabled(NotificationType.PLAYLIST_CHECK_PASSED)).isFalse()

    settingsRepository.setPushEnabled(NotificationType.PLAYLIST_CHECK_PASSED, true)
    assertThat(settingsRepository.load().isPushEnabled(NotificationType.PLAYLIST_CHECK_PASSED)).isTrue()
  }
}
