package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import io.quarkus.security.Authenticated
import io.smallrye.mutiny.Multi
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.sse.OutboundSseEvent
import jakarta.ws.rs.sse.Sse
import java.time.Duration

@Path("/health/events")
@ApplicationScoped
@Suppress("Unused")
class HealthSseResource(
  private val sseAdapter: HealthSseAdapter,
) {

  @GET
  @Authenticated
  @Produces(MediaType.SERVER_SENT_EVENTS)
  fun events(@Context sse: Sse): Multi<OutboundSseEvent> {
    // Emit an initial SSE comment so proxies/iOS Safari flush response headers immediately (firing EventSource.onopen),
    // plus periodic keep-alive comments so idle connections are not silently dropped.
    val initial = Multi.createFrom().item(sse.newEventBuilder().comment("connected").build())
    val heartbeat = Multi.createFrom().ticks().every(HEARTBEAT_INTERVAL)
      .map { sse.newEventBuilder().comment("ping").build() }
    val events = sseAdapter.stream().map { data -> sse.newEventBuilder().data(data).build() }
    return Multi.createBy().merging().streams(initial, heartbeat, events)
  }

  companion object {
    private val HEARTBEAT_INTERVAL: Duration = Duration.ofSeconds(30)
  }
}
