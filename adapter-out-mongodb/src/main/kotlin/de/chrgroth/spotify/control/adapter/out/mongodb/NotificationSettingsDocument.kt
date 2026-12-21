package de.chrgroth.spotify.control.adapter.out.mongodb

import io.quarkus.mongodb.panache.common.MongoEntity
import org.bson.codecs.pojo.annotations.BsonId

/** Single document holding the push settings per notification type and the VAPID key pair. */
@MongoEntity(collection = "app_notification_settings")
class NotificationSettingsDocument {

  @BsonId
  var id: String = SINGLETON_ID
  var pushEnabled: MutableMap<String, Boolean> = mutableMapOf()
  var vapidPublicKey: String? = null
  var vapidEncryptedPrivateKey: String? = null

  companion object {
    const val SINGLETON_ID = "settings"
  }
}
