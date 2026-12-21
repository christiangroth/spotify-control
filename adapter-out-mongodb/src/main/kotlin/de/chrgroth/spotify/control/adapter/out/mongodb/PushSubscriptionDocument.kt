package de.chrgroth.spotify.control.adapter.out.mongodb

import io.quarkus.mongodb.panache.common.MongoEntity
import org.bson.codecs.pojo.annotations.BsonId
import java.time.Instant

@MongoEntity(collection = "app_push_subscription")
class PushSubscriptionDocument {

  /** The push service endpoint URL, unique per browser installation. */
  @BsonId
  lateinit var endpoint: String
  lateinit var p256dh: String
  lateinit var auth: String
  lateinit var deviceLabel: String
  lateinit var createdAt: Instant
}
