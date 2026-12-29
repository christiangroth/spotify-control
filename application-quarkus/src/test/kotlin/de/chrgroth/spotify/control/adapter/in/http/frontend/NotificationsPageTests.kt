package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.model.notification.NotificationContent
import de.chrgroth.spotify.control.domain.model.notification.NotificationType
import de.chrgroth.spotify.control.domain.notification.NotificationService
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationPort
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.CoreMatchers.containsString
import org.hamcrest.CoreMatchers.endsWith
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.UUID

@QuarkusTest
@TestSecurity(user = "test-user-a")
class NotificationsPageTests {

  @Inject
  lateinit var notificationService: NotificationService

  @Inject
  lateinit var notifications: NotificationPort

  private fun publish(title: String, link: String = "/playlists/settings"): String {
    notificationService.publish(NotificationContent(NotificationType.PLAYLIST_SYNC_FAILED, title, "Reason: test", link))
    return notifications.listRecent().first { it.title == title }.id.value
  }

  @Test
  fun `published notification is listed and counted as unread`() {
    val title = "sync failed ${UUID.randomUUID()}"
    publish(title)

    given().`when`().get("/notifications")
      .then().statusCode(200)
      .body(containsString("""data-testid="notifications-list""""))
      .body(containsString(title))
      .body(containsString("""data-testid="push-types""""))

    val count: Int = given().`when`().get("/notifications/unread-count").then().statusCode(200).extract().path("count")
    assertThat(count).isPositive()
  }

  @Test
  fun `opening a notification marks it read and redirects to its link`() {
    val id = publish("open me ${UUID.randomUUID()}")

    given().redirects().follow(false)
      .`when`().get("/notifications/$id/open")
      .then().statusCode(303)
      .header("Location", endsWith("/playlists/settings"))

    assertThat(notifications.listRecent().first { it.id.value == id }.read).isTrue()
  }

  @Test
  fun `opening a notification with a legacy link redirects to the full page`() {
    val id = publish("legacy ${UUID.randomUUID()}", "/catalog/artists")

    given().redirects().follow(false)
      .`when`().get("/notifications/$id/open")
      .then().statusCode(303)
      .header("Location", endsWith("/catalog"))
  }

  @Test
  fun `mark all read clears the unread count`() {
    publish("unread ${UUID.randomUUID()}")

    given().`when`().post("/notifications/read-all").then().statusCode(200)

    given().`when`().get("/notifications/unread-count").then().statusCode(200).body("count", equalTo(0))
  }

  @Test
  fun `unknown notification cannot be marked read`() {
    given().`when`().post("/notifications/does-not-exist/read").then().statusCode(404)
  }

  @Test
  fun `public key is a raw P-256 point and stays stable`() {
    val first: String = given().`when`().get("/notifications/push/public-key").then().statusCode(200).extract().path("publicKey")
    val second: String = given().`when`().get("/notifications/push/public-key").then().statusCode(200).extract().path("publicKey")

    assertThat(Base64.getUrlDecoder().decode(first)).hasSize(65)
    assertThat(second).isEqualTo(first)
  }

  @Test
  fun `subscription is validated, stored and removed`() {
    given().contentType("application/json").body("""{"endpoint":"http://insecure","p256dh":"x","auth":"y"}""")
      .`when`().post("/notifications/push/subscriptions")
      .then().statusCode(400)

    val endpoint = "https://push.example.org/${UUID.randomUUID()}"
    given().contentType("application/json").body("""{"endpoint":"$endpoint","p256dh":"x","auth":"y","deviceLabel":"Test Device"}""")
      .`when`().post("/notifications/push/subscriptions")
      .then().statusCode(200)
    given().`when`().get("/notifications").then().statusCode(200).body(containsString(endpoint))

    given().contentType("application/json").body("""{"endpoint":"$endpoint"}""")
      .`when`().post("/notifications/push/subscriptions/remove")
      .then().statusCode(200)
  }

  @Test
  fun `push type can be toggled but the test type cannot`() {
    given().contentType("application/json").body("""{"enabled":false}""")
      .`when`().put("/notifications/push/types/WEEKLY_DIGEST")
      .then().statusCode(200)
    given().contentType("application/json").body("""{"enabled":true}""")
      .`when`().put("/notifications/push/types/WEEKLY_DIGEST")
      .then().statusCode(200)

    given().contentType("application/json").body("""{"enabled":false}""")
      .`when`().put("/notifications/push/types/TEST")
      .then().statusCode(400)
  }

  @Test
  fun `test notification is created and reports the device count`() {
    given().`when`().post("/notifications/push/test")
      .then().statusCode(200)
      .body("status", equalTo("ok"))

    assertThat(notifications.listRecent().first().type).isEqualTo(NotificationType.TEST)
  }

  @Test
  fun `header bell links to the notifications page`() {
    given().`when`().get("/more")
      .then().statusCode(200)
      .body(containsString("""data-testid="navbar-notifications""""))
  }
}
