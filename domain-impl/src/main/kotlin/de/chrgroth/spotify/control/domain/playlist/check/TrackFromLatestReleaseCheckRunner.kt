package de.chrgroth.spotify.control.domain.playlist.check

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckViolation
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistId
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseClassification
import de.chrgroth.spotify.control.domain.model.playlist.ViolationRelease
import de.chrgroth.spotify.control.domain.catalog.release.ReleaseCatalog
import de.chrgroth.spotify.control.domain.catalog.release.ReleaseClassifier
import de.chrgroth.spotify.control.domain.catalog.release.TrackTitleNormalizer
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import io.micrometer.core.instrument.MeterRegistry
import jakarta.enterprise.context.ApplicationScoped
import mu.KLogging
import kotlin.time.Clock

@ApplicationScoped
@Suppress("Unused")
class TrackFromLatestReleaseCheckRunner(
  private val appTrackRepository: AppTrackRepositoryPort,
  private val appAlbumRepository: AppAlbumRepositoryPort,
  private val spotifyPlaylist: SpotifyPlaylistPort,
  private val meterRegistry: MeterRegistry,
) : PlaylistCheckRunner {

  override val checkId = "track-from-latest-release"
  override val displayName = "Track From Original Release"

  override fun run(
    playlistId: String,
    playlist: Playlist,
    currentPlaylistInfo: PlaylistInfo?,
    allPlaylistInfos: List<PlaylistInfo>,
  ): AppPlaylistCheck {
    val violations = findViolations(playlist).map { PlaylistCheckViolation(id = it.id, message = it.message, releases = it.releases) }
    return AppPlaylistCheck(
      checkId = "$playlistId:$checkId",
      playlistId = PlaylistId(playlistId),
      lastCheck = Clock.System.now(),
      succeeded = violations.isEmpty(),
      violations = violations,
    )
  }

  override fun canFix(): Boolean = true

  override fun fix(
    accessToken: AccessToken,
    playlistId: String,
    playlist: Playlist,
    currentPlaylistInfo: PlaylistInfo?,
    allPlaylistInfos: List<PlaylistInfo>,
    selectedViolationIds: Set<String>,
  ): Either<DomainError, Unit> {
    val violations = findViolations(playlist).filter { it.id in selectedViolationIds }
    if (violations.isEmpty()) {
      return Unit.right()
    }
    logger.info { "Replacing ${violations.size} outdated track(s) in playlist $playlistId" }
    // Spotify can only remove a track by URI, i.e. all of its occurrences at once, so every occurrence of an outdated
    // track is replaced, also ones that were not selected.
    val replacements = violations.associate { it.oldTrackId to it.newTrackId }
    spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, replacements).onLeft { error ->
      logger.error { "Failed to replace ${replacements.size} outdated track(s) in playlist $playlistId: ${error.code}" }
      return error.left()
    }
    meterRegistry.counter("app.playlist.album_upgrades_applied", "playlistId", playlistId).increment(violations.size.toDouble())
    return Unit.right()
  }

  private fun findViolations(playlist: Playlist): List<TrackViolation> {
    if (playlist.tracks.isEmpty()) return emptyList()

    val playlistTrackIds = playlist.tracks.map { it.trackId }.toSet()
    val currentTracksById = appTrackRepository.findByTrackIds(playlistTrackIds).associateBy { it.id }
    val catalog = ReleaseCatalog.load(playlist.tracks.mapNotNull { currentTracksById[it.trackId] }, appAlbumRepository, appTrackRepository)

    return playlist.tracks
      .withIndex()
      .mapNotNull { (position, playlistTrack) ->
        val currentTrack = currentTracksById[playlistTrack.trackId] ?: return@mapNotNull null
        buildViolation(position, currentTrack, catalog)
      }
  }

  /**
   * Decides which release a playlist track should come from: the *original* release of the song. Candidates are all
   * tracks of the same artist with the same normalized title ([TrackTitleNormalizer]); live, compilation and reissue
   * releases are never a target (see [ReleaseCatalog.Release.neverTarget]), except that a deluxe edition is the album version
   * of a song that exists on no regular album or EP ([ReleaseCatalog.withDeluxeOnly]); among the rest the highest
   * [ReleaseCatalog.Release.rank] wins (album > EP > single), then the earliest release date. No violation if nothing
   * eligible exists, if the current track's release is eligible and ties with the winner, if it has the winner's
   * normalized title and rank (duplicate album ids), if it is a live release (the original of that live recording),
   * or if it is a remaster/anniversary reissue (tracks already on a remaster stay there).
   */
  private fun buildViolation(position: Int, currentTrack: AppTrack, catalog: ReleaseCatalog): TrackViolation? {
    val currentAlbumRelease = currentTrack.albumId?.let { catalog.release(it) }

    // A track on a live release is the original release of that live recording. Other live versions with the same
    // title (e.g. "Song - Live" bonus tracks on a studio album) are usually different recordings, and live releases are
    // never a target, so there is nothing to upgrade to.
    if (currentAlbumRelease?.live ?: ReleaseClassifier.isLiveTitle(currentTrack.albumName)) return null

    // Tracks on a remaster, anniversary edition or reissue stay there instead of moving back to the original album.
    if (currentAlbumRelease?.remaster ?: ReleaseClassifier.isRemasterTitle(currentTrack.albumName)) return null

    val discoveredCandidates = catalog.candidates(currentTrack.artistId, TrackTitleNormalizer.normalize(currentTrack.title))

    // Seed the current track's own album directly: it may be missing from discoveredCandidates if the
    // album's track listing hasn't picked it up yet, which would otherwise let a reissue win by default.
    val seededCandidates = if (currentAlbumRelease != null && discoveredCandidates.none { it.track.id == currentTrack.id }) {
      discoveredCandidates + ReleaseCatalog.Candidate(currentTrack, currentAlbumRelease)
    } else {
      discoveredCandidates
    }
    val candidates = catalog.withDeluxeOnly(seededCandidates)
    // The current release as seen for this song: a deluxe edition may be eligible for a deluxe-only song.
    val currentRelease = currentAlbumRelease?.let { release -> candidates.firstOrNull { it.release.album.id == release.album.id }?.release ?: release }

    val best = catalog.best(candidates) ?: return null
    // An album with the same normalized title and rank as the winner counts as the winner itself (see Release.isDuplicateOf).
    val isAlreadyBest = best.release.album.id == currentTrack.albumId ||
      (currentRelease != null && !currentRelease.neverTarget && ReleaseCatalog.RELEASE_COMPARATOR.compare(currentRelease, best.release) == 0) ||
      (currentRelease != null && currentRelease.isDuplicateOf(best.release))

    val currentAlbumTitle = currentRelease?.album?.title
      ?: currentTrack.albumName
      ?: "Unknown Album"
    val artistName = currentTrack.artistName ?: "Unknown Artist"
    if (isAlreadyBest) return null
    return TrackViolation(
      position = position,
      oldTrackId = currentTrack.id.value,
      newTrackId = best.track.id.value,
      message = "$artistName – ${currentTrack.title} ($currentAlbumTitle → ${best.release.album.title ?: "Unknown Album"})",
      releases = releasesOf(candidates, currentTrack, best),
    )
  }

  /**
   * All releases the song exists on, newest first (unknown dates last), each marked as current and/or chosen, so the
   * user can follow why [best] was picked. Purely descriptive: does not influence which target is chosen.
   */
  private fun releasesOf(candidates: List<ReleaseCatalog.Candidate>, currentTrack: AppTrack, best: ReleaseCatalog.Candidate): List<ViolationRelease> {
    val releases = candidates.map { it.release }.distinctBy { it.album.id }
      .sortedWith(
        compareBy<ReleaseCatalog.Release> { !ReleaseClassifier.hasComparableReleaseDate(it.album) }
          .then { a, b -> ReleaseClassifier.compareReleaseDates(b.album, a.album) }
          .thenBy { it.album.id.value },
      )
      .map { release ->
        ViolationRelease(
          albumId = release.album.id.value,
          title = release.album.title,
          releaseDate = release.album.releaseDate,
          albumType = release.album.type,
          classification = release.classification,
          ineligibleReason = release.ineligibleReason,
          current = release.album.id == currentTrack.albumId,
          chosen = release.album.id == best.release.album.id,
        )
      }
    // The current track's album is not in the catalog (not synced yet): still show where the track comes from.
    val unknownCurrent = currentTrack.albumId?.takeIf { albumId -> releases.none { it.current } }?.let { albumId ->
      ViolationRelease(
        albumId = albumId.value,
        title = currentTrack.albumName,
        releaseDate = null,
        albumType = null,
        classification = ReleaseClassification.UNKNOWN,
        ineligibleReason = null,
        current = true,
        chosen = false,
      )
    }
    return releases + listOfNotNull(unknownCurrent)
  }

  private data class TrackViolation(
    val position: Int,
    val oldTrackId: String,
    val newTrackId: String,
    val message: String,
    val releases: List<ViolationRelease>,
  ) {
    // Includes the position to disambiguate the same track appearing multiple times in a playlist.
    val id: String get() = "$oldTrackId@$position"
  }

  companion object : KLogging()
}
