package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import arrow.core.Either
import de.chrgroth.spotify.control.adapter.`in`.http.frontend.i18n.NotificationMessages
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.error.NotificationError
import de.chrgroth.spotify.control.domain.model.notification.AppNotification
import de.chrgroth.spotify.control.domain.model.notification.AppNotificationId
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationPort
import de.chrgroth.spotify.control.domain.port.`in`.notification.PushSettingsPort
import de.chrgroth.spotify.control.domain.port.out.infra.ResponseTimingPort
import io.quarkus.qute.TemplateInstance
import io.quarkus.security.Authenticated
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import java.net.URI
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.toJavaInstant

/** Notification inbox and push settings. Only reachable with a cookie session (not with API tokens, see [ApiTokenAccessFilter]). */
@Path("/notifications")
@ApplicationScoped
@Suppress("Unused", "TooManyFunctions")
class NotificationsResource(
  private val notifications: NotificationPort,
  private val pushSettings: PushSettingsPort,
  private val httpResponseMetrics: ResponseTimingPort,
  private val messages: NotificationMessages,
) {

  @GET
  @Authenticated
  @Produces(MediaType.TEXT_HTML)
  fun page(): TemplateInstance = httpResponseMetrics.timed("page.notifications.view") { details ->
    val rows = details.detail("notifications.view.list") { notifications.listRecent().map { it.toRow() } }
    val settings = details.detail("notifications.view.settings") { pushSettings.getSettings() }
    val devices = details.detail("notifications.view.devices") {
      pushSettings.listSubscriptions().sortedBy { it.createdAt }.map { PushDeviceRow(it.endpoint, it.deviceLabel, format(it.createdAt)) }
    }
    val types = NotificationType.entries.filter { it.configurable }.map { PushTypeRow(it.name, typeLabel(it), settings.isPushEnabled(it)) }
    Templates.notifications(rows, types, devices)
  }

  @GET
  @Authenticated
  @Path("/unread-count")
  @Produces(MediaType.APPLICATION_JSON)
  fun unreadCount(): Response = httpResponseMetrics.timed("rest.notifications.unread-count") {
    Response.ok(mapOf("count" to notifications.countUnread())).build()
  }

  /** Target of a tapped notification (inbox row or push): marks it as read and redirects to its link. */
  @GET
  @Authenticated
  @Path("/{id}/open")
  fun open(@PathParam("id") id: String): Response = httpResponseMetrics.timed("page.notifications.open") {
    val notification = notifications.listRecent().firstOrNull { it.id.value == id }
    if (notification != null && !notification.read) notifications.markRead(notification.id)
    val link = notification?.link?.takeIf { it.startsWith("/") }?.let { LEGACY_LINKS[it] ?: it } ?: "/notifications"
    Response.seeOther(URI.create(link)).build()
  }

  @POST
  @Authenticated
  @Path("/{id}/read")
  @Produces(MediaType.APPLICATION_JSON)
  fun markRead(@PathParam("id") id: String): Response = httpResponseMetrics.timed("rest.notifications.mark-read") {
    notifications.markRead(AppNotificationId(id)).toResponse()
  }

  @POST
  @Authenticated
  @Path("/read-all")
  @Produces(MediaType.APPLICATION_JSON)
  fun markAllRead(): Response = httpResponseMetrics.timed("rest.notifications.mark-all-read") {
    notifications.markAllRead()
    ok()
  }

  @GET
  @Authenticated
  @Path("/push/public-key")
  @Produces(MediaType.APPLICATION_JSON)
  fun publicKey(): Response = httpResponseMetrics.timed("rest.notifications.push-public-key") {
    pushSettings.getPublicKey().fold(ifLeft = { errorResponse(it) }, ifRight = { Response.ok(mapOf("publicKey" to it)).build() })
  }

  @POST
  @Authenticated
  @Path("/push/subscriptions")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  fun subscribe(request: SubscribeRequest): Response = httpResponseMetrics.timed("rest.notifications.push-subscribe") {
    pushSettings.subscribe(request.endpoint, request.p256dh, request.auth, request.deviceLabel).toResponse()
  }

  @POST
  @Authenticated
  @Path("/push/subscriptions/remove")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  fun unsubscribe(request: UnsubscribeRequest): Response = httpResponseMetrics.timed("rest.notifications.push-unsubscribe") {
    pushSettings.unsubscribe(request.endpoint)
    ok()
  }

  @PUT
  @Authenticated
  @Path("/push/types/{type}")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  fun setPushEnabled(@PathParam("type") type: String, request: SetPushEnabledRequest): Response = httpResponseMetrics.timed("rest.notifications.push-type") {
    val notificationType = NotificationType.entries.firstOrNull { it.name == type } ?: return@timed errorResponse(NotificationError.NOT_CONFIGURABLE)
    pushSettings.setPushEnabled(notificationType, request.enabled).toResponse()
  }

  @POST
  @Authenticated
  @Path("/push/test")
  @Produces(MediaType.APPLICATION_JSON)
  fun sendTest(): Response = httpResponseMetrics.timed("rest.notifications.push-test") {
    val result = pushSettings.sendTest()
    val message = if (result.devices == 0) messages.notificationsPushTestNoDevices() else messages.notificationsPushTestResult(result.delivered, result.devices)
    Response.ok(mapOf("status" to "ok", "devices" to result.devices, "delivered" to result.delivered, "message" to message)).build()
  }

  private fun typeLabel(type: NotificationType): String = when (type) {
    NotificationType.PLAYLIST_CHECK_VIOLATIONS_CHANGED -> messages.notificationsTypePlaylistCheckViolationsChanged()
    NotificationType.PLAYLIST_CHECK_PASSED -> messages.notificationsTypePlaylistCheckPassed()
    NotificationType.PLAYLIST_SYNC_FAILED -> messages.notificationsTypePlaylistSyncFailed()
    NotificationType.SPOTIFY_LOGIN_INVALID -> messages.notificationsTypeSpotifyLoginInvalid()
    NotificationType.WEEKLY_DIGEST -> messages.notificationsTypeWeeklyDigest()
    NotificationType.ARTIST_DISCOGRAPHY_GAP_DETECTED -> messages.notificationsTypeArtistDiscographyGapDetected()
    NotificationType.OUTBOX_PARTITION_PAUSED -> messages.notificationsTypeOutboxPartitionPaused()
    NotificationType.OUTBOX_PARTITION_RESUMED -> messages.notificationsTypeOutboxPartitionResumed()
    NotificationType.OUTBOX_TASK_FAILED -> messages.notificationsTypeOutboxTaskFailed()
    NotificationType.TEST -> messages.notificationsTypeTest()
  }

  private fun AppNotification.toRow() = NotificationRow(
    id = id.value,
    title = title,
    body = body,
    icon = icon(type),
    createdAt = format(createdAt),
    read = read,
  )

  private fun icon(type: NotificationType): String = when (type) {
    NotificationType.PLAYLIST_CHECK_VIOLATIONS_CHANGED -> "bi-exclamation-triangle"
    NotificationType.PLAYLIST_CHECK_PASSED -> "bi-check-circle"
    NotificationType.PLAYLIST_SYNC_FAILED -> "bi-arrow-repeat"
    NotificationType.SPOTIFY_LOGIN_INVALID -> "bi-person-x"
    NotificationType.WEEKLY_DIGEST -> "bi-music-note-list"
    NotificationType.ARTIST_DISCOGRAPHY_GAP_DETECTED -> "bi-disc"
    NotificationType.OUTBOX_PARTITION_PAUSED -> "bi-pause-circle"
    NotificationType.OUTBOX_PARTITION_RESUMED -> "bi-play-circle"
    NotificationType.OUTBOX_TASK_FAILED -> "bi-x-octagon"
    NotificationType.TEST -> "bi-bell"
  }

  private fun Either<DomainError, Unit>.toResponse(): Response = fold(ifLeft = { errorResponse(it) }, ifRight = { ok() })

  private fun ok(): Response = Response.ok(mapOf("status" to "ok")).build()

  private fun errorResponse(error: DomainError): Response = when (error) {
    NotificationError.NOTIFICATION_NOT_FOUND -> Response.status(Response.Status.NOT_FOUND).entity(mapOf("error" to messages.notificationsNotFoundError())).build()
    NotificationError.INVALID_SUBSCRIPTION -> badRequest(messages.notificationsPushInvalidSubscriptionError())
    NotificationError.NOT_CONFIGURABLE -> badRequest(messages.notificationsPushNotConfigurableError())
    NotificationError.VAPID_KEYS_UNAVAILABLE -> Response.serverError().entity(mapOf("error" to messages.notificationsPushKeysUnavailableError())).build()
    else -> Response.serverError().entity(mapOf("error" to error.code)).build()
  }

  private fun badRequest(message: String): Response = Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to message)).build()

  data class SubscribeRequest(val endpoint: String = "", val p256dh: String = "", val auth: String = "", val deviceLabel: String = "")
  data class UnsubscribeRequest(val endpoint: String = "")
  data class SetPushEnabledRequest(val enabled: Boolean = false)

  data class NotificationRow(val id: String, val title: String, val body: String, val icon: String, val createdAt: String, val read: Boolean)
  data class PushTypeRow(val name: String, val label: String, val enabled: Boolean)
  data class PushDeviceRow(val endpoint: String, val label: String, val createdAt: String)

  companion object {
    // Links stored by older versions pointed to an HTML fragment or a missing page; redirect them to the full pages.
    private val LEGACY_LINKS = mapOf("/catalog/artists" to "/catalog", "/playlists" to "/playlists/settings")

    private val DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    private fun format(instant: kotlin.time.Instant): String = DATE_TIME_FORMATTER.format(instant.toJavaInstant())
  }
}
