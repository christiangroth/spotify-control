package de.chrgroth.spotify.control.adapter.`in`.starter

import com.mongodb.client.MongoClient
import com.mongodb.client.model.Filters
import de.chrgroth.quarkus.starters.domain.Starter
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty

// The year-songs-in-all check was removed together with the "All" playlist (see ADR-0011). Its stored results are
// never refreshed again, so delete them once and rebuild the check dashboard read model without them.
@ApplicationScoped
@Suppress("Unused")
class RemoveYearSongsInAllChecksStarter(
  private val mongoClient: MongoClient,
  @param:ConfigProperty(name = "quarkus.mongodb.database")
  private val databaseName: String,
  private val playlistCheckPort: PlaylistCheckPort,
) : Starter {

  override val id = "RemoveYearSongsInAllChecksStarter-v1"

  override fun execute() {
    val result = mongoClient.getDatabase(databaseName)
      .getCollection(PLAYLIST_CHECK_COLLECTION)
      .deleteMany(Filters.regex(ID_FIELD, ":$CHECK_ID$"))
    logger.info { "Deleted ${result.deletedCount} stored result(s) of removed playlist check '$CHECK_ID'" }
    playlistCheckPort.rebuildCheckDashboard()
  }

  companion object : KLogging() {
    private const val PLAYLIST_CHECK_COLLECTION = "app_playlist_check"
    private const val ID_FIELD = "_id"
    private const val CHECK_ID = "year-songs-in-all"
  }
}
