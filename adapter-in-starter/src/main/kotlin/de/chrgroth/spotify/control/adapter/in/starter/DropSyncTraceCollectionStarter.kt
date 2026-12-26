package de.chrgroth.spotify.control.adapter.`in`.starter

import com.mongodb.client.MongoClient
import de.chrgroth.quarkus.starters.domain.Starter
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty

/**
 * Drops the `sync_trace` collection once. Sync traces (why an artist or album was synced) are no longer recorded or shown.
 */
@ApplicationScoped
@Suppress("Unused")
class DropSyncTraceCollectionStarter(
  private val mongoClient: MongoClient,
  @param:ConfigProperty(name = "quarkus.mongodb.database")
  private val databaseName: String,
) : Starter {

  override val id = "DropSyncTraceCollectionStarter-v1"

  override fun execute() {
    val database = mongoClient.getDatabase(databaseName)
    if (SYNC_TRACE_COLLECTION !in database.listCollectionNames()) {
      logger.info { "Collection $SYNC_TRACE_COLLECTION does not exist, nothing to drop" }
      return
    }
    val collection = database.getCollection(SYNC_TRACE_COLLECTION)
    val documentCount = collection.estimatedDocumentCount()
    collection.drop()
    logger.info { "Dropped collection $SYNC_TRACE_COLLECTION with $documentCount sync trace(s)" }
  }

  companion object : KLogging() {
    private const val SYNC_TRACE_COLLECTION = "sync_trace"
  }
}
