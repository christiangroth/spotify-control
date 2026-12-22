package de.chrgroth.spotify.control.domain.playlist

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.error.PlaylistFixError
import de.chrgroth.spotify.control.domain.infra.StatsInvalidator
import de.chrgroth.spotify.control.domain.playlist.check.PlaylistCheckRunner
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckDashboard
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckDashboardSummary
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import de.chrgroth.spotify.control.domain.port.out.playlist.AppPlaylistCheckRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.DashboardRefreshPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistCheckNotificationPort
import de.chrgroth.spotify.control.domain.port.out.readmodel.PlaylistCheckDashboardRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import de.chrgroth.spotify.control.domain.user.CurrentUserResolver
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Instance
import mu.KLogging
import org.eclipse.microprofile.context.ManagedExecutor
import java.util.concurrent.TimeUnit

@ApplicationScoped
@Suppress("Unused")
class PlaylistCheckService(
  private val checkRunners: Instance<PlaylistCheckRunner>,
  private val playlistRepository: PlaylistRepositoryPort,
  private val playlistCheckRepository: AppPlaylistCheckRepositoryPort,
  private val currentUserResolver: CurrentUserResolver,
  private val dashboardRefresh: DashboardRefreshPort,
  private val notification: PlaylistCheckNotificationPort,
  private val spotifyAccessToken: SpotifyAccessTokenPort,
  private val outboxPort: OutboxPort,
  private val playlistCheckDashboardRepository: PlaylistCheckDashboardRepositoryPort,
  private val meterRegistry: MeterRegistry,
  private val managedExecutor: ManagedExecutor,
  private val statsInvalidator: StatsInvalidator,
) : PlaylistCheckPort {

  @Volatile
  private var cachedPendingAlbumUpgradeCount = 0

  override fun handle(event: DomainOutboxEvent.RunPlaylistChecks): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    val playlist = playlistRepository.findByPlaylistId(event.playlistId)
    if (playlist == null) {
      logger.warn { "Playlist ${event.playlistId} not found, skipping checks" }
      return Unit.right()
    }

    val allPlaylistInfos = playlistRepository.findAll()
    val currentPlaylistInfo = allPlaylistInfos.find { it.spotifyPlaylistId == event.playlistId }

    val applicableRunners = checkRunners
      .filter { it.isApplicable(currentPlaylistInfo) }
      .filter { event.checkType == null || it.checkId == event.checkType }
    val results = applicableRunners
      .map { runner ->
        managedExecutor.supplyAsync {
          timedCheck(runner.checkId, event.playlistId) {
            runner.run(event.playlistId, playlist, currentPlaylistInfo, allPlaylistInfos)
          }
        }
      }
      .map { it.join() }

    results.forEach { check ->
      val previous = playlistCheckRepository.findByCheckId(check.checkId)
      playlistCheckRepository.save(check)
      notifyIfChanged(previous, check, currentPlaylistInfo?.name)
    }

    val totalViolations = results.sumOf { it.violations.size }
    val status = if (totalViolations == 0) "all passed" else "$totalViolations violation(s)"
    logger.info { "Ran playlist checks for playlist ${event.playlistId}: $status" }
    dashboardRefresh.notifyUserPlaylistChecks()
    outboxPort.enqueue(DomainOutboxEvent.RebuildPlaylistChecksDashboard())
    outboxPort.enqueue(DomainOutboxEvent.RebuildDashboardReadModel())
    return Unit.right()
  }

  override fun handle(event: DomainOutboxEvent.RebuildPlaylistChecksDashboard): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    rebuildCheckDashboard()
    return Unit.right()
  }

  override fun getCheckDashboard(): PlaylistCheckDashboard {
    val summary = playlistCheckDashboardRepository.find() ?: EMPTY_SUMMARY
    return PlaylistCheckDashboard(
      checks = summary.checks,
      playlistNameById = summary.playlistNameById,
      displayNames = getDisplayNames(),
      fixableCheckIds = getFixableCheckIds(),
    )
  }

  override fun rebuildCheckDashboard() {
    val summary = buildCheckDashboardSummary()
    playlistCheckDashboardRepository.save(summary)
    statsInvalidator.markPlaylistDirty()
    cachedPendingAlbumUpgradeCount = summary.checks.count { !it.succeeded && it.checkId.endsWith(":$ALBUM_UPGRADE_CHECK_ID") }
  }

  // Kept in memory and refreshed only when checks actually run (see rebuildCheckDashboard), instead of
  // re-reading the (potentially large) dashboard document from MongoDB on every PlaylistStatsCache tick.
  override fun pendingAlbumUpgradeCount(): Int = cachedPendingAlbumUpgradeCount

  private fun buildCheckDashboardSummary(): PlaylistCheckDashboardSummary {
    val playlistsFuture = managedExecutor.supplyAsync { playlistRepository.findAll() }
    val checksFuture = managedExecutor.supplyAsync { playlistCheckRepository.findAll() }
    val playlists = playlistsFuture.join()
    val activePlaylistIds = playlists.filter { it.syncStatus == PlaylistSyncStatus.ACTIVE }.map { it.spotifyPlaylistId }.toSet()
    val (checks, orphanedChecks) = checksFuture.join().partition { it.playlistId.value in activePlaylistIds }
    deleteOrphanedChecks(orphanedChecks)
    return PlaylistCheckDashboardSummary(
      playlistNameById = playlists.associateBy({ it.spotifyPlaylistId }, { it.name }),
      checks = checks,
    )
  }

  // Checks only run for ACTIVE playlists, so results of playlists that were removed from Spotify (or deactivated
  // before deactivation cleaned up checks) are never refreshed again and would show up without a playlist name forever.
  private fun deleteOrphanedChecks(orphanedChecks: List<AppPlaylistCheck>) {
    orphanedChecks.map { it.playlistId.value }.distinct().forEach { orphanedPlaylistId ->
      logger.info { "Deleting checks for playlist $orphanedPlaylistId which is no longer active" }
      playlistCheckRepository.deleteByPlaylistId(orphanedPlaylistId)
    }
  }

  override fun getDisplayNames(): Map<String, String> =
    checkRunners.associate { it.checkId to it.displayName }

  override fun getFixableCheckIds(): Set<String> =
    checkRunners.filter { it.canFix() }.map { it.checkId }.toSet()

  override fun enqueueFix(playlistId: String, checkType: String, violationIds: Set<String>): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return PlaylistFixError.PLAYLIST_NOT_FOUND.left()
    if (violationIds.isEmpty()) {
      return PlaylistFixError.NO_VIOLATIONS_SELECTED.left()
    }
    checkRunners.find { it.checkId == checkType && it.canFix() } ?: run {
      logger.warn { "No fix runner found for checkType $checkType" }
      return PlaylistFixError.FIX_NOT_FOUND.left()
    }
    playlistRepository.findByPlaylistId(playlistId) ?: run {
      logger.warn { "Playlist $playlistId not found" }
      return PlaylistFixError.PLAYLIST_NOT_FOUND.left()
    }
    logger.info { "Enqueueing fix '$checkType' for playlist $playlistId (${violationIds.size} violation(s) selected)" }
    outboxPort.enqueue(DomainOutboxEvent.FixPlaylistCheck(playlistId, checkType, violationIds))
    return Unit.right()
  }

  override fun enqueueRunAllChecks() {
    currentUserResolver.userId() ?: return
    val activePlaylistIds = playlistRepository.findAll()
      .filter { it.syncStatus == PlaylistSyncStatus.ACTIVE }
      .map { it.spotifyPlaylistId }
    logger.info { "Enqueueing playlist checks for ${activePlaylistIds.size} active playlist(s)" }
    activePlaylistIds.forEach { playlistId -> outboxPort.enqueue(DomainOutboxEvent.RunPlaylistChecks(playlistId)) }
  }

  override fun enqueueRunCheck(checkType: String) {
    currentUserResolver.userId() ?: return
    val activePlaylistIds = playlistRepository.findAll()
      .filter { it.syncStatus == PlaylistSyncStatus.ACTIVE }
      .map { it.spotifyPlaylistId }
    logger.info { "Enqueueing check '$checkType' for ${activePlaylistIds.size} active playlist(s)" }
    activePlaylistIds.forEach { playlistId -> outboxPort.enqueue(DomainOutboxEvent.RunPlaylistChecks(playlistId, checkType)) }
  }

  override fun handle(event: DomainOutboxEvent.FixPlaylistCheck): Either<DomainError, Unit> {
    currentUserResolver.userId() ?: return Unit.right()
    // Fixes of a removed check (e.g. year-songs-in-all) may still be pending in the outbox; retrying them can never
    // succeed, so they are completed without effect instead of failing.
    val runner = checkRunners.find { it.checkId == event.checkType && it.canFix() } ?: run {
      logger.warn { "No fix runner found for checkType ${event.checkType}, ignoring fix for playlist ${event.playlistId}" }
      return Unit.right()
    }
    val playlist = playlistRepository.findByPlaylistId(event.playlistId) ?: run {
      logger.warn { "Playlist ${event.playlistId} not found" }
      return PlaylistFixError.PLAYLIST_NOT_FOUND.left()
    }
    val allPlaylistInfos = playlistRepository.findAll()
    val currentPlaylistInfo = allPlaylistInfos.find { it.spotifyPlaylistId == event.playlistId }
    val accessToken = spotifyAccessToken.getValidAccessToken()
    logger.info { "Running fix '${event.checkType}' for playlist ${event.playlistId}" }
    return runner.fix(accessToken, event.playlistId, playlist, currentPlaylistInfo, allPlaylistInfos, event.violationIds).also { result ->
      if (result.isRight()) {
        logger.info { "Fix '${event.checkType}' for playlist ${event.playlistId} completed, enqueueing re-check" }
        outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(event.playlistId))
      }
    }
  }

  private fun notifyIfChanged(previous: AppPlaylistCheck?, current: AppPlaylistCheck, playlistName: String?) {
    if (previous == null) {
      if (!current.succeeded) {
        notification.notifyViolationsChanged(current, playlistName, previousViolationCount = null)
      }
      return
    }
    if (!previous.succeeded && current.succeeded) {
      notification.notifyCheckPassed(current, playlistName)
    } else if (!previous.succeeded && !current.succeeded && previous.violationKeys() != current.violationKeys()) {
      notification.notifyViolationsChanged(current, playlistName, previousViolationCount = previous.violations.size)
    }
  }

  // Release details are explanatory only: a changed catalog (or details missing on checks stored earlier) must not notify.
  private fun AppPlaylistCheck.violationKeys() = violations.map { it.id to it.message }

  private fun <T> timedCheck(checkId: String, playlistId: String, block: () -> T): T {
    val startNs = System.nanoTime()
    val result = block()
    val durationNs = System.nanoTime() - startNs
    Timer.builder("playlist.check")
      .tag("checkId", checkId)
      .tag("playlistId", playlistId)
      .register(meterRegistry)
      .record(durationNs, TimeUnit.NANOSECONDS)
    return result
  }

  companion object : KLogging() {
    private val EMPTY_SUMMARY = PlaylistCheckDashboardSummary(checks = emptyList(), playlistNameById = emptyMap())
    private const val ALBUM_UPGRADE_CHECK_ID = "track-from-latest-release"
  }
}
