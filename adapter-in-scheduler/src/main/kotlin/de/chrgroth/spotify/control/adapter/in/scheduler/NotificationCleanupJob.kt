package de.chrgroth.spotify.control.adapter.`in`.scheduler

import de.chrgroth.quarkus.starters.domain.ScheduledSkipPredicate
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationCleanupPort
import io.micrometer.core.annotation.Timed
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped

@ApplicationScoped
@Suppress("Unused")
class NotificationCleanupJob(
  private val cleanup: NotificationCleanupPort,
) {

  @Timed(value = "scheduler.job", extraTags = ["invoker", "NotificationCleanupJob"])
  @Scheduled(cron = "0 30 3 * * ?", skipExecutionIf = ScheduledSkipPredicate::class)
  fun run() {
    cleanup.deleteExpired()
  }
}
