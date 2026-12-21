package de.chrgroth.spotify.control.adapter.out.mongodb

import com.mongodb.client.model.Accumulators
import com.mongodb.client.model.Aggregates
import com.mongodb.client.model.BulkWriteOptions
import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.client.model.UpdateOneModel
import com.mongodb.client.model.UpdateOptions
import com.mongodb.client.model.Updates
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import jakarta.enterprise.context.ApplicationScoped
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import kotlin.time.toKotlinInstant
import org.bson.Document


@ApplicationScoped
class AppAlbumRepositoryAdapter(
  private val appAlbumDocumentRepository: AppAlbumDocumentRepository,
  private val mongoQueryMetrics: MongoQueryMetrics,
) : AppAlbumRepositoryPort {

  // titles are looked up on nearly every page request; entries are dropped by every write that can change them and
  // repopulated on the next read (single instance, all writes go through this adapter)
  private val byId = ConcurrentHashMap<String, AppAlbum>()

  override fun upsertAll(items: List<AppAlbum>) {
    if (items.isEmpty()) return
    val collection = appAlbumDocumentRepository.mongoCollection()
    val upsertOptions = UpdateOptions().upsert(true)
    val now = java.time.Instant.now()
    mongoQueryMetrics.timed("app_album.upsertAll") {
      val requests = items.map { item ->
        UpdateOneModel<AppAlbumDocument>(
          Filters.eq(ID_FIELD, item.id.value),
          Updates.combine(
            Updates.set(TOTAL_TRACKS_FIELD, item.totalTracks),
            Updates.set(TITLE_FIELD, item.title),
            Updates.set(IMAGE_LINK_FIELD, item.imageLink),
            Updates.set(RELEASE_DATE_FIELD, item.releaseDate),
            Updates.set(RELEASE_DATE_PRECISION_FIELD, item.releaseDatePrecision),
            Updates.set(TYPE_FIELD, item.type),
            Updates.set(ARTIST_ID_FIELD, item.artistId?.value),
            Updates.set(ARTIST_NAME_FIELD, item.artistName),
            Updates.set(ADDITIONAL_ARTIST_IDS_FIELD, item.additionalArtistIds?.map { it.value }),
            Updates.set(ADDITIONAL_ARTIST_NAMES_FIELD, item.additionalArtistNames),
            Updates.set(LAST_SYNC_FIELD, now),
          ),
          upsertOptions,
        )
      }
      collection.bulkWrite(requests, BulkWriteOptions().ordered(false))
    }
    items.forEach { byId.remove(it.id.value) }
  }

  override fun findAll(): List<AppAlbum> =
    mongoQueryMetrics.timed("app_album.findAll") {
      appAlbumDocumentRepository.listAll().map { it.toDomain() }
    }

  override fun countAll(): Long =
    mongoQueryMetrics.timed("app_album.countAll") {
      appAlbumDocumentRepository.mongoCollection().estimatedDocumentCount()
    }

  override fun findByAlbumIds(albumIds: Set<AlbumId>): List<AppAlbum> {
    if (albumIds.isEmpty()) return emptyList()
    val cached = albumIds.mapNotNull { byId[it.value] }
    if (cached.size == albumIds.size) return cached
    val missing = albumIds.filter { !byId.containsKey(it.value) }
    val loaded = mongoQueryMetrics.timed("app_album.findByAlbumIds") {
      appAlbumDocumentRepository.mongoCollection()
        .find(Filters.`in`(ID_FIELD, missing.map { it.value }))
        .toList()
        .map { it.toDomain() }
    }
    loaded.forEach { byId[it.id.value] = it }
    return cached + loaded
  }

  override fun searchByTitle(filter: String, limit: Int): List<AppAlbum> =
    mongoQueryMetrics.timed("app_album.searchByTitle") {
      appAlbumDocumentRepository.mongoCollection()
        .find(Filters.regex(TITLE_FIELD, Pattern.quote(filter), "i"))
        .limit(limit)
        .toList()
        .map { it.toDomain() }
    }

  override fun findByArtistId(artistId: ArtistId): List<AppAlbum> =
    mongoQueryMetrics.timed("app_album.findByArtistId") {
      appAlbumDocumentRepository.list("artistId = ?1", artistId.value).map { it.toDomain() }
    }

  override fun findByArtistIds(artistIds: Set<ArtistId>): List<AppAlbum> {
    if (artistIds.isEmpty()) return emptyList()
    return mongoQueryMetrics.timed("app_album.findByArtistIds") {
      appAlbumDocumentRepository.mongoCollection()
        .find(Filters.`in`(ARTIST_ID_FIELD, artistIds.map { it.value }))
        .toList()
        .map { it.toDomain() }
    }
  }

  override fun countByArtistIds(artistIds: Set<ArtistId>): Map<String, Long> {
    if (artistIds.isEmpty()) return emptyMap()
    val pipeline = listOf(
      Aggregates.match(Filters.`in`(ARTIST_ID_FIELD, artistIds.map { it.value })),
      Aggregates.group("\$$ARTIST_ID_FIELD", Accumulators.sum("count", 1)),
    )
    return mongoQueryMetrics.timed("app_album.countByArtistIds") {
      appAlbumDocumentRepository.mongoCollection()
        .aggregate(pipeline, Document::class.java)
        .associate { doc ->
          val artistId = doc.getString("_id")
          val count = (doc["count"] as? Int)?.toLong() ?: doc.getLong("count") ?: 0L
          artistId to count
        }
    }
  }

  override fun countByAlbumArtistAndTypes(artistId: ArtistId, types: Set<String>): Long {
    if (types.isEmpty()) return 0L
    val filter = Filters.and(
      Filters.or(Filters.eq(ARTIST_ID_FIELD, artistId.value), Filters.eq(ADDITIONAL_ARTIST_IDS_FIELD, artistId.value)),
      Filters.`in`(TYPE_FIELD, types),
    )
    return mongoQueryMetrics.timed("app_album.countByAlbumArtistAndTypes") {
      appAlbumDocumentRepository.mongoCollection().countDocuments(filter)
    }
  }

  override fun findRecentlySynced(offset: Int, limit: Int): List<AppAlbum> =
    mongoQueryMetrics.timed("app_album.findRecentlySynced") {
      appAlbumDocumentRepository.mongoCollection()
        .find()
        .sort(Sorts.descending(LAST_SYNC_FIELD))
        .skip(offset)
        .limit(limit)
        .toList()
        .map { it.toDomain() }
    }

  override fun deleteByArtistId(artistId: ArtistId) {
    mongoQueryMetrics.timed("app_album.deleteByArtistId") {
      appAlbumDocumentRepository.delete("artistId = ?1", artistId.value)
    }
    byId.values.removeIf { it.artistId == artistId }
  }

  override fun deleteAll() {
    mongoQueryMetrics.timed("app_album.deleteAll") {
      appAlbumDocumentRepository.deleteAll()
    }
    byId.clear()
  }

  fun invalidateCache() = byId.clear()

  private fun AppAlbumDocument.toDomain() = AppAlbum(
    id = AlbumId(id),
    totalTracks = totalTracks,
    title = title,
    imageLink = imageLink,
    releaseDate = releaseDate,
    releaseDatePrecision = releaseDatePrecision,
    type = type,
    artistId = artistId?.let { ArtistId(it) },
    artistName = artistName,
    additionalArtistIds = additionalArtistIds?.map { ArtistId(it) },
    additionalArtistNames = additionalArtistNames,
    lastSync = lastSync?.toKotlinInstant() ?: kotlin.time.Instant.DISTANT_PAST,
  )

  companion object {
    internal const val ID_FIELD = "_id"
    internal const val TOTAL_TRACKS_FIELD = "totalTracks"
    internal const val TITLE_FIELD = "title"
    internal const val IMAGE_LINK_FIELD = "imageLink"
    internal const val RELEASE_DATE_FIELD = "releaseDate"
    internal const val RELEASE_DATE_PRECISION_FIELD = "releaseDatePrecision"
    internal const val TYPE_FIELD = "type"
    internal const val ARTIST_ID_FIELD = "artistId"
    internal const val ARTIST_NAME_FIELD = "artistName"
    internal const val ADDITIONAL_ARTIST_IDS_FIELD = "additionalArtistIds"
    internal const val ADDITIONAL_ARTIST_NAMES_FIELD = "additionalArtistNames"
    internal const val LAST_SYNC_FIELD = "lastSync"
  }
}
