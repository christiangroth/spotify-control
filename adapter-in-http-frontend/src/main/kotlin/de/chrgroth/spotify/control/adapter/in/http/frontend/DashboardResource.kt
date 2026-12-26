package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.port.`in`.infra.DashboardPort
import de.chrgroth.spotify.control.domain.port.`in`.playback.PlaybackAggregationPort
import de.chrgroth.spotify.control.domain.port.`in`.user.UserProfilePort
import de.chrgroth.spotify.control.domain.port.out.infra.ResponseTimingPort
import io.quarkus.qute.TemplateInstance
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.MediaType
import kotlinx.datetime.LocalDate
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

@Path("/dashboard")
@ApplicationScoped
@Suppress("Unused")
class DashboardResource(
  private val securityIdentity: SecurityIdentity,
  private val userProfile: UserProfilePort,
  private val dashboard: DashboardPort,
  private val playbackAggregationPort: PlaybackAggregationPort,
  private val httpResponseMetrics: ResponseTimingPort,
) {

  @GET
  @Authenticated
  @Produces(MediaType.TEXT_HTML)
  fun dashboard(): TemplateInstance = httpResponseMetrics.timed("page.dashboard.view") { details ->
    val displayName = details.detail("dashboard.view.display-name") { userProfile.getDisplayName() ?: securityIdentity.principal.name }
    val stats = dashboard.getStats()
    val monday = java.time.LocalDate.now(ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekStart = LocalDate(monday.year, monday.monthValue, monday.dayOfMonth)
    val weekly = details.detail("dashboard.view.week-aggregation") {
      // Weekly aggregation documents are only generated on Mondays for the previous completed week,
      // so derive the running week on the fly from its daily aggregations.
      playbackAggregationPort.aggregateWeekFromDays(weekStart)
    }
    Templates.dashboard(displayName, stats, weekly)
  }

  @GET
  @Path("/snippets/playback-histogram")
  @Authenticated
  @Produces(MediaType.TEXT_HTML)
  fun snippetPlaybackHistogram(): TemplateInstance = httpResponseMetrics.timed("fragment.dashboard.playback-histogram") {
    Templates.`dashboard$snippet_playback_histogram`(dashboard.getPlaybackStats())
  }

  @GET
  @Path("/snippets/recently-played")
  @Authenticated
  @Produces(MediaType.TEXT_HTML)
  fun snippetRecentlyPlayed(): TemplateInstance = httpResponseMetrics.timed("fragment.dashboard.recently-played") {
    Templates.`dashboard$snippet_recently_played`(dashboard.getRecentlyPlayed())
  }
}
