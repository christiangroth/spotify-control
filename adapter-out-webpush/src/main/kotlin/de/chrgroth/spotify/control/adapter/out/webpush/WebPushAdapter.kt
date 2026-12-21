package de.chrgroth.spotify.control.adapter.out.webpush

import de.chrgroth.spotify.control.domain.model.notification.PushDeliveryResult
import de.chrgroth.spotify.control.domain.model.notification.PushMessage
import de.chrgroth.spotify.control.domain.model.notification.PushSubscription
import de.chrgroth.spotify.control.domain.model.notification.VapidKeys
import de.chrgroth.spotify.control.domain.port.out.notification.WebPushPort
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.time.Duration
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** Delivers encrypted Web Push messages to the push service endpoint of each subscribed browser. */
@ApplicationScoped
@Suppress("Unused", "TooGenericExceptionCaught")
class WebPushAdapter(
  @param:ConfigProperty(name = "app.webpush.subject")
  private val configuredSubject: String,
) : WebPushPort {

  private val subject: String = vapidSubject(configuredSubject)

  override fun generateVapidKeys(): VapidKeys {
    val keyPair = WebPushCrypto.generateKeyPair()
    return VapidKeys(
      publicKey = WebPushCrypto.base64Url(WebPushCrypto.encodePublicKey(keyPair.public as ECPublicKey)),
      privateKey = WebPushCrypto.base64Url(WebPushCrypto.encodePrivateKey(keyPair.private as ECPrivateKey)),
    )
  }

  override fun send(subscription: PushSubscription, message: PushMessage, keys: VapidKeys): PushDeliveryResult = try {
    val endpoint = URI.create(subscription.endpoint)
    val body = WebPushCrypto.encrypt(
      payload = payload(message).toByteArray(),
      uaPublic = WebPushCrypto.decodeBase64(subscription.p256dh),
      authSecret = WebPushCrypto.decodeBase64(subscription.auth),
    )
    val authorization = WebPushCrypto.vapidAuthorization(
      audience = "${endpoint.scheme}://${endpoint.authority}",
      subject = subject,
      publicKey = WebPushCrypto.decodeBase64(keys.publicKey),
      privateKey = WebPushCrypto.decodeBase64(keys.privateKey),
      expiresAtEpochSeconds = (Clock.System.now() + TOKEN_VALIDITY).epochSeconds,
    )
    val request = HttpRequest.newBuilder(endpoint)
      .timeout(REQUEST_TIMEOUT)
      .header("Authorization", authorization)
      .header("Content-Encoding", "aes128gcm")
      .header("Content-Type", "application/octet-stream")
      .header("TTL", TIME_TO_LIVE_SECONDS.toString())
      .header("Urgency", "normal")
      .POST(HttpRequest.BodyPublishers.ofByteArray(body))
      .build()
    val response = httpClient.value.send(request, HttpResponse.BodyHandlers.ofString())
    when (response.statusCode()) {
      in HTTP_SUCCESS -> PushDeliveryResult.DELIVERED
      HTTP_NOT_FOUND, HTTP_GONE -> PushDeliveryResult.SUBSCRIPTION_GONE
      else -> {
        logger.warn { "Push to device '${subscription.deviceLabel}' failed with status ${response.statusCode()}: ${response.body().take(MAX_LOGGED_BODY)}" }
        PushDeliveryResult.FAILED
      }
    }
  } catch (e: Exception) {
    logger.error(e) { "Failed to send push notification to device '${subscription.deviceLabel}'" }
    PushDeliveryResult.FAILED
  }

  companion object : KLogging() {
    private val HTTP_SUCCESS = 200..299
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val TIME_TO_LIVE_SECONDS = 24 * 60 * 60
    private const val MAX_LOGGED_BODY = 300
    private val TOKEN_VALIDITY = 12.hours
    private val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(10)

    // lazy so the JDK HttpClient (initialize-at-run-time in native-image) is not instantiated during build-time class init
    private val httpClient: Lazy<HttpClient> = lazy { HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build() }

    internal fun payload(message: PushMessage): String = with(WebPushCrypto) {
      """{"id":${jsonString(message.notificationId)},"title":${jsonString(message.title)},"body":${jsonString(message.body)},"link":${jsonString(message.link)},""" +
        """"tag":${jsonString(message.tag)},"unreadCount":${message.unreadCount}}"""
    }

    /** Push services require `mailto:` or an `https:` URL; an https URL (e.g. the OAuth redirect URI) is reduced to its origin. */
    internal fun vapidSubject(configured: String): String {
      if (configured.startsWith("mailto:")) return configured
      val uri = URI.create(configured.trim())
      return "${uri.scheme}://${uri.authority}"
    }
  }
}
