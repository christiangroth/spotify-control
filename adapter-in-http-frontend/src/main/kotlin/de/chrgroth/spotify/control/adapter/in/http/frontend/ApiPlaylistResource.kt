package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.domain.model.playlist.ViolationRelease
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistContentPort
import de.chrgroth.spotify.control.domain.port.out.infra.ResponseTimingPort
import jakarta.annotation.security.RolesAllowed
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response

/**
 * Token API (see [ApiTokenAuthMechanism]): known playlists, stored playlist content, playlist check results and missing
 * artists as JSON, plus enqueueing
 * playlist syncs and check runs. Fixing check violations (which modifies Spotify playlists) is deliberately not exposed.
 */
@Path("/api/v1/playlists")
@ApplicationScoped
@Suppress("Unused")
class ApiPlaylistResource(
  private val playlistCheckPort: PlaylistCheckPort,
  private val playlistContent: PlaylistContentPort,
  private val playlistSettings: PlaylistSettingsResource,
  private val playlistChecks: PlaylistChecksResource,
  private val httpResponseMetrics: ResponseTimingPort,
) {

  @GET
  @RolesAllowed(ApiTokenRoles.READ)
  @Produces(MediaType.APPLICATION_JSON)
  fun playlists(): Response = httpResponseMetrics.timed("rest.api.playlists.list") {
    Response.ok(
      playlistContent.getPlaylistOverview().map {
        mapOf(
          "playlistId" to it.playlistId,
          "name" to it.name,
          "type" to it.type?.name,
          "syncStatus" to it.syncStatus.name,
          "trackCount" to it.trackCount,
          "lastSyncTime" to it.lastSyncTime?.toString(),
        )
      },
    ).build()
  }

  @GET
  @Path("/{playlistId}/tracks")
  @RolesAllowed(ApiTokenRoles.READ)
  @Produces(MediaType.APPLICATION_JSON)
  fun tracks(
    @PathParam("playlistId") playlistId: String,
    @QueryParam("offset") offset: Int?,
    @QueryParam("limit") limit: Int?,
  ): Response = httpResponseMetrics.timed("rest.api.playlists.tracks") {
    val content = playlistContent.getPlaylistContent(playlistId, (offset ?: 0).coerceAtLeast(0), limit?.coerceAtLeast(0))
    if (content == null) {
      Response.status(Response.Status.NOT_FOUND).entity(mapOf("error" to "No playlist data stored")).build()
    } else {
      Response.ok(
        mapOf(
          "playlistId" to content.playlistId,
          "name" to content.name,
          "total" to content.total,
          "offset" to content.offset,
          "tracks" to content.tracks.map {
            mapOf(
              "position" to it.position,
              "trackId" to it.trackId.value,
              "title" to it.title,
              "artistName" to it.artistName,
              "artistIds" to it.artistIds.map { artistId -> artistId.value },
              "albumId" to it.albumId?.value,
              "albumTitle" to it.albumTitle,
              "albumType" to it.albumType,
              "releaseDate" to it.releaseDate,
              "inCatalog" to it.inCatalog,
            )
          },
        ),
      ).build()
    }
  }

  @GET
  @Path("/checks")
  @RolesAllowed(ApiTokenRoles.READ)
  @Produces(MediaType.APPLICATION_JSON)
  fun checks(): Response = httpResponseMetrics.timed("rest.api.playlists.checks") {
    val dashboard = playlistCheckPort.getCheckDashboard()
    Response.ok(
      dashboard.checks.map { check ->
        // checkId is "<playlistId>:<checkType>", while display names and fixability are keyed by check type only.
        val checkType = check.checkId.substringAfterLast(":")
        mapOf(
          "checkId" to check.checkId,
          "checkName" to dashboard.displayNames[checkType],
          "playlistId" to check.playlistId.value,
          "playlistName" to dashboard.playlistNameById[check.playlistId.value],
          "lastCheck" to check.lastCheck.toString(),
          "succeeded" to check.succeeded,
          "fixable" to (checkType in dashboard.fixableCheckIds),
          "violations" to check.violations.map { violation ->
            mapOf("id" to violation.id, "message" to violation.message) +
              violation.releases.takeIf { it.isNotEmpty() }?.let { releases -> mapOf("releases" to releases.map { it.toApi() }) }.orEmpty()
          },
        )
      },
    ).build()
  }

  @GET
  @Path("/{playlistId}/missing-artists")
  @RolesAllowed(ApiTokenRoles.READ)
  @Produces(MediaType.APPLICATION_JSON)
  fun missingArtists(@PathParam("playlistId") playlistId: String): Response = playlistSettings.missingArtists(playlistId)

  @POST
  @Path("/sync")
  @RolesAllowed(ApiTokenRoles.WRITE)
  @Produces(MediaType.APPLICATION_JSON)
  fun syncAll(): Response = playlistSettings.syncNow()

  @POST
  @Path("/{playlistId}/sync")
  @RolesAllowed(ApiTokenRoles.WRITE)
  @Produces(MediaType.APPLICATION_JSON)
  fun syncPlaylist(@PathParam("playlistId") playlistId: String): Response = playlistSettings.syncPlaylist(playlistId)

  @POST
  @Path("/checks/trigger")
  @RolesAllowed(ApiTokenRoles.WRITE)
  @Produces(MediaType.APPLICATION_JSON)
  fun triggerChecks(): Response = playlistChecks.triggerChecks()

  @POST
  @Path("/checks/{checkType}/trigger")
  @RolesAllowed(ApiTokenRoles.WRITE)
  @Produces(MediaType.APPLICATION_JSON)
  fun triggerCheck(@PathParam("checkType") checkType: String): Response = playlistChecks.triggerCheck(checkType)

  private fun ViolationRelease.toApi() = mapOf(
    "albumId" to albumId,
    "title" to title,
    "releaseDate" to releaseDate,
    "albumType" to albumType,
    "classification" to classification.name,
    "ineligibleReason" to ineligibleReason?.name,
    "current" to current,
    "chosen" to chosen,
  )
}
