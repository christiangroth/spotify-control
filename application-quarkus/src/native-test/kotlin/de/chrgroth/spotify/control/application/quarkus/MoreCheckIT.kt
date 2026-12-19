package de.chrgroth.spotify.control.application.quarkus

import io.quarkus.test.junit.QuarkusIntegrationTest
import io.restassured.RestAssured.given
import org.hamcrest.CoreMatchers.containsString
import org.junit.jupiter.api.Test

// Renders the real /more page against the packaged artifact, exercising the maintenance section that replaced the
// Playback page (checked template with computed globals in the shell).
@QuarkusIntegrationTest
class MoreCheckIT {

  @Test
  fun `more page renders successfully for a fresh user`() {
    given()
      .cookie("spotify-session", SessionCookieForge.forgeSessionCookie("it-test-playback-user"))
      .`when`()
      .get("/more")
      .then()
      .statusCode(200)
      .contentType(containsString("text/html"))
      .body(containsString("""id="rebuild-playback-btn""""))
  }
}
