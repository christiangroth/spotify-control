package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.model.playback.aggregation.AggregationPeriodType
import de.chrgroth.spotify.control.domain.model.playback.aggregation.AggregationRankEntry
import de.chrgroth.spotify.control.domain.model.playback.aggregation.PlaybackAggregation
import de.chrgroth.spotify.control.domain.model.user.User
import de.chrgroth.spotify.control.domain.model.user.UserId
import de.chrgroth.spotify.control.domain.port.`in`.infra.DashboardPort
import de.chrgroth.spotify.control.domain.port.out.playback.PlaybackAggregationRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.user.UserRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.LocalDate
import org.hamcrest.CoreMatchers.containsString
import org.hamcrest.CoreMatchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@QuarkusTest
@TestSecurity(user = "test-user-a")
class DashboardPageTests {

  @Inject
  lateinit var userRepository: UserRepositoryPort

  @Inject
  lateinit var dashboardPort: DashboardPort

  @Inject
  lateinit var aggregationRepository: PlaybackAggregationRepositoryPort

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
  fun `dashboard page aggregates current week KPIs from daily aggregations when no WEEK document exists`() {
    val monday = java.time.LocalDate.now(ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekStart = LocalDate(monday.year, monday.monthValue, monday.dayOfMonth)
    val nextDay = monday.plusDays(1).let { LocalDate(it.year, it.monthValue, it.dayOfMonth) }
    aggregationRepository.deleteAll()
    try {
      aggregationRepository.save(
        PlaybackAggregation(
          type = AggregationPeriodType.DAY,
          periodStart = weekStart,
          totalPlaybackSeconds = 1800L,
          eventCount = 5L,
          distinctArtistCount = 2,
          distinctTrackCount = 2,
          distinctAlbumCount = 1,
          artistEntries = listOf(
            AggregationRankEntry("artist-1", "Artist One", 1200L),
            AggregationRankEntry("artist-2", "Artist Two", 600L),
          ),
          albumEntries = emptyList(),
          trackEntries = listOf(
            AggregationRankEntry("track-1", "Track One", 1200L),
            AggregationRankEntry("track-2", "Track Two", 600L),
          ),
          activityEntries = emptyList(),
        ),
      )
      aggregationRepository.save(
        PlaybackAggregation(
          type = AggregationPeriodType.DAY,
          periodStart = nextDay,
          totalPlaybackSeconds = 2400L,
          eventCount = 4L,
          distinctArtistCount = 2,
          distinctTrackCount = 2,
          distinctAlbumCount = 1,
          artistEntries = listOf(
            AggregationRankEntry("artist-1", "Artist One", 1200L),
            AggregationRankEntry("artist-3", "Artist Three", 1200L),
          ),
          albumEntries = emptyList(),
          trackEntries = listOf(
            AggregationRankEntry("track-1", "Track One", 1200L),
            AggregationRankEntry("track-3", "Track Three", 1200L),
          ),
          activityEntries = emptyList(),
        ),
      )

      given()
        .`when`()
        .get("/dashboard")
        .then()
        .statusCode(200)
        .body(containsString("""data-testid="listened-minutes">1 h 10 min<"""))
        .body(containsString("""<b>3</b><span>Tracks</span>"""))
        .body(containsString("""<b>3</b><span>Artists</span>"""))
    } finally {
      aggregationRepository.deleteAll()
    }
  }

  @Test
  fun `dashboard page includes centralized loading feedback`() {
    given()
      .`when`()
      .get("/dashboard")
      .then()
      .statusCode(200)
      .body(containsString("""id="app-nav-progress""""))
      .body(containsString("""id="app-loader""""))
      .body(containsString("""<script src="/loading.js"></script>"""))
      .body(not(containsString("nav-loading.js")))
  }

  @Test
  fun `loading script is served`() {
    given()
      .`when`()
      .get("/loading.js")
      .then()
      .statusCode(200)
      .body(containsString("window.spctlLoading"))
      .body(containsString("data-loading"))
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
      .body(containsString("refreshNavbarIndicators()"))
      .body(containsString("cache: 'no-store'"))
      .body(containsString("visibilitychange"))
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
