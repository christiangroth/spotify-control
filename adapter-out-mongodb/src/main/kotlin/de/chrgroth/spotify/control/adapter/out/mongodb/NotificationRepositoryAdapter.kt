package de.chrgroth.spotify.control.adapter.out.mongodb

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.Updates
import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationRepositoryPort
import jakarta.enterprise.context.ApplicationScoped
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

@ApplicationScoped
class NotificationRepositoryAdapter(
  private val notificationDocumentRepository: NotificationDocumentRepository,
  private val mongoQueryMetrics: MongoQueryMetrics,
) : NotificationRepositoryPort {

  override fun insert(notification: AppNotification) {
    mongoQueryMetrics.timed("app_notification.insert") {
      notificationDocumentRepository.persist(notification.toDocument())
    }
  }

  override fun findRecent(limit: Int): List<AppNotification> =
    mongoQueryMetrics.timed("app_notification.find-recent") {
      notificationDocumentRepository.mongoCollection()
        .find()
        .sort(Sorts.descending(CREATED_AT_FIELD))
        .limit(limit)
        .mapNotNull { it.toDomain() }
    }

  override fun countUnread(): Long =
    mongoQueryMetrics.timed("app_notification.count-unread") {
      notificationDocumentRepository.mongoCollection().countDocuments(Filters.eq(READ_FIELD, false))
    }

  override fun markRead(id: AppNotificationId): Boolean =
    mongoQueryMetrics.timed("app_notification.mark-read") {
      notificationDocumentRepository.mongoCollection()
        .updateOne(Filters.eq(ID_FIELD, id.value), Updates.set(READ_FIELD, true))
        .matchedCount > 0
    }

  override fun markAllRead() {
    mongoQueryMetrics.timed("app_notification.mark-all-read") {
      notificationDocumentRepository.mongoCollection().updateMany(Filters.eq(READ_FIELD, false), Updates.set(READ_FIELD, true))
    }
  }

  override fun deleteCreatedBefore(threshold: Instant, readOnly: Boolean): Long =
    mongoQueryMetrics.timed("app_notification.delete-created-before") {
      val olderThan = Filters.lt(CREATED_AT_FIELD, threshold.toJavaInstant())
      notificationDocumentRepository.mongoCollection()
        .deleteMany(if (readOnly) Filters.and(olderThan, Filters.eq(READ_FIELD, true)) else olderThan)
        .deletedCount
    }

  private fun AppNotification.toDocument() = NotificationDocument().also {
    it.id = id.value
    it.type = type.name
    it.title = title
    it.body = body
    it.link = link
    it.createdAt = createdAt.toJavaInstant()
    it.read = read
  }

  // notifications of a removed type are skipped instead of failing the whole list
  private fun NotificationDocument.toDomain(): AppNotification? {
    val notificationType = NotificationType.entries.firstOrNull { it.name == type } ?: return null
    return AppNotification(
      id = AppNotificationId(id),
      type = notificationType,
      title = title,
      body = body,
      link = link,
      createdAt = createdAt.toKotlinInstant(),
      read = read,
    )
  }

  companion object {
    internal const val ID_FIELD = "_id"
    internal const val READ_FIELD = "read"
    internal const val CREATED_AT_FIELD = "createdAt"
  }
}
