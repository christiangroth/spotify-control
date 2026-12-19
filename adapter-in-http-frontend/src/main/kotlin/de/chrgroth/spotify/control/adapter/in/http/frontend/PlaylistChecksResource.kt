package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.error.PlaylistFixError
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckDashboard
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import de.chrgroth.spotify.control.domain.port.out.infra.ResponseTimingPort
import io.quarkus.qute.TemplateInstance
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.toJavaInstant

@Path("/playlist-checks")
@ApplicationScoped
@Suppress("Unused")
class PlaylistChecksResource(
  private val securityIdentity: SecurityIdentity,
  private val playlistCheckPort: PlaylistCheckPort,
  private val httpResponseMetrics: ResponseTimingPort,
) {

  @GET
  @Authenticated
  @Produces(MediaType.TEXT_HTML)
  fun playlistChecks(): TemplateInstance = httpResponseMetrics.timed("page.playlist.checks") {
    val dashboard = playlistCheckPort.getCheckDashboard()
    Templates.`playlist-checks`(dashboard.displayName.ifEmpty { securityIdentity.principal.name }, buildCheckGroups(dashboard))
  }

  @POST
  @Authenticated
  @Path("/trigger")
  @Produces(MediaType.APPLICATION_JSON)
  fun triggerChecks(): Response = httpResponseMetrics.timed("rest.playlist.check-trigger") {
    playlistCheckPort.enqueueRunAllChecks()
    Response.ok(mapOf("status" to "ok")).build()
  }

  @POST
  @Authenticated
  @Path("/{checkType}/trigger")
  @Produces(MediaType.APPLICATION_JSON)
  fun triggerCheck(@PathParam("checkType") checkType: String): Response = httpResponseMetrics.timed("rest.playlist.check-trigger-single") {
    playlistCheckPort.enqueueRunCheck(checkType)
    Response.ok(mapOf("status" to "ok")).build()
  }

  @POST
  @Authenticated
  @Path("/{playlistId}/fix/{checkType}")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  fun runFix(
    @PathParam("playlistId") playlistId: String,
    @PathParam("checkType") checkType: String,
    request: FixRequest,
  ): Response = httpResponseMetrics.timed("rest.playlist.check-fix") {
    playlistCheckPort.enqueueFix(playlistId, checkType, request.violationIds).fold(
      ifLeft = { error ->
        val status = if (error == PlaylistFixError.NO_VIOLATIONS_SELECTED) {
          Response.Status.BAD_REQUEST
        } else {
          Response.Status.NOT_FOUND
        }
        Response.status(status).entity(mapOf("error" to error.code)).build()
      },
      ifRight = { Response.ok(mapOf("status" to "ok")).build() },
    )
  }

  data class FixRequest(val violationIds: Set<String> = emptySet())

  data class PlaylistCheckGroup(val checkName: String, val checkType: String, val rows: List<PlaylistCheckRow>) {
    val hasProblems: Boolean get() = rows.any { it.check.violations.isNotEmpty() }
    val problemPlaylistCount: Int get() = rows.count { it.check.violations.isNotEmpty() }
    val violationCount: Int get() = rows.sumOf { it.check.violations.size }
  }

  data class PlaylistCheckRow(val check: AppPlaylistCheck, val playlistName: String, val hasfix: Boolean) {
    val checkDateFormatted: String get() = check.lastCheck
      .toJavaInstant()
      .atZone(ZoneId.systemDefault())
      .format(DATE_TIME_FORMATTER)
    val checkType: String get() = check.checkId.substringAfterLast(":")
    val playlistIdValue: String get() = check.playlistId.value
    val hasViolations: Boolean get() = check.violations.isNotEmpty()

    companion object {
      private val DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.GERMAN)
    }
  }

  companion object {
    fun buildCheckGroups(dashboard: PlaylistCheckDashboard): List<PlaylistCheckGroup> =
      dashboard.checks
        .map { check ->
          PlaylistCheckRow(
            check = check,
            playlistName = dashboard.playlistNameById[check.playlistId.value] ?: check.playlistId.value,
            hasfix = dashboard.fixableCheckIds.contains(check.checkId.substringAfterLast(":")),
          )
        }
        .groupBy { it.check.checkId.substringAfterLast(":") }
        .map { (checkType, rows) ->
          val name = dashboard.displayNames[checkType] ?: checkType
          PlaylistCheckGroup(name, checkType, rows.sortedBy { it.playlistName })
        }
        .sortedBy { it.checkName }
  }
}
