package de.chrgroth.spotify.control.domain.infra

import arrow.core.Either
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.DashboardStats
import de.chrgroth.spotify.control.domain.model.playback.DayCount
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.displayArtistName
import de.chrgroth.spotify.control.domain.model.playback.aggregation.DailyPlaybackSummary
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckStats
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.model.playback.RecentlyPlayedItem
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.`in`.catalog.CatalogBrowserPort
import de.chrgroth.spotify.control.domain.port.`in`.infra.DashboardPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playback.AppPlaybackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playback.PlaybackAggregationRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.AppPlaylistCheckRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.readmodel.DashboardViewRepositoryPort
import de.chrgroth.spotify.control.domain.user.CurrentUserResolver
import jakarta.enterprise.context.ApplicationScoped
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.eclipse.microprofile.context.ManagedExecutor

@ApplicationScoped
@Suppress("Unused")
class DashboardService(
  private val appPlaybackRepository: AppPlaybackRepositoryPort,
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appArtistRepository: AppArtistRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val aggregationRepository: PlaybackAggregationRepositoryPort,
  private val catalogBrowser: CatalogBrowserPort,
  private val playlistRepository: PlaylistRepositoryPort,
  private val playlistCheckRepository: AppPlaylistCheckRepositoryPort,
  private val currentUserResolver: CurrentUserResolver,
  private val managedExecutor: ManagedExecutor,
  private val dashboardViewRepository: DashboardViewRepositoryPort,
  @param:ConfigProperty(name = "dashboard.recently-played.limit")
  private val recentlyPlayedLimit: Int,
) : DashboardPort {

  override fun getStats(): DashboardStats =
    dashboardViewRepository.find() ?: DashboardStats.EMPTY

  override fun rebuildDashboardView() {
    dashboardViewRepository.save(buildStats())
  }

  override fun handle(event: DomainOutboxEvent.RebuildDashboardReadModel): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    rebuildDashboardView()
    return Unit.right()
  }

  private fun buildStats(): DashboardStats {
    currentUserResolver.userId() ?: return DashboardStats.EMPTY
    val dailyAggsFuture = managedExecutor.supplyAsync { fetchDailyAggregations() }
    val totalPlaybackEventsFuture = managedExecutor.supplyAsync { aggregationRepository.sumEventCount() }
    val playlistMetadataFuture = managedExecutor.supplyAsync { computePlaylistMetadata() }
    val playlistCheckStatsFuture = managedExecutor.supplyAsync { computePlaylistCheckStats() }
    val recentlyPlayedFuture = managedExecutor.supplyAsync { buildRecentlyPlayedTracks() }
    val catalogStatsFuture = managedExecutor.supplyAsync { catalogBrowser.getCatalogStats() }

    val dailyAggs = dailyAggsFuture.join()
    val playbackStats = buildPlaybackStats(dailyAggs, totalPlaybackEventsFuture.join())
    val playlistMetadata = playlistMetadataFuture.join()
    return DashboardStats(
      syncedPlaylists = playlistMetadata.syncedPlaylists,
      totalPlaylists = playlistMetadata.totalPlaylists,
      playlistCheckStats = playlistCheckStatsFuture.join(),
      totalPlaybackEvents = playbackStats.totalPlaybackEvents,
      playbackEventsLast30Days = playbackStats.playbackEventsLast30Days,
      playbackEventsPerDay = playbackStats.playbackEventsPerDay,
      recentlyPlayedTracks = recentlyPlayedFuture.join(),
      catalogStats = catalogStatsFuture.join(),
    )
  }

  override fun getPlaybackStats(): DashboardStats {
    currentUserResolver.userId() ?: return DashboardStats.EMPTY
    return buildPlaybackStats(fetchDailyAggregations(), aggregationRepository.sumEventCount())
  }

  override fun getPlaylistMetadata(): DashboardStats {
    currentUserResolver.userId() ?: return DashboardStats.EMPTY
    return computePlaylistMetadata()
  }

  override fun getRecentlyPlayed(): DashboardStats {
    currentUserResolver.userId() ?: return DashboardStats.EMPTY
    return DashboardStats.EMPTY.copy(recentlyPlayedTracks = buildRecentlyPlayedTracks())
  }

  override fun getPlaylistCheckStats(): DashboardStats =
    DashboardStats.EMPTY.copy(playlistCheckStats = computePlaylistCheckStats())

  override fun getCatalogStats(): DashboardStats =
    DashboardStats.EMPTY.copy(catalogStats = catalogBrowser.getCatalogStats())

  private fun statsDateRange(): Pair<LocalDate, LocalDate> {
    val today = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
    return (today - DatePeriod(days = STATS_DAYS - 1)) to today
  }

  private fun fetchDailyAggregations(): List<DailyPlaybackSummary> {
    val (from, to) = statsDateRange()
    return aggregationRepository.findDailySummaryByPeriodRange(from, to)
  }

  private fun buildPlaybackStats(dailyAggs: List<DailyPlaybackSummary>, total: Long): DashboardStats {
    val (_, today) = statsDateRange()
    val last30Days = dailyAggs.sumOf { it.eventCount }

    val countByDate = dailyAggs.associate { it.periodStart to it.eventCount }
    val allDays = ((STATS_DAYS - 1) downTo 0).map { today - DatePeriod(days = it) }
    val maxCount = countByDate.values.maxOrNull() ?: 1L
    val perDay = allDays.map { date ->
      val count = countByDate[date] ?: 0L
      DayCount(
        date = date,
        count = count,
        heightPercent = if (maxCount > 0) (count * 100 / maxCount).toInt() else 0,
        dateLabel = "%02d.%02d".format(date.day, date.month.ordinal + 1),
      )
    }
    return DashboardStats.EMPTY.copy(
      totalPlaybackEvents = total,
      playbackEventsLast30Days = last30Days,
      playbackEventsPerDay = perDay,
    )
  }

  private fun computePlaylistMetadata(): DashboardStats {
    val playlists = playlistRepository.findAll()
    val totalPlaylists = playlists.size.toLong()
    val syncedPlaylists = playlists.count { it.syncStatus == PlaylistSyncStatus.ACTIVE }.toLong()
    return DashboardStats.EMPTY.copy(
      syncedPlaylists = syncedPlaylists,
      totalPlaylists = totalPlaylists,
    )
  }

  private fun computePlaylistCheckStats(): PlaylistCheckStats {
    val totalChecksFuture = managedExecutor.supplyAsync { playlistCheckRepository.countAll() }
    val succeededChecksFuture = managedExecutor.supplyAsync { playlistCheckRepository.countSucceeded() }
    val totalChecks = totalChecksFuture.join()
    val succeededChecks = succeededChecksFuture.join()
    return PlaylistCheckStats(
      succeededChecks = succeededChecks,
      totalChecks = totalChecks,
      allSucceeded = totalChecks == 0L || succeededChecks == totalChecks,
    )
  }

  private fun buildRecentlyPlayedTracks(): List<RecentlyPlayedItem> {
    var fetchLimit = recentlyPlayedLimit
    while (true) {
      val recentPlaybackItems = appPlaybackRepository.findRecentlyPlayed(fetchLimit)
      val trackIds = recentPlaybackItems.map { it.trackId }.toSet()
      val trackMap = appTrackRepository.findByTrackIds(trackIds.map { TrackId(it) }.toSet()).associateBy { it.id.value }
      val albumIds = trackMap.values.mapNotNull { it.albumId }.toSet()
      val allArtistIds = trackMap.values.flatMap { it.allArtistIds() }.toSet()
      val albumMapFuture = managedExecutor.supplyAsync { appAlbumRepository.findByAlbumIds(albumIds).associateBy { it.id.value } }
      val artistMapFuture = managedExecutor.supplyAsync {
        appArtistRepository.findByArtistIds(allArtistIds.map { ArtistId(it) }.toSet()).associateBy { it.id.value }
      }
      val albumMap = albumMapFuture.join()
      val artistMap = artistMapFuture.join()
      val shallowArtistIds = artistMap.values
        .filter { it.syncStatus == ArtistSyncStatus.SHALLOW || it.syncStatus == ArtistSyncStatus.SHALLOW_ASSUMPTION }
        .map { it.id.value }
        .toSet()
      val filteredItems = recentPlaybackItems.filter { playback ->
        val artistId = trackMap[playback.trackId]?.artistId?.value
        artistId != null && artistId !in shallowArtistIds
      }

      // keep backfilling from further back in the playback history until the requested count is reached,
      // so filtering out shallow artists does not shrink the recently-played list shown on the dashboard
      val exhausted = recentPlaybackItems.size < fetchLimit
      if (filteredItems.size >= recentlyPlayedLimit || exhausted) {
        return filteredItems.take(recentlyPlayedLimit).map { playback ->
          val track = trackMap[playback.trackId]
          val trackArtistIds = track?.allArtistIds() ?: emptyList()
          val album = track?.albumId?.let { albumMap[it.value] }
          RecentlyPlayedItem(
            trackId = TrackId(playback.trackId),
            trackName = track?.title ?: playback.trackId,
            artistIds = trackArtistIds.map { ArtistId(it) },
            artistNames = trackArtistIds.mapNotNull { artistMap[it]?.artistName },
            playedAt = playback.playedAt,
            albumName = album?.title ?: track?.albumName,
            imageLink = album?.imageLink,
            durationSeconds = playback.secondsPlayed.takeIf { it > 0 },
          )
        }
      }

      fetchLimit *= 2
    }
  }

  companion object {
    private const val STATS_DAYS = 30
  }

  private fun AppTrack.allArtistIds(): List<String> = listOf(artistId.value) + additionalArtistIds.map { it.value }
}
