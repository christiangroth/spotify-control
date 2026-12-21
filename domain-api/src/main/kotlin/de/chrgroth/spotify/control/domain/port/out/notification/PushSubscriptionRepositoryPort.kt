package de.chrgroth.spotify.control.domain.port.out.notification

import de.chrgroth.spotify.control.domain.model.notification.PushSubscription

interface PushSubscriptionRepositoryPort {
  fun findAll(): List<PushSubscription>

  /** Inserts or replaces the subscription with the same endpoint. */
  fun upsert(subscription: PushSubscription)
  fun delete(endpoint: String)
}
