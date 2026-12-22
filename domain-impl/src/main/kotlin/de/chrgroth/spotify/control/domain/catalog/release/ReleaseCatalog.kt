package de.chrgroth.spotify.control.domain.catalog.release

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseClassification
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseIneligibleReason
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort

/**
 * Batch-loaded catalog view for deciding which release of a song is its *original* release (see
 * [de.chrgroth.spotify.control.domain.playlist.check.TrackFromLatestReleaseCheckRunner]): candidates are all tracks of
 * the same artist with the same normalized title ([TrackTitleNormalizer]); live, compilation and reissue releases are
 * never a target (see [Release.neverTarget]), except deluxe editions of songs that exist on no regular album or EP (see
 * [withDeluxeOnly]); among the rest the highest [Release.rank] wins (album > EP > single), then the earliest release
 * date. Classifies each album and normalizes each title only once.
 */
class ReleaseCatalog(
  private val albumsByArtistId: Map<ArtistId, List<AppAlbum>>,
  private val tracksByAlbumId: Map<AlbumId, List<AppTrack>>,
) {
  private val albumById: Map<AlbumId, AppAlbum> = albumsByArtistId.values.flatten().associateBy { it.id }
  private val releaseByAlbumId = HashMap<AlbumId, Release>()
  private val candidatesByArtistId = HashMap<ArtistId, Map<String, List<Candidate>>>()
  private val editionOfKnownAlbumByAlbumId = HashMap<AlbumId, Boolean>()

  fun release(albumId: AlbumId): Release? = albumById[albumId]?.let { releaseOf(it) }

  private fun releaseOf(album: AppAlbum): Release = releaseByAlbumId.getOrPut(album.id) { classify(album) }

  fun candidates(artistId: ArtistId, normalizedTitle: String): List<Candidate> =
    candidatesByArtistId.getOrPut(artistId) {
      albumsByArtistId[artistId].orEmpty()
        .flatMap { album -> tracksByAlbumId[album.id].orEmpty().map { track -> Candidate(track, releaseOf(album)) } }
        .groupBy { TrackTitleNormalizer.normalize(it.track.title) }
    }[normalizedTitle].orEmpty()

  /**
   * Song-specific view of the [candidates] of one song: if the song appears on a deluxe edition of an album but on no
   * regular album or EP, it is new material of that edition, so those editions count as the album version (eligible,
   * [Release.deluxeOnly]); the earliest one wins as usual. An edition only counts if its regular base album is in the
   * catalog (see [isEditionOfKnownAlbum]): only then is it known that the song is missing from the regular album, rather
   * than the regular album missing from Spotify. Otherwise, e.g. for remasters republishing the regular album,
   * [candidates] is returned unchanged.
   */
  fun withDeluxeOnly(candidates: List<Candidate>): List<Candidate> {
    if (candidates.any { !it.release.neverTarget && it.release.rank >= RANK_EP }) return candidates
    val editionAlbumIds = candidates.map { it.release }.filter { isEditionOfKnownAlbum(it) }.map { it.album.id }.toSet()
    if (editionAlbumIds.isEmpty()) return candidates
    return candidates.map { if (it.release.album.id in editionAlbumIds) it.copy(release = it.release.copy(ineligibleReason = null, deluxeOnly = true)) else it }
  }

  /**
   * An album-rank reissue whose title starts with the title of an eligible regular album of the same artist, e.g.
   * "Venom (Deluxe Edition)" next to "Venom".
   */
  private fun isEditionOfKnownAlbum(release: Release): Boolean {
    if (release.ineligibleReason != ReleaseIneligibleReason.REISSUE || release.rank != RANK_ALBUM) return false
    val editionTitle = release.normalizedTitle ?: return false
    return editionOfKnownAlbumByAlbumId.getOrPut(release.album.id) {
      release.album.artistId?.let { albumsByArtistId[it] }.orEmpty().any { other ->
        val base = other.takeIf { it.id != release.album.id }?.let { releaseOf(it) }?.takeIf { !it.neverTarget && it.rank == RANK_ALBUM }
        val baseTitle = base?.normalizedTitle
        baseTitle != null && editionTitle.startsWith("$baseTitle ")
      }
    }
  }

  /** The best eligible candidate (never-target releases excluded), or `null` if none is eligible. */
  fun best(candidates: List<Candidate>): Candidate? =
    candidates.filterNot { it.release.neverTarget }.reduceOrNull { a, b -> if (CANDIDATE_COMPARATOR.compare(b, a) < 0) b else a }

  /**
   * Picks the version to keep among several [versions] of the same song by the original-release rules: tracks on an
   * eligible release (not live, compilation or reissue) beat all others and are ordered like [best]; tracks without a
   * known or eligible release come last. Ties keep the order of [versions], so the first occurrence wins.
   */
  fun preferredVersion(versions: List<AppTrack>): AppTrack {
    require(versions.isNotEmpty()) { "versions must not be empty" }
    val eligible = versions.mapNotNull { track ->
      track.albumId?.let { release(it) }?.takeUnless { it.neverTarget }?.let { Candidate(track, it) }
    }
    return eligible.reduceOrNull { a, b -> if (RELEASE_COMPARATOR.compare(b.release, a.release) < 0) b else a }?.track ?: versions.first()
  }

  private fun classify(album: AppAlbum): Release {
    val albumTracks = tracksByAlbumId[album.id].orEmpty()
    val live = ReleaseClassifier.isLiveTitle(album.title) ||
      albumTracks.count { LIVE_TRACK_MARKER.containsMatchIn(it.title.lowercase()) } * 2 > albumTracks.size
    val compilation = album.type.equals(TYPE_COMPILATION, ignoreCase = true)
    val otherAlbums = album.artistId?.let { albumsByArtistId[it] }.orEmpty()
    val remaster = !live && !compilation && ReleaseClassifier.isRemaster(album, otherAlbums)
    val ineligibleReason = when {
      live -> ReleaseIneligibleReason.LIVE
      compilation -> ReleaseIneligibleReason.COMPILATION
      remaster || ReleaseClassifier.isReissue(album, otherAlbums) -> ReleaseIneligibleReason.REISSUE
      else -> null
    }
    return Release(album, rank(album, albumTracks.size), ineligibleReason, live, normalizeAlbumTitle(album.title), remaster = remaster)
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

  /**
   * @property rank album > EP > single > anything else.
   * @property ineligibleReason why the release is never a target, `null` if it is eligible (see [neverTarget]).
   * @property live the album is a live release (by title, or most of its tracks are marked live).
   * @property normalizedTitle album title for detecting duplicate album ids of the same release.
   * @property deluxeOnly a deluxe edition that is the album version of a song existing on no regular album or EP (see [withDeluxeOnly]).
   * @property remaster the album is a remaster, anniversary edition or reissue (not live or compilation); never a target, and tracks already on it stay there.
   */
  data class Release(
    val album: AppAlbum,
    val rank: Int,
    val ineligibleReason: ReleaseIneligibleReason?,
    val live: Boolean,
    val normalizedTitle: String?,
    val deluxeOnly: Boolean = false,
    val remaster: Boolean = false,
  ) {
    /**
     * Compilations, live releases and reissues (remaster, deluxe, revisited, ...) never replace another version of a
     * song; non-remaster reissues (e.g. deluxe, bonus, special, expanded, tour) are themselves replaced by the original,
     * while tracks on a remaster/anniversary reissue stay there.
     */
    val neverTarget: Boolean get() = ineligibleReason != null

    /** The rank as shown to the user. */
    val classification: ReleaseClassification
      get() = when {
        deluxeOnly -> ReleaseClassification.DELUXE_ONLY
        else -> rankClassification
      }

    private val rankClassification: ReleaseClassification
      get() = when (rank) {
        RANK_ALBUM -> ReleaseClassification.ALBUM
        RANK_EP -> ReleaseClassification.EP
        RANK_SINGLE -> ReleaseClassification.SINGLE
        else -> ReleaseClassification.OTHER
      }

    /** Same normalized title and rank: Spotify lists the same album under several ids (regions, re-uploads with other dates). */
    fun isDuplicateOf(other: Release): Boolean = normalizedTitle != null && normalizedTitle == other.normalizedTitle && rank == other.rank
  }

  data class Candidate(val track: AppTrack, val release: Release)

  companion object {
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
    val RELEASE_COMPARATOR = Comparator<Release> { a, b ->
      if (a.rank != b.rank) b.rank.compareTo(a.rank) else ReleaseClassifier.compareReleaseDates(a.album, b.album)
    }

    /** Like [RELEASE_COMPARATOR], with the album id as a deterministic tie-breaker. */
    private val CANDIDATE_COMPARATOR = Comparator<Candidate> { a, b ->
      RELEASE_COMPARATOR.compare(a.release, b.release).takeIf { it != 0 } ?: a.release.album.id.value.compareTo(b.release.album.id.value)
    }

    /**
     * Loads all albums of the artists of [tracks] and all their tracks, one batched query per collection instead of one
     * findByArtistId/findByAlbumId round-trip per artist/album (thousands of queries per check run otherwise).
     */
    fun load(tracks: Collection<AppTrack>, appAlbumRepository: AppAlbumRepositoryPort, appTrackRepository: AppTrackRepositoryPort): ReleaseCatalog {
      val artistIds = tracks.map { it.artistId }.toSet()
      val albumsGroupedByArtistId = appAlbumRepository.findByArtistIds(artistIds).filter { it.artistId != null }.groupBy { it.artistId!! }
      val albumsByArtistId: Map<ArtistId, List<AppAlbum>> = artistIds.associateWith { albumsGroupedByArtistId[it].orEmpty() }
      val allAlbumIds = albumsByArtistId.values.flatten().map { it.id }.toSet()
      val tracksGroupedByAlbumId = appTrackRepository.findByAlbumIds(allAlbumIds).filter { it.albumId != null }.groupBy { it.albumId!! }
      return ReleaseCatalog(albumsByArtistId, tracksGroupedByAlbumId)
    }
  }
}
