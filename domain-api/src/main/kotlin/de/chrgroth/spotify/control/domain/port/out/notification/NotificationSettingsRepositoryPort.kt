package de.chrgroth.spotify.control.domain.port.out.notification

import de.chrgroth.spotify.control.domain.model.notification.NotificationSettings
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.model.notification.StoredVapidKeys

interface NotificationSettingsRepositoryPort {
  fun load(): NotificationSettings
  fun setPushEnabled(type: NotificationType, enabled: Boolean)

  /** Stored VAPID key pair; the private key is encrypted. */
  fun loadVapidKeys(): StoredVapidKeys?
  fun saveVapidKeys(keys: StoredVapidKeys)
}
