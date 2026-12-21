package de.chrgroth.spotify.control.domain.playlist.check

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.playlist.AppPlaylistCheck
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistCheckViolation
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistId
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
    val violations = findViolations(playlist).map { PlaylistCheckViolation(id = it.id, message = it.message) }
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
    // Process in reverse position order so earlier positions are unaffected by later replacements
    violations.sortedByDescending { it.position }.forEach { violation ->
      val result = spotifyPlaylist.replacePlaylistTrack(
        accessToken, playlistId,
        violation.oldTrackId, violation.newTrackId, violation.position,
      )
      result.onLeft { error ->
        logger.error { "Failed to replace track at position ${violation.position} in playlist $playlistId" }
        return error.left()
      }
      meterRegistry.counter("app.playlist.album_upgrades_applied", "playlistId", playlistId).increment()
    }
    return Unit.right()
  }

  private fun findViolations(playlist: Playlist): List<TrackViolation> {
    if (playlist.tracks.isEmpty()) return emptyList()

    val playlistTrackIds = playlist.tracks.map { it.trackId }.toSet()
    val currentTracksById = appTrackRepository.findByTrackIds(playlistTrackIds).associateBy { it.id }

    val artistIds = playlist.tracks.mapNotNull { currentTracksById[it.trackId]?.artistId }.toSet()
    // One batched query per collection instead of one findByArtistId/findByAlbumId round-trip per artist/album: the
    // per-album loop issued thousands of queries per check run (~7.5k app_track.findByAlbumId calls in 3h in production).
    val albumsGroupedByArtistId = appAlbumRepository.findByArtistIds(artistIds).filter { it.artistId != null }.groupBy { it.artistId!! }
    val albumsByArtistId: Map<ArtistId, List<AppAlbum>> = artistIds.associateWith { albumsGroupedByArtistId[it].orEmpty() }

    val allAlbumIds = albumsByArtistId.values.flatten().map { it.id }.toSet()
    val tracksGroupedByAlbumId = appTrackRepository.findByAlbumIds(allAlbumIds).filter { it.albumId != null }.groupBy { it.albumId!! }
    val catalog = ReleaseCatalog(albumsByArtistId, tracksGroupedByAlbumId)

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
   * releases are never a target (see [Release.neverTarget]); among the rest the highest [Release.rank] wins
   * (album > EP > single), then the earliest release date. No violation if nothing eligible exists (e.g. a song only on
   * a deluxe edition), if the current track's release is eligible and ties with the winner, if it has the winner's
   * normalized title and rank (duplicate album ids), or if it is a live release (the original of that live recording).
   */
  private fun buildViolation(position: Int, currentTrack: AppTrack, catalog: ReleaseCatalog): TrackViolation? {
    val currentRelease = currentTrack.albumId?.let { catalog.release(it) }

    // A track on a live release is the original release of that live recording. Other live versions with the same
    // title (e.g. "Song - Live" bonus tracks on a studio album) are usually different recordings, and live releases are
    // never a target, so there is nothing to upgrade to.
    if (currentRelease?.live ?: ReleaseClassifier.isLiveTitle(currentTrack.albumName)) return null

    val discoveredCandidates = catalog.candidates(currentTrack.artistId, TrackTitleNormalizer.normalize(currentTrack.title))

    // Seed the current track's own album directly: it may be missing from discoveredCandidates if the
    // album's track listing hasn't picked it up yet, which would otherwise let a reissue win by default.
    val candidates = if (currentRelease != null && discoveredCandidates.none { it.track.id == currentTrack.id }) {
      discoveredCandidates + Candidate(currentTrack, currentRelease)
    } else {
      discoveredCandidates
    }

    val best = candidates.filterNot { it.release.neverTarget }.reduceOrNull { a, b -> if (CANDIDATE_COMPARATOR.compare(b, a) < 0) b else a } ?: return null
    // An album with the same normalized title and rank as the winner counts as the winner itself (see Release.isDuplicateOf).
    val isAlreadyBest = best.release.album.id == currentTrack.albumId ||
      (currentRelease != null && !currentRelease.neverTarget && RELEASE_COMPARATOR.compare(currentRelease, best.release) == 0) ||
      (currentRelease != null && currentRelease.isDuplicateOf(best.release))

    val currentAlbumTitle = currentRelease?.album?.title
      ?: currentTrack.albumName
      ?: "Unknown Album"
    val artistName = currentTrack.artistName ?: "Unknown Artist"
    return TrackViolation(
      position = position,
      oldTrackId = currentTrack.id.value,
      newTrackId = best.track.id.value,
      message = "$artistName – ${currentTrack.title} ($currentAlbumTitle → ${best.release.album.title ?: "Unknown Album"})",
    ).takeUnless { isAlreadyBest }
  }

  /** Per-run lookup over the batch-loaded catalog data; classifies each album and normalizes each title only once. */
  private class ReleaseCatalog(
    private val albumsByArtistId: Map<ArtistId, List<AppAlbum>>,
    private val tracksByAlbumId: Map<AlbumId, List<AppTrack>>,
  ) {
    private val albumById: Map<AlbumId, AppAlbum> = albumsByArtistId.values.flatten().associateBy { it.id }
    private val releaseByAlbumId = HashMap<AlbumId, Release>()
    private val candidatesByArtistId = HashMap<ArtistId, Map<String, List<Candidate>>>()

    fun release(albumId: AlbumId): Release? = albumById[albumId]?.let { releaseOf(it) }

    private fun releaseOf(album: AppAlbum): Release = releaseByAlbumId.getOrPut(album.id) { classify(album) }

    fun candidates(artistId: ArtistId, normalizedTitle: String): List<Candidate> =
      candidatesByArtistId.getOrPut(artistId) {
        albumsByArtistId[artistId].orEmpty()
          .flatMap { album -> tracksByAlbumId[album.id].orEmpty().map { track -> Candidate(track, releaseOf(album)) } }
          .groupBy { TrackTitleNormalizer.normalize(it.track.title) }
      }[normalizedTitle].orEmpty()

    private fun classify(album: AppAlbum): Release {
      val albumTracks = tracksByAlbumId[album.id].orEmpty()
      val live = ReleaseClassifier.isLiveTitle(album.title) ||
        albumTracks.count { LIVE_TRACK_MARKER.containsMatchIn(it.title.lowercase()) } * 2 > albumTracks.size
      val neverTarget = live ||
        album.type.equals(TYPE_COMPILATION, ignoreCase = true) ||
        ReleaseClassifier.isReissue(album, album.artistId?.let { albumsByArtistId[it] }.orEmpty())
      return Release(album, rank(album, albumTracks.size), neverTarget, live, normalizeAlbumTitle(album.title))
    }

    /** Case, whitespace and punctuation insensitive ("Absolution…" equals "absolution..."); `null` for untitled albums. */
    private fun normalizeAlbumTitle(title: String?): String? =
      title?.lowercase()?.replace(NON_ALPHANUMERIC, " ")?.trim()?.takeIf { it.isNotEmpty() }

    private fun rank(album: AppAlbum, knownTrackCount: Int): Int = when (album.type?.lowercase()) {
      TYPE_ALBUM -> RANK_ALBUM
      TYPE_EP -> RANK_EP
      TYPE_SINGLE -> if ((album.totalTracks ?: knownTrackCount) >= EP_MIN_TRACKS) RANK_EP else RANK_SINGLE
      else -> RANK_OTHER
    }
  }

  /**
   * @property rank album > EP > single > anything else.
   * @property neverTarget compilations, live releases and reissues (remaster, deluxe, revisited, ...) never replace
   * another version of a song, but are themselves replaced by the original.
   * @property live the album is a live release (by title, or most of its tracks are marked live).
   * @property normalizedTitle album title for detecting duplicate album ids of the same release.
   */
  private data class Release(val album: AppAlbum, val rank: Int, val neverTarget: Boolean, val live: Boolean, val normalizedTitle: String?) {
    /** Same normalized title and rank: Spotify lists the same album under several ids (regions, re-uploads with other dates). */
    fun isDuplicateOf(other: Release): Boolean = normalizedTitle != null && normalizedTitle == other.normalizedTitle && rank == other.rank
  }

  private data class Candidate(val track: AppTrack, val release: Release)

  private data class TrackViolation(
    val position: Int,
    val oldTrackId: String,
    val newTrackId: String,
    val message: String,
  ) {
    // Includes the position to disambiguate the same track appearing multiple times in a playlist.
    val id: String get() = "$oldTrackId@$position"
  }

  companion object : KLogging() {
    /**
     * Spotify has no "ep" album type: EPs are delivered as `album_type == "single"`. Spotify's own definition is that a
     * release with 4 to 6 tracks (or under 30 minutes) is an EP, so a single release with at least this many tracks
     * ranks as an EP.
     */
    const val EP_MIN_TRACKS = 4

    private const val TYPE_ALBUM = "album"
    private const val TYPE_EP = "ep"
    private const val TYPE_SINGLE = "single"
    private const val TYPE_COMPILATION = "compilation"

    private const val RANK_ALBUM = 3
    private const val RANK_EP = 2
    private const val RANK_SINGLE = 1
    private const val RANK_OTHER = 0

    /** Track titles like "Song - Live", "Song (Live at Wacken)" or "Song [Live]". */
    private val LIVE_TRACK_MARKER = Regex("(?:[-–—]\\s*|[(\\[]\\s*)live\\b")

    private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")

    /** Better release first: higher rank, then earlier release date (compared at the shared precision). */
    private val RELEASE_COMPARATOR = Comparator<Release> { a, b ->
      if (a.rank != b.rank) b.rank.compareTo(a.rank) else ReleaseClassifier.compareReleaseDates(a.album, b.album)
    }

    /** Like [RELEASE_COMPARATOR], with the album id as a deterministic tie-breaker. */
    private val CANDIDATE_COMPARATOR = Comparator<Candidate> { a, b ->
      RELEASE_COMPARATOR.compare(a.release, b.release).takeIf { it != 0 } ?: a.release.album.id.value.compareTo(b.release.album.id.value)
    }
  }
}
