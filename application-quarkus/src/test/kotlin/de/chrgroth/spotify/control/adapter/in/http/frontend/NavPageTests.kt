package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import org.hamcrest.CoreMatchers.containsString
import org.hamcrest.CoreMatchers.not
import org.junit.jupiter.api.Test

@QuarkusTest
@TestSecurity(user = "test-user-a")
class NavPageTests {

  @Test
  fun `dashboard page displays the bottom tab bar with five tabs`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="tab-bar""""))
      .body(containsString("""data-testid="tab-home""""))
      .body(containsString("""data-testid="tab-stats""""))
      .body(containsString("""data-testid="tab-playlists""""))
      .body(containsString("""data-testid="tab-artists""""))
      .body(containsString("""data-testid="tab-more""""))
      .body(containsString("""href="/dashboard""""))
      .body(containsString("""href="/stats""""))
      .body(containsString("""href="/playlists/settings""""))
      .body(containsString("""href="/following""""))
      .body(containsString("""href="/more""""))
  }

  @Test
  fun `tab bar is shown on the config page`() {
    given()
      .`when`()
      .get("/config")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="tab-bar""""))
  }

  @Test
  fun `tab bar is shown on the health page`() {
    given()
      .`when`()
      .get("/health")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="tab-bar""""))
  }

  @Test
  fun `tab bar is shown on the release notes page`() {
    given()
      .`when`()
      .get("/docs/releasenotes/RELEASENOTES.md")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="tab-bar""""))
  }

  @Test
  fun `tab bar highlights the active tab via client-side pathname matching`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString(""".app-tabbar a[data-tab]"""))
  }

  @Test
  fun `header and tab bar are opaque with overscroll cover`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("viewport-fit=cover"))
      .body(containsString("overscroll-behavior-y: none"))
      .body(containsString("box-shadow: 0 -100px 0 100px var(--color-bg-page)"))
      .body(containsString("env(safe-area-inset-bottom)"))
  }

  @Test
  fun `old playback page redirects to the playback history`() {
    given()
      .redirects().follow(false)
      .`when`()
      .get("/playback")
      .then()
      .statusCode(303)
  }

  @Test
  fun `more page lists technical links and maintenance actions`() {
    given()
      .`when`()
      .get("/more")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="health-link""""))
      .body(containsString("""data-testid="outbox-viewer-link""""))
      .body(containsString("""data-testid="config-link""""))
      .body(containsString("""data-testid="logout-link""""))
      .body(containsString("""data-testid="language-toggle-button""""))
      .body(containsString("wipe-catalog-modal"))
  }
}

@QuarkusTest
class NavPageUnauthenticatedTests {

  @Test
  fun `login page does not display the tab bar`() {
    given()
      .`when`()
      .get("/")
      .then()
      .statusCode(200)
      .body(not(containsString("""data-testid="tab-bar"""")))
  }
}
