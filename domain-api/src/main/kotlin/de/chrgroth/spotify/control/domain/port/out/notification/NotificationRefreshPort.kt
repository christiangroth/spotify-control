package de.chrgroth.spotify.control.domain.port.out.notification

/** Tells open browser tabs that the notification menu changed (new or read notifications). */
interface NotificationRefreshPort {
  fun notifyNotificationsChanged()
}
