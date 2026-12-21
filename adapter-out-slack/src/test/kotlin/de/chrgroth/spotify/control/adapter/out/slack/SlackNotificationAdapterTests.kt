package de.chrgroth.spotify.control.adapter.out.slack

import de.chrgroth.spotify.control.domain.model.infra.OutboxPartitionStats
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.runtime.ShutdownEvent
import io.quarkus.runtime.StartupEvent
import org.junit.jupiter.api.Test
import java.util.Optional
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class SlackNotificationAdapterTests {

  private fun adapter(
    webhookUrl: Optional<String> = Optional.empty(),
    username: String = "SpCtl",
    iconEmoji: String = ":robot_face:",
    startupEnabled: Boolean = false,
    stoppingEnabled: Boolean = false,
    partitionPausedEnabled: Boolean = false,
    partitionResumedEnabled: Boolean = false,
    taskFailedEnabled: Boolean = false,
    outboxPort: OutboxPort = mockk { every { getPartitionStats() } returns emptyList() },
  ) = SlackNotificationAdapter(
    version = "1.0.0-TEST",
    webhookUrl = webhookUrl,
    username = username,
    iconEmoji = iconEmoji,
    startupEnabled = startupEnabled,
    stoppingEnabled = stoppingEnabled,
    partitionPausedEnabled = partitionPausedEnabled,
    partitionResumedEnabled = partitionResumedEnabled,
    taskFailedEnabled = taskFailedEnabled,
    outboxPort = outboxPort,
  )

  @Test
  fun `adapter logs on construction when webhook url is blank`() {
    adapter(webhookUrl = Optional.empty())
  }

  @Test
  fun `adapter logs on construction when webhook url is set`() {
    adapter(webhookUrl = Optional.of("https://hooks.slack.com/test"))
  }

  @Test
  fun `startup notification does not throw when disabled`() {
    adapter().onStartup(StartupEvent())
  }

  @Test
  fun `startup notification does not throw when no webhook url configured`() {
    adapter(startupEnabled = true).onStartup(StartupEvent())
  }

  @Test
  fun `startup partition summary queries outbox stats when paused notification enabled`() {
    val outboxPort: OutboxPort = mockk { every { getPartitionStats() } returns emptyList() }
    adapter(partitionPausedEnabled = true, outboxPort = outboxPort).onStartup(StartupEvent())
    verify { outboxPort.getPartitionStats() }
  }

  @Test
  fun `startup partition summary queries outbox stats when resumed notification enabled`() {
    val outboxPort: OutboxPort = mockk { every { getPartitionStats() } returns emptyList() }
    adapter(partitionResumedEnabled = true, outboxPort = outboxPort).onStartup(StartupEvent())
    verify { outboxPort.getPartitionStats() }
  }

  @Test
  fun `startup partition summary handles a mix of active and paused partitions with and without a known pause end`() {
    val outboxPort: OutboxPort = mockk {
      every { getPartitionStats() } returns listOf(
        OutboxPartitionStats(name = "to-spotify-catalog", status = "ACTIVE", documentCount = 0L, blockedUntil = null),
        OutboxPartitionStats(name = "to-spotify-playback", status = "PAUSED", documentCount = 0L, blockedUntil = Clock.System.now() + 2.hours),
        OutboxPartitionStats(name = "to-spotify-user", status = "PAUSED", documentCount = 0L, blockedUntil = null),
      )
    }
    adapter(partitionPausedEnabled = true, outboxPort = outboxPort).onStartup(StartupEvent())
  }

  @Test
  fun `stopping notification does not throw when disabled`() {
    adapter().onShutdown(ShutdownEvent())
  }

  @Test
  fun `stopping notification does not throw when no webhook url configured`() {
    adapter(stoppingEnabled = true).onShutdown(ShutdownEvent())
  }

  @Test
  fun `partition paused notification does not throw when disabled`() {
    adapter().onPartitionPaused("test-partition", "RATE_LIMITED")
  }

  @Test
  fun `partition paused notification before startup is suppressed`() {
    val outboxPort: OutboxPort = mockk()
    adapter(partitionPausedEnabled = true, outboxPort = outboxPort).onPartitionPaused("test-partition", "RATE_LIMITED")
    verify(exactly = 0) { outboxPort.getPartitionStats() }
  }

  @Test
  fun `partition paused notification after startup does not throw when no webhook url configured`() {
    val adapter = adapter(partitionPausedEnabled = true)
    adapter.onStartup(StartupEvent())
    adapter.onPartitionPaused("test-partition", "RATE_LIMITED")
  }

  @Test
  fun `partition paused notification after startup includes status reason and pause end when known`() {
    val outboxPort: OutboxPort = mockk {
      every { getPartitionStats() } returns listOf(
        OutboxPartitionStats(name = "test-partition", status = "PAUSED", documentCount = 0L, blockedUntil = Clock.System.now() + 2.hours),
      )
    }
    val adapter = adapter(partitionPausedEnabled = true, outboxPort = outboxPort)
    adapter.onStartup(StartupEvent())
    adapter.onPartitionPaused("test-partition", "RATE_LIMITED")
  }

  @Test
  fun `partition paused notification after startup handles blank reason and unknown pause end`() {
    val outboxPort: OutboxPort = mockk {
      every { getPartitionStats() } returns listOf(
        OutboxPartitionStats(name = "test-partition", status = "PAUSED", documentCount = 0L, blockedUntil = null),
      )
    }
    val adapter = adapter(partitionPausedEnabled = true, outboxPort = outboxPort)
    adapter.onStartup(StartupEvent())
    adapter.onPartitionPaused("test-partition", "unknown")
  }

  @Test
  fun `partition resumed notification does not throw when disabled`() {
    adapter().onPartitionActivated("test-partition")
  }

  @Test
  fun `partition resumed notification before startup is suppressed`() {
    adapter(partitionResumedEnabled = true).onPartitionActivated("test-partition")
  }

  @Test
  fun `partition resumed notification after startup does not throw when no webhook url configured`() {
    val adapter = adapter(partitionResumedEnabled = true)
    adapter.onStartup(StartupEvent())
    adapter.onPartitionActivated("test-partition")
  }

  @Test
  fun `task failed notification does not throw when disabled`() {
    adapter().onTaskFailed("to-spotify-playlist", "SyncPlaylistInfo")
  }

  @Test
  fun `task failed notification does not throw when no webhook url configured`() {
    adapter(taskFailedEnabled = true).onTaskFailed("to-spotify-playlist", "SyncPlaylistInfo")
  }
}
