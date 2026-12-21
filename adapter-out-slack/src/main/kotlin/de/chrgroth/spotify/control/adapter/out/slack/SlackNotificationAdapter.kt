package de.chrgroth.spotify.control.adapter.out.slack

import io.quarkus.runtime.ShutdownEvent
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Optional

/**
 * Sends system notifications to a configured Slack webhook.
 *
 * Only **system lifecycle notifications** (startup / shutdown) are sent to Slack. Notification toggles are
 * configured via application properties; the webhook URL is set via the `SLACK_WEBHOOK_URL` environment variable in
 * production. User-facing notifications go to the in-app notification menu and Web Push instead.
 */
@ApplicationScoped
@Suppress("Unused", "TooGenericExceptionCaught")
class SlackNotificationAdapter(
  @param:ConfigProperty(name = "quarkus.application.version")
  private val version: String,
  @param:ConfigProperty(name = "app.slack.webhook-url")
  private val webhookUrl: Optional<String>,
  @param:ConfigProperty(name = "app.slack.username")
  private val username: String,
  @param:ConfigProperty(name = "app.slack.icon-emoji")
  private val iconEmoji: String,
  @param:ConfigProperty(name = "app.slack.system-notifications.startup")
  private val startupEnabled: Boolean,
  @param:ConfigProperty(name = "app.slack.system-notifications.stopping")
  private val stoppingEnabled: Boolean,
) {

  private val enabled: Boolean = webhookUrl.orElse("").isNotBlank()

  init {
    if (enabled) {
      logger.info { "Slack notifications enabled (webhook URL configured)" }
    } else {
      logger.warn { "Slack notifications disabled (no webhook URL configured)" }
    }
  }

  @Suppress("UnusedParameter")
  fun onStartup(@Observes event: StartupEvent) {
    if (startupEnabled) send("SpCtl $version started")
  }

  @Suppress("UnusedParameter")
  fun onShutdown(@Observes event: ShutdownEvent) {
    if (stoppingEnabled) send("SpCtl $version about to stop")
  }

  private fun send(text: String) {
    if (!enabled) return
    try {
      val body = buildString {
        append("""{"text": ${toJsonString(text)}""")
        if (username.isNotBlank()) append(""", "username": ${toJsonString(username)}""")
        if (iconEmoji.isNotBlank()) append(""", "icon_emoji": ${toJsonString(iconEmoji)}""")
        append("}")
      }
      val request = HttpRequest.newBuilder()
        .uri(URI.create(webhookUrl.get()))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build()
      val response = httpClient.value.send(request, HttpResponse.BodyHandlers.ofString())
      if (response.statusCode() != HTTP_OK) {
        logger.warn { "Slack notification failed with status ${response.statusCode()}: ${response.body()}" }
      } else {
        logger.info { "Slack notification sent: $text" }
      }
    } catch (e: Exception) {
      logger.error(e) { "Failed to send Slack notification: $text" }
    }
  }

  private fun toJsonString(value: String): String = buildString {
    append('"')
    for (char in value) {
      when (char) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> append(char)
      }
    }
    append('"')
  }

  companion object : KLogging() {
    private const val HTTP_OK = 200
    // lazy so the JDK HttpClient (initialize-at-run-time in native-image) is not instantiated during Quarkus's build-time
    // class initialization of this companion object, which would otherwise embed it in the native-image heap and fail the build
    private val httpClient: Lazy<HttpClient> = lazy { HttpClient.newHttpClient() }
  }
}
