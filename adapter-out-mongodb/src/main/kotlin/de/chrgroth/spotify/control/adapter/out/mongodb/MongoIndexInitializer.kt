package de.chrgroth.spotify.control.adapter.out.mongodb

import com.mongodb.client.model.IndexOptions
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import mu.KLogging
import org.bson.Document

@ApplicationScoped
@Suppress("UnusedParameter")
class MongoIndexInitializer(
  private val recentlyPlayedDocumentRepository: RecentlyPlayedDocumentRepository,
  private val currentlyPlayingDocumentRepository: CurrentlyPlayingDocumentRepository,
  private val recentlyPartialPlayedDocumentRepository: RecentlyPartialPlayedDocumentRepository,
  private val appPlaybackDocumentRepository: AppPlaybackDocumentRepository,
  private val playbackAggregationDocumentRepository: PlaybackAggregationDocumentRepository,
  private val appArtistDocumentRepository: AppArtistDocumentRepository,
  private val appAlbumDocumentRepository: AppAlbumDocumentRepository,
  private val appTrackDocumentRepository: AppTrackDocumentRepository,
  private val playlistMetadataDocumentRepository: PlaylistMetadataDocumentRepository,
  private val appPlaylistCheckDocumentRepository: AppPlaylistCheckDocumentRepository,
  private val notificationDocumentRepository: NotificationDocumentRepository,
) {

  fun onStartup(@Observes event: StartupEvent) {
    logger.info { "Ensuring MongoDB indexes..." }
    ensurePlaybackCollectionIndexes()
    ensurePlaybackAggregationCollectionIndexes()
    ensureCatalogCollectionIndexes()
    ensurePlaylistCollectionIndexes()
    ensureNotificationCollectionIndexes()
    logger.info { "MongoDB indexes ready." }
  }

  private fun ensurePlaybackCollectionIndexes() {
    recentlyPlayedDocumentRepository.mongoCollection().createIndex(
      Document(AppPlaybackRepositoryAdapter.PLAYED_AT_FIELD, 1),
      IndexOptions().name("playedAt_1"),
    )
    currentlyPlayingDocumentRepository.mongoCollection().createIndex(
      Document(CurrentlyPlayingRepositoryAdapter.TRACK_ID_FIELD, 1)
        .append(CurrentlyPlayingRepositoryAdapter.OBSERVED_AT_FIELD, 1),
      IndexOptions().name("trackId_1_observedAt_1"),
    )
    recentlyPlayedDocumentRepository.mongoCollection().createIndex(
      Document("artistIds", 1),
      IndexOptions().name("spotify_recently_played_artistIds_1"),
    )
    recentlyPartialPlayedDocumentRepository.mongoCollection().createIndex(
      Document(AppPlaybackRepositoryAdapter.PLAYED_AT_FIELD, 1),
      IndexOptions().name("rpp_playedAt_1"),
    )
    appPlaybackDocumentRepository.mongoCollection().createIndex(
      Document(AppPlaybackRepositoryAdapter.TRACK_ID_FIELD, 1),
      IndexOptions().name("app_playback_trackId_1"),
    )
    appPlaybackDocumentRepository.mongoCollection().createIndex(
      Document(AppPlaybackRepositoryAdapter.PLAYED_AT_FIELD, 1)
        .append(AppPlaybackRepositoryAdapter.TRACK_ID_FIELD, 1)
        .append(AppPlaybackRepositoryAdapter.SECONDS_PLAYED_FIELD, 1),
      IndexOptions().name("app_playback_playedAt_1_trackId_1_secondsPlayed_1"),
    )
  }

  private fun ensurePlaybackAggregationCollectionIndexes() {
    playbackAggregationDocumentRepository.mongoCollection().createIndex(
      Document(PlaybackAggregationRepositoryAdapter.TYPE_FIELD, 1)
        .append(PlaybackAggregationRepositoryAdapter.PERIOD_START_FIELD, 1),
      IndexOptions().name("app_playback_aggregation_type_1_periodStart_1"),
    )
  }

  private fun ensureCatalogCollectionIndexes() {
    appArtistDocumentRepository.mongoCollection().createIndex(
      Document(AppArtistRepositoryAdapter.LAST_SYNC_FIELD, -1),
      IndexOptions().name("app_artist_lastSync_-1"),
    )
    appArtistDocumentRepository.mongoCollection().createIndex(
      Document(AppArtistRepositoryAdapter.ARTIST_NAME_FIELD, 1),
      IndexOptions().name("app_artist_artistName_1"),
    )
    appArtistDocumentRepository.mongoCollection().createIndex(
      Document(AppArtistRepositoryAdapter.SYNC_STATUS_FIELD, 1),
      IndexOptions().name("app_artist_syncStatus_1"),
    )
    appAlbumDocumentRepository.mongoCollection().createIndex(
      Document(AppAlbumRepositoryAdapter.ARTIST_ID_FIELD, 1),
      IndexOptions().name("app_album_artistId_1"),
    )
    appAlbumDocumentRepository.mongoCollection().createIndex(
      Document(AppAlbumRepositoryAdapter.LAST_SYNC_FIELD, -1),
      IndexOptions().name("app_album_lastSync_-1"),
    )
    appAlbumDocumentRepository.mongoCollection().createIndex(
      Document(AppAlbumRepositoryAdapter.TITLE_FIELD, 1),
      IndexOptions().name("app_album_title_1"),
    )
    appTrackDocumentRepository.mongoCollection().createIndex(
      Document(AppTrackRepositoryAdapter.ARTIST_ID_FIELD, 1),
      IndexOptions().name("app_track_artistId_1"),
    )
    appTrackDocumentRepository.mongoCollection().createIndex(
      Document(AppTrackRepositoryAdapter.ALBUM_ID_FIELD, 1),
      IndexOptions().name("app_track_albumId_1"),
    )
    // Covered index of the removed findAlbumIdsByTrackIds query is no longer needed; drop it from existing deployments.
    runCatching { appTrackDocumentRepository.mongoCollection().dropIndex("app_track_id_1_albumId_1") }
  }

  private fun ensurePlaylistCollectionIndexes() {
    playlistMetadataDocumentRepository.mongoCollection().createIndex(
      Document(PlaylistRepositoryAdapter.SYNC_STATUS_FIELD, 1),
      IndexOptions().name("spotify_playlist_metadata_syncStatus_1"),
    )
    appPlaylistCheckDocumentRepository.mongoCollection().createIndex(
      Document("playlistId", 1),
      IndexOptions().name("app_playlist_check_playlistId_1"),
    )
    appPlaylistCheckDocumentRepository.mongoCollection().createIndex(
      Document("succeeded", 1),
      IndexOptions().name("app_playlist_check_succeeded_1"),
    )
  }

  private fun ensureNotificationCollectionIndexes() {
    notificationDocumentRepository.mongoCollection().createIndex(
      Document(NotificationRepositoryAdapter.CREATED_AT_FIELD, -1),
      IndexOptions().name("app_notification_createdAt_-1"),
    )
    notificationDocumentRepository.mongoCollection().createIndex(
      Document(NotificationRepositoryAdapter.READ_FIELD, 1),
      IndexOptions().name("app_notification_read_1"),
    )
  }

  companion object : KLogging()
}
