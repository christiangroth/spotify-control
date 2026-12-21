package de.chrgroth.spotify.control.domain.port.out.notification

import de.chrgroth.spotify.control.domain.model.notification.PushDeliveryResult
import de.chrgroth.spotify.control.domain.model.notification.PushMessage
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.model.notification.VapidKeys

interface WebPushPort {
  fun generateVapidKeys(): VapidKeys
  fun send(subscription: PushSubscription, message: PushMessage, keys: VapidKeys): PushDeliveryResult
}
