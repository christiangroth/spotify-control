package de.chrgroth.spotify.control.adapter.out.mongodb

import com.mongodb.client.model.Filters
import com.mongodb.client.model.UpdateOptions
import com.mongodb.client.model.Updates
import de.chrgroth.spotify.control.domain.model.notification.NotificationSettings
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.StoredVapidKeys
import de.chrgroth.spotify.control.domain.port.out.notification.NotificationSettingsRepositoryPort
import jakarta.enterprise.context.ApplicationScoped

@ApplicationScoped
class NotificationSettingsRepositoryAdapter(
  private val notificationSettingsDocumentRepository: NotificationSettingsDocumentRepository,
  private val mongoQueryMetrics: MongoQueryMetrics,
) : NotificationSettingsRepositoryPort {

  override fun load(): NotificationSettings =
    mongoQueryMetrics.timed("app_notification_settings.load") {
      val stored = find()?.pushEnabled.orEmpty()
      NotificationSettings(
        pushEnabled = stored.mapNotNull { (name, enabled) -> NotificationType.entries.firstOrNull { it.name == name }?.let { it to enabled } }.toMap(),
      )
    }

  override fun setPushEnabled(type: NotificationType, enabled: Boolean) {
    mongoQueryMetrics.timed("app_notification_settings.set-push-enabled") {
      update(Updates.set("$PUSH_ENABLED_FIELD.${type.name}", enabled))
    }
  }

  override fun loadVapidKeys(): StoredVapidKeys? =
    mongoQueryMetrics.timed("app_notification_settings.load-vapid-keys") {
      find()?.let { document ->
        val publicKey = document.vapidPublicKey
        val privateKey = document.vapidEncryptedPrivateKey
        if (publicKey != null && privateKey != null) StoredVapidKeys(publicKey, privateKey) else null
      }
    }

  override fun saveVapidKeys(keys: StoredVapidKeys) {
    mongoQueryMetrics.timed("app_notification_settings.save-vapid-keys") {
      update(Updates.combine(Updates.set(VAPID_PUBLIC_KEY_FIELD, keys.publicKey), Updates.set(VAPID_PRIVATE_KEY_FIELD, keys.encryptedPrivateKey)))
    }
  }

  private fun find(): NotificationSettingsDocument? = notificationSettingsDocumentRepository.findById(NotificationSettingsDocument.SINGLETON_ID)

  private fun update(update: org.bson.conversions.Bson) {
    notificationSettingsDocumentRepository.mongoCollection()
      .updateOne(Filters.eq(ID_FIELD, NotificationSettingsDocument.SINGLETON_ID), update, UpdateOptions().upsert(true))
  }

  companion object {
    private const val ID_FIELD = "_id"
    private const val PUSH_ENABLED_FIELD = "pushEnabled"
    private const val VAPID_PUBLIC_KEY_FIELD = "vapidPublicKey"
    private const val VAPID_PRIVATE_KEY_FIELD = "vapidEncryptedPrivateKey"
  }
}
