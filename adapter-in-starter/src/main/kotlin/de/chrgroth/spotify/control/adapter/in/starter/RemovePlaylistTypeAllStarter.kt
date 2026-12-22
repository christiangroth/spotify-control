package de.chrgroth.spotify.control.adapter.`in`.starter

import com.mongodb.client.MongoClient
import com.mongodb.client.model.Filters
import com.mongodb.client.model.Updates
import de.chrgroth.quarkus.starters.domain.Starter
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistPort
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import org.eclipse.microprofile.config.inject.ConfigProperty

// The playlist type ALL was removed together with the "All" playlist, which was replaced by the history playlist
// (see ADR-0011). Deletes the mirrored tracks and check results of "All", rewrites leftover type ALL values like
// updateSyncStatus would set them (PASSIVE: no type, ACTIVE: UNKNOWN) and drops outbox events of the removed
// All-to-history migration. The playlist info entry itself is left to the playlist sync, which drops playlists that
// are gone in Spotify.
@ApplicationScoped
@Suppress("Unused")
class RemovePlaylistTypeAllStarter(
  private val mongoClient: MongoClient,
  @param:ConfigProperty(name = "quarkus.mongodb.database")
  private val databaseName: String,
  private val playlistPort: PlaylistPort,
  private val playlistCheckPort: PlaylistCheckPort,
) : Starter {

  override val id = "RemovePlaylistTypeAllStarter-v1"

  override fun execute() {
    val database = mongoClient.getDatabase(databaseName)
    val metadata = database.getCollection(PLAYLIST_METADATA_COLLECTION)
    val allPlaylistIds = metadata.find(Filters.eq(TYPE_FIELD, LEGACY_TYPE_VALUE))
      .map { it.getString(ID_FIELD) }
      .toSet() + ALL_PLAYLIST_ID

    val deletedPlaylists = database.getCollection(PLAYLIST_COLLECTION).deleteMany(Filters.`in`(ID_FIELD, allPlaylistIds)).deletedCount
    val deletedChecks = database.getCollection(PLAYLIST_CHECK_COLLECTION).deleteMany(Filters.`in`(PLAYLIST_ID_FIELD, allPlaylistIds)).deletedCount
    val clearedTypes = metadata.updateMany(
      Filters.and(Filters.eq(TYPE_FIELD, LEGACY_TYPE_VALUE), Filters.ne(SYNC_STATUS_FIELD, ACTIVE_SYNC_STATUS)),
      Updates.unset(TYPE_FIELD),
    ).modifiedCount
    val unknownTypes = metadata.updateMany(Filters.eq(TYPE_FIELD, LEGACY_TYPE_VALUE), Updates.set(TYPE_FIELD, UNKNOWN_TYPE_VALUE)).modifiedCount
    val deletedEvents = database.getCollection(OUTBOX_COLLECTION).deleteMany(Filters.`in`(EVENT_TYPE_FIELD, LEGACY_EVENT_TYPES)).deletedCount

    logger.info {
      "Removed playlist type $LEGACY_TYPE_VALUE: deleted $deletedPlaylists playlist(s) and $deletedChecks check result(s) of 'All', " +
        "cleared type of $clearedTypes passive and set $unknownTypes active playlist(s) to $UNKNOWN_TYPE_VALUE, deleted $deletedEvents migration outbox event(s)"
    }
    playlistCheckPort.rebuildCheckDashboard()
    playlistPort.rebuildPlaylistSettingsView()
  }

  companion object : KLogging() {
    private const val PLAYLIST_METADATA_COLLECTION = "spotify_playlist_metadata"
    private const val PLAYLIST_COLLECTION = "spotify_playlist"
    private const val PLAYLIST_CHECK_COLLECTION = "app_playlist_check"
    private const val OUTBOX_COLLECTION = "outbox"
    private const val ID_FIELD = "_id"
    private const val TYPE_FIELD = "type"
    private const val SYNC_STATUS_FIELD = "syncStatus"
    private const val PLAYLIST_ID_FIELD = "playlistId"
    private const val EVENT_TYPE_FIELD = "eventType"
    private const val ACTIVE_SYNC_STATUS = "ACTIVE"
    private const val LEGACY_TYPE_VALUE = "ALL"
    private const val UNKNOWN_TYPE_VALUE = "UNKNOWN"

    // The "All" playlist itself was already set to PASSIVE (which clears its type), so it is also matched by its id.
    private const val ALL_PLAYLIST_ID = "21njLOU1MTNM60Adm1lbPV"
    private val LEGACY_EVENT_TYPES = listOf("MigrateAllToHistoryPlaylist", "AddPlaylistTracks")
  }
}
