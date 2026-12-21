package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import org.hamcrest.CoreMatchers.containsString
import org.junit.jupiter.api.Test

@QuarkusTest
class AppIconTests {

  @Test
  fun `apple touch icon is publicly available as png without authentication`() {
    given()
      .`when`()
      .get("/apple-touch-icon.png")
      .then()
      .statusCode(200)
      .contentType(containsString("image/png"))
  }

  @Test
  fun `web app manifest and android icons are publicly available without authentication`() {
    given()
      .`when`()
      .get("/manifest.json")
      .then()
      .statusCode(200)
      .contentType(containsString("json"))
    listOf("/icon-192.png", "/icon-512.png").forEach { icon ->
      given()
        .`when`()
        .get(icon)
        .then()
        .statusCode(200)
        .contentType(containsString("image/png"))
    }
  }

  @Test
  fun `service worker is publicly available as javascript without authentication`() {
    listOf("/sw.js", "/sw-register.js").forEach { script ->
      given()
        .`when`()
        .get(script)
        .then()
        .statusCode(200)
        .contentType(containsString("javascript"))
    }
  }
}
