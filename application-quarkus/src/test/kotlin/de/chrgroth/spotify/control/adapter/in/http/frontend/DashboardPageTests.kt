package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.model.user.User
import de.chrgroth.spotify.control.domain.model.user.UserId
import de.chrgroth.spotify.control.domain.port.`in`.infra.DashboardPort
import de.chrgroth.spotify.control.domain.port.out.user.UserRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import org.hamcrest.CoreMatchers.containsString
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@QuarkusTest
@TestSecurity(user = "test-user-a")
class DashboardPageTests {

  @Inject
  lateinit var userRepository: UserRepositoryPort

  @Inject
  lateinit var dashboardPort: DashboardPort

  @BeforeEach
  fun seedUser() {
    val now = Clock.System.now()
    userRepository.upsert(
      User(
        spotifyUserId = UserId("test-user-a"),
        displayName = "Test User",
        encryptedAccessToken = "encrypted-access",
        encryptedRefreshToken = "encrypted-refresh",
        tokenExpiresAt = now + 1.hours,
        lastLoginAt = now,
      ),
    )
    // populates the precomputed app_dashboard_view read model (ADR-0014) so /dashboard renders the
    // full 30-day histogram instead of the empty bootstrap state
    dashboardPort.rebuildDashboardView()
  }

  @Test
  fun `dashboard page is available and displays logout link and personalized welcome message`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .contentType(containsString("text/html"))
      .body(containsString("""data-testid="welcome-message""""))
      .body(containsString("Hej "))
  }

  @Test
  fun `dashboard page displays github link on more page`() {
    given()
      .`when`()
      .get("/more")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="github-link""""))
      .body(containsString("https://github.com/christiangroth/spotify-control"))
      .body(containsString("Code"))
  }

  @Test
  fun `dashboard page displays spotify api link on more page`() {
    given()
      .`when`()
      .get("/more")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="spotify-api-link""""))
      .body(containsString("https://developer.spotify.com/documentation/web-api"))
      .body(containsString("API"))
  }

  @Test
  fun `dashboard page displays to-do cards and weekly KPIs`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="todo-cards""""))
      .body(containsString("""data-testid="todo-checks""""))
      .body(containsString("""data-testid="todo-challengers""""))
      .body(containsString("""data-testid="todo-follow-suggestions""""))
      .body(containsString("""data-testid="todo-undecided-artists""""))
      .body(containsString("""data-testid="week-kpis""""))
  }

  @Test
  fun `dashboard page displays stats section`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("""data-testid="histogram""""))
      .body(containsString("/stats?date="))
  }

  @Test
  fun `dashboard page contains sse connection setup with reconnect interval`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("sse-utils.js"))
      .body(containsString("connectSse"))
      .body(containsString("/dashboard/events"))
  }

  @Test
  fun `dashboard page uses specific sse events with patch updates instead of full reload`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("refresh-playback-data"))
      .body(containsString("patchUpdate"))
  }

  @Test
  fun `dashboard page displays recently played section`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("Recently Played"))
      .body(containsString("""id="snippet-recently-played""""))
  }

  @Test
  fun `dashboard snippet endpoint for recently played is available`() {
    given()
      .`when`()
      .get("/dashboard/snippets/recently-played")
      .then()
      .statusCode(200)
      .contentType(containsString("text/html"))
      .body(containsString("Recently Played"))
  }

  @Test
  fun `dashboard page contains navbar health indicator icons`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("""id="navbar-health-indicators""""))
      .body(containsString("""data-testid="navbar-outbox-icon""""))
      .body(containsString("""data-testid="navbar-playback-icon""""))
  }

  @Test
  fun `dashboard page contains navbar health indicators sse connection`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("updateNavbarOutboxStatus"))
      .body(containsString("updateNavbarPlaybackStatus"))
      .body(containsString("/health/snippets/navbar-outbox-status"))
      .body(containsString("/health/snippets/navbar-playback-status"))
      .body(containsString("navbar-outbox-popup"))
  }

  @Test
  fun `dashboard page navbar sse connection to health events refreshes widgets on open`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("connectSse('/health/events'"))
      .body(containsString("refresh-outbox-partitions"))
      .body(containsString("refresh-playback-state"))
  }

  @Test
  fun `dashboard page navbar popup shows blocked countdown for paused outbox partitions`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("updateNavbarOutboxPopupCountdown"))
      .body(containsString("startNavbarOutboxPopupCountdown"))
      .body(containsString("outboxPopupCountdownInterval"))
      .body(containsString("data-blocked-until"))
      .body(containsString("outbox-blocked-until"))
  }

  @Test
  fun `dashboard page navbar popup resume partition button is functional`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("resumeOutboxPartition"))
      .body(containsString("window.resumeOutboxPartition"))
  }
}
