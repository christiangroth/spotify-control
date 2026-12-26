package de.chrgroth.spotify.control.domain.catalog

import de.chrgroth.spotify.control.domain.infra.CatalogStatsCache
import de.chrgroth.spotify.control.domain.model.catalog.AlbumBrowseItem
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppArtist
import de.chrgroth.spotify.control.domain.model.catalog.ArtistBrowseItem
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.catalog.CatalogStats
import de.chrgroth.spotify.control.domain.model.catalog.FollowedArtistItem
import de.chrgroth.spotify.control.domain.model.catalog.FollowedArtistsOverview
import de.chrgroth.spotify.control.domain.model.catalog.TrackBrowseItem
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.port.`in`.catalog.CatalogBrowserPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import jakarta.enterprise.context.ApplicationScoped

@ApplicationScoped
@Suppress("Unused")
class CatalogBrowserService(
  private val appArtistRepository: AppArtistRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val appTrackRepository: AppTrackRepositoryPort,
  private val catalogStatsCache: CatalogStatsCache,
) : CatalogBrowserPort {

  override fun getCatalogStats(): CatalogStats = catalogStatsCache.current()

  override fun getArtists(filter: String?): List<ArtistBrowseItem> {
    val filterTrimmed = filter?.trim()
    if (filterTrimmed.isNullOrBlank()) return emptyList()

    return toBrowseItems(appArtistRepository.searchByName(filterTrimmed, SEARCH_RESULT_LIMIT))
  }

  override fun getUndecidedArtists(): List<ArtistBrowseItem> =
    appArtistRepository.findByStatuses(ASSUMPTION_STATUSES, UNDECIDED_ARTISTS_LIMIT)
      .sortedBy { it.artistName.lowercase() }
      .map { artist ->
        ArtistBrowseItem(
          artistId = artist.id.value,
          artistName = artist.artistName,
          imageLink = artist.imageLink,
          albumCount = 0,
          trackCount = 0,
          syncStatus = artist.syncStatus,
        )
      }

  override fun getShallowArtists(): List<ArtistBrowseItem> =
    appArtistRepository.findByStatuses(SHALLOW_STATUSES, SHALLOW_ARTISTS_LIMIT)
      .sortedBy { it.artistName.lowercase() }
      .map { artist ->
        ArtistBrowseItem(
          artistId = artist.id.value,
          artistName = artist.artistName,
          imageLink = artist.imageLink,
          albumCount = 0,
          trackCount = 0,
          syncStatus = artist.syncStatus,
        )
      }

  override fun getFollowedArtists(): FollowedArtistsOverview {
    val followed = appArtistRepository.findFollowed().sortedBy { it.artistName.lowercase() }
    val items = followed.map { artist ->
      FollowedArtistItem(
        artistId = artist.id.value,
        artistName = artist.artistName,
        imageLink = artist.imageLink,
        followedSince = artist.followedSince,
      )
    }
    val lastSyncedAt = followed.mapNotNull { it.lastFollowSync }.maxOrNull()
    return FollowedArtistsOverview(items, lastSyncedAt)
  }

  private fun toBrowseItems(artists: List<AppArtist>): List<ArtistBrowseItem> {
    val artistIds = artists.map { it.id }.toSet()
    val albumCountByArtistId = appAlbumRepository.findByArtistIds(artistIds).groupingBy { it.artistId?.value }.eachCount()
    val trackCountByArtistId = appTrackRepository.findByArtistIds(artistIds).groupingBy { it.artistId.value }.eachCount()

    return artists
      .sortedBy { it.artistName.lowercase() }
      .map { artist ->
        ArtistBrowseItem(
          artistId = artist.id.value,
          artistName = artist.artistName,
          imageLink = artist.imageLink,
          albumCount = albumCountByArtistId[artist.id.value] ?: 0,
          trackCount = trackCountByArtistId[artist.id.value] ?: 0,
          syncStatus = artist.syncStatus,
        )
      }
  }

  override fun getAlbums(filter: String?): List<AlbumBrowseItem> {
    val filterTrimmed = filter?.trim()
    if (filterTrimmed.isNullOrBlank()) return emptyList()

    val albums = appAlbumRepository.searchByTitle(filterTrimmed, SEARCH_RESULT_LIMIT)
    val albumIds = albums.map { it.id }.toSet()
    val tracksByAlbumId = appTrackRepository.findByAlbumIds(albumIds).groupBy { it.albumId?.value }

    return albums
      .sortedBy { it.title?.lowercase() }
      .map { album ->
        val albumTracks = tracksByAlbumId[album.id.value] ?: emptyList()
        AlbumBrowseItem(
          albumId = album.id.value,
          title = album.title,
          imageLink = album.imageLink,
          releaseDate = album.releaseDate,
          trackCount = albumTracks.size,
          durationMs = albumTracks.sumOf { it.durationMs ?: 0L },
          artistName = album.artistName,
        )
      }
  }

  override fun getArtistAlbums(artistId: String): List<AlbumBrowseItem> {
    val albums = appAlbumRepository.findByArtistId(ArtistId(artistId))
    val tracks = appTrackRepository.findByArtistId(ArtistId(artistId))
    val tracksByAlbumId = tracks.groupBy { it.albumId?.value }

    return albums
      .sortedWith(compareByDescending { it.releaseDate })
      .map { album ->
        val albumTracks = tracksByAlbumId[album.id.value] ?: emptyList()
        val totalDurationMs = albumTracks.sumOf { it.durationMs ?: 0L }
        AlbumBrowseItem(
          albumId = album.id.value,
          title = album.title,
          imageLink = album.imageLink,
          releaseDate = album.releaseDate,
          trackCount = albumTracks.size,
          durationMs = totalDurationMs,
        )
      }
  }

  override fun getAlbumTracks(albumId: String): List<TrackBrowseItem> {
    val tracks = appTrackRepository.findByAlbumId(AlbumId(albumId))
    return tracks
      .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 }))
      .map { track ->
        TrackBrowseItem(
          trackId = track.id.value,
          trackNumber = track.trackNumber,
          discNumber = track.discNumber,
          title = track.title,
          durationMs = track.durationMs ?: 0L,
        )
      }
  }

  companion object {
    internal const val SEARCH_RESULT_LIMIT = 50
    internal const val UNDECIDED_ARTISTS_LIMIT = 200
    internal const val SHALLOW_ARTISTS_LIMIT = 200
    private val ASSUMPTION_STATUSES = setOf(ArtistSyncStatus.SYNC_ASSUMPTION, ArtistSyncStatus.SHALLOW_ASSUMPTION)
    private val SHALLOW_STATUSES = setOf(ArtistSyncStatus.SHALLOW)
  }
}
