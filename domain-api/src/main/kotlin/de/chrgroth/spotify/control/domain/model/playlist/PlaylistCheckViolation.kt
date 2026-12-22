package de.chrgroth.spotify.control.domain.model.playlist

/**
 * A single violation found by a playlist check. [id] is stable across repeated check runs for the same
 * underlying track/position so that a subset of violations can be selected for a fix.
 *
 * [releases] optionally explains the violation: for the "Track From Original Release" check all releases the song
 * exists on, ordered by release date. Empty for other checks and for violations stored before details existed.
 */
data class PlaylistCheckViolation(
  val id: String,
  val message: String,
  val releases: List<ViolationRelease> = emptyList(),
) {
  val hasReleases: Boolean get() = releases.isNotEmpty()
}

/**
 * One release of a song as seen by the original-release rules.
 *
 * @property albumType Spotify's album type as delivered ("album", "single", "compilation", ...).
 * @property classification the rank the rules derive from the album type and track count.
 * @property ineligibleReason why the release can never be a target, or `null` if it is eligible.
 * @property current the playlist track is on this release.
 * @property chosen a fix would replace the playlist track with the track on this release.
 */
data class ViolationRelease(
  val albumId: String,
  val title: String?,
  val releaseDate: String?,
  val albumType: String?,
  val classification: ReleaseClassification,
  val ineligibleReason: ReleaseIneligibleReason?,
  val current: Boolean,
  val chosen: Boolean,
)

/**
 * [DELUXE_ONLY]: a deluxe edition (reissue) of an album that is the only album or EP the song appears on (new material),
 * so it ranks as the album version of that song.
 */
enum class ReleaseClassification { ALBUM, EP, SINGLE, DELUXE_ONLY, OTHER, UNKNOWN }

enum class ReleaseIneligibleReason { LIVE, COMPILATION, REISSUE }
