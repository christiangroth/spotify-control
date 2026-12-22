package de.chrgroth.spotify.control.adapter.`in`.starter

import com.mongodb.client.MongoClient
import com.mongodb.client.model.Filters
import de.chrgroth.quarkus.starters.domain.Starter
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty

@ApplicationScoped
@Suppress("Unused")
class WipeHistoryYearPlaylistOutboxEventsStarter(
  private val mongoClient: MongoClient,
  @param:ConfigProperty(name = "quarkus.mongodb.database")
  private val databaseName: String,
) : Starter {

  override val id = "WipeHistoryYearPlaylistOutboxEventsStarter-v1"

  override fun execute() {
    val result = mongoClient.getDatabase(databaseName)
      .getCollection(OUTBOX_COLLECTION)
      .deleteMany(Filters.`in`(EVENT_TYPE_FIELD, LEGACY_EVENT_TYPES))
    logger.info { "Deleted ${result.deletedCount} completed history-to-year-playlist outbox event(s)" }
  }

  companion object : KLogging() {
    private const val OUTBOX_COLLECTION = "outbox"
    private const val EVENT_TYPE_FIELD = "eventType"
    private val LEGACY_EVENT_TYPES = listOf("MoveHistorySongsToYearPlaylists", "MovePlaylistTracks")
  }
}