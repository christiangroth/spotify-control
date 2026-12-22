package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckViolation
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseClassification
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseIneligibleReason
import de.chrgroth.spotify.control.domain.model.playlist.ViolationRelease
import io.quarkus.mongodb.panache.common.MongoEntity
import org.bson.codecs.pojo.annotations.BsonId
import java.time.Instant

@MongoEntity(collection = "app_playlist_check")
class AppPlaylistCheckDocument {

  @BsonId
  lateinit var checkId: String
  lateinit var playlistId: String
  lateinit var lastCheck: Instant
  var succeeded: Boolean = false
  lateinit var violations: List<PlaylistCheckViolationDocument>
}

class PlaylistCheckViolationDocument {
  lateinit var id: String
  lateinit var message: String

  /** Missing on violations stored before release details existed. */
  var releases: List<ViolationReleaseDocument>? = null
}

class ViolationReleaseDocument {
  lateinit var albumId: String
  var title: String? = null
  var releaseDate: String? = null
  var albumType: String? = null
  lateinit var classification: String
  var ineligibleReason: String? = null
  var current: Boolean = false
  var chosen: Boolean = false
}

internal fun PlaylistCheckViolationDocument.toDomain() = PlaylistCheckViolation(
  id = id,
  message = message,
  releases = releases.orEmpty().map { release ->
    ViolationRelease(
      albumId = release.albumId,
      title = release.title,
      releaseDate = release.releaseDate,
      albumType = release.albumType,
      classification = ReleaseClassification.entries.firstOrNull { it.name == release.classification } ?: ReleaseClassification.UNKNOWN,
      ineligibleReason = release.ineligibleReason?.let { reason -> ReleaseIneligibleReason.entries.firstOrNull { it.name == reason } },
      current = release.current,
      chosen = release.chosen,
    )
  },
)

internal fun PlaylistCheckViolation.toDocument() = PlaylistCheckViolationDocument().also { document ->
  document.id = id
  document.message = message
  document.releases = releases.takeIf { it.isNotEmpty() }?.map { release ->
    ViolationReleaseDocument().apply {
      albumId = release.albumId
      title = release.title
      releaseDate = release.releaseDate
      albumType = release.albumType
      classification = release.classification.name
      ineligibleReason = release.ineligibleReason?.name
      current = release.current
      chosen = release.chosen
    }
  }
}
