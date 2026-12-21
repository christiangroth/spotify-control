package de.chrgroth.spotify.control.domain.notification

import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPartitionObserver
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxTaskFailedObserver
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.toJavaInstant

/** Turns outbox infrastructure events (paused / resumed partitions, permanently failed tasks) into user notifications. */
@ApplicationScoped
@Suppress("Unused")
class OutboxNotificationAdapter(
  private val notifications: NotificationService,
  private val outboxPort: OutboxPort,
) : OutboxPartitionObserver, OutboxTaskFailedObserver {

  // the outbox library re-announces every partition's recovered state via onPartitionPaused/onPartitionActivated during
  // application boot; those are suppressed until startup has completed, so a restart doesn't cause one notification per partition
  private val startupCompleted = AtomicBoolean(false)

  @Suppress("UnusedParameter")
  fun onStartup(@Observes event: StartupEvent) {
    startupCompleted.set(true)
  }

  override fun onPartitionPaused(partitionKey: String, reason: String) {
    if (!startupCompleted.get()) return
    val until = outboxPort.getPartitionStats().firstOrNull { it.name == partitionKey }?.blockedUntil
    val untilText = until?.let { ", paused until ${TIME_FORMATTER.format(it.toJavaInstant())}" } ?: ""
    notifications.publish(
      NotificationContent(NotificationType.OUTBOX_PARTITION_PAUSED, "Outbox partition paused", "$partitionKey (reason: $reason)$untilText", OUTBOX_LINK),
      tag = partitionTag(partitionKey),
    )
  }

  override fun onPartitionActivated(partitionKey: String) {
    if (!startupCompleted.get()) return
    notifications.publish(
      NotificationContent(NotificationType.OUTBOX_PARTITION_RESUMED, "Outbox partition resumed", partitionKey, OUTBOX_LINK),
      tag = partitionTag(partitionKey),
    )
  }

  override fun onTaskFailed(partitionKey: String, eventType: String) {
    notifications.publish(
      NotificationContent(
        NotificationType.OUTBOX_TASK_FAILED,
        "Outbox task failed",
        "'$eventType' in partition $partitionKey failed permanently (all retries exhausted).",
        OUTBOX_LINK,
      ),
    )
  }

  // paused and resumed of the same partition replace each other on the device
  private fun partitionTag(partitionKey: String) = "outbox-partition-$partitionKey"

  companion object {
    private const val OUTBOX_LINK = "/outbox-viewer"
    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
  }
}
