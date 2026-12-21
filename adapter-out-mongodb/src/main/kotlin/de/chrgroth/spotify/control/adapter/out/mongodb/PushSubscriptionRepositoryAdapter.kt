package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.port.out.notification.PushSubscriptionRepositoryPort
import jakarta.enterprise.context.ApplicationScoped
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

@ApplicationScoped
class PushSubscriptionRepositoryAdapter(
  private val pushSubscriptionDocumentRepository: PushSubscriptionDocumentRepository,
  private val mongoQueryMetrics: MongoQueryMetrics,
) : PushSubscriptionRepositoryPort {

  override fun findAll(): List<PushSubscription> =
    mongoQueryMetrics.timed("app_push_subscription.find-all") {
      pushSubscriptionDocumentRepository.listAll().map { it.toDomain() }
    }

  override fun upsert(subscription: PushSubscription) {
    mongoQueryMetrics.timed("app_push_subscription.upsert") {
      pushSubscriptionDocumentRepository.persistOrUpdate(subscription.toDocument())
    }
  }

  override fun delete(endpoint: String) {
    mongoQueryMetrics.timed("app_push_subscription.delete") {
      pushSubscriptionDocumentRepository.deleteById(endpoint)
    }
  }

  private fun PushSubscription.toDocument() = PushSubscriptionDocument().also {
    it.endpoint = endpoint
    it.p256dh = p256dh
    it.auth = auth
    it.deviceLabel = deviceLabel
    it.createdAt = createdAt.toJavaInstant()
  }

  private fun PushSubscriptionDocument.toDomain() = PushSubscription(
    endpoint = endpoint,
    p256dh = p256dh,
    auth = auth,
    deviceLabel = deviceLabel,
    createdAt = createdAt.toKotlinInstant(),
  )
}
