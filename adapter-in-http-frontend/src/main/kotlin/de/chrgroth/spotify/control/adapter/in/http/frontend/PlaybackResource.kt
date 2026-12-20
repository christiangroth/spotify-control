package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import io.quarkus.security.Authenticated
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import kotlinx.datetime.LocalDate
import java.net.URI

/**
 * The former Playback page was merged into Stats (history) and More (maintenance). Kept as a redirect so bookmarks keep working.
 */
@Path("/playback")
@ApplicationScoped
@Suppress("Unused")
class PlaybackResource {

  @GET
  @Authenticated
  fun playback(@QueryParam("date") dateParam: String?): Response {
    val date = dateParam?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val target = if (date == null) "/playback/events" else "/playback/events?date=$date"
    return Response.seeOther(URI.create(target)).build()
  }
}
