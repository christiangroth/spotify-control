package de.chrgroth.spotify.control.domain.notification

import de.chrgroth.spotify.control.domain.model.infra.OutboxPartitionStats
import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.PushTestResult
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.quarkus.runtime.StartupEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class OutboxNotificationAdapterTests {

  private val content = slot<NotificationContent>()
  private val tag = slot<String>()
  private val notifications: NotificationService = mockk {
    every { publish(capture(content), capture(tag)) } returns PushTestResult(0, 0)
  }
  private val outboxPort: OutboxPort = mockk {
    every { getPartitionStats() } returns listOf(
      OutboxPartitionStats(name = "to-spotify-playback", status = "PAUSED", documentCount = 0L, blockedUntil = Clock.System.now() + 2.hours),
    )
  }
  private val adapter = OutboxNotificationAdapter(notifications, outboxPort)

  @Test
  fun `partition events before startup are suppressed`() {
    adapter.onPartitionPaused("to-spotify-playback", "RATE_LIMITED")
    adapter.onPartitionActivated("to-spotify-playback")

    verify(exactly = 0) { notifications.publish(any(), any()) }
  }

  @Test
  fun `partition paused after startup includes reason and pause end`() {
    adapter.onStartup(StartupEvent())

    adapter.onPartitionPaused("to-spotify-playback", "RATE_LIMITED")

    assertThat(content.captured.type).isEqualTo(NotificationType.OUTBOX_PARTITION_PAUSED)
    assertThat(content.captured.body).startsWith("to-spotify-playback (reason: RATE_LIMITED), paused until ")
    assertThat(content.captured.link).isEqualTo("/outbox-viewer")
    assertThat(tag.captured).isEqualTo("outbox-partition-to-spotify-playback")
  }

  @Test
  fun `partition resumed after startup replaces the paused notification`() {
    adapter.onStartup(StartupEvent())

    adapter.onPartitionActivated("to-spotify-playback")

    assertThat(content.captured.type).isEqualTo(NotificationType.OUTBOX_PARTITION_RESUMED)
    assertThat(tag.captured).isEqualTo("outbox-partition-to-spotify-playback")
  }

  @Test
  fun `failed task is always published`() {
    adapter.onTaskFailed("to-spotify-playlist", "SyncPlaylistInfo")

    assertThat(content.captured.type).isEqualTo(NotificationType.OUTBOX_TASK_FAILED)
    assertThat(content.captured.body).isEqualTo("'SyncPlaylistInfo' in partition to-spotify-playlist failed permanently (all retries exhausted).")
  }
}
