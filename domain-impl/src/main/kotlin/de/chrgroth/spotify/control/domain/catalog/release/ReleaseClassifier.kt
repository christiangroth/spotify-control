package de.chrgroth.spotify.control.domain.catalog.release

import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

/**
 * Shared "what counts as a new release" heuristics (see #824 for planned improvements).
 *
 * [isReissue] is used both by [de.chrgroth.spotify.control.domain.playlist.check.TrackFromLatestReleaseCheckRunner]
 * (to keep a later reissue/live re-release from replacing the original release) and by the automatic "End of the
 * Road" challenger detection in [de.chrgroth.spotify.control.domain.playlist.SingularityService] (to avoid staging a
 * reissue as if it were a new song). Any change to it applies to both. [isLiveTitle] and [compareReleaseDates] are
 * currently only used by the playlist check.
 */
object ReleaseClassifier {

  /** Words marking a re-release of an existing album; matched as whole words (prefix match for "remaster..."/"reissue..."). */
  private val REISSUE_MARKER = Regex(
    """\b(?:edition|live|alive|deluxe|remaster\w*|anniversary|expanded|bonus|revisited|redux|reissue\w*|special|tour)\b""",
  )

  /**
   * Album titles that identify a live release on their own, without referring to another album, e.g.
   * "Live in Lockdown", "1000th Show Live", "Live And Loud 2009", "Album (Live)", "Unplugged". Kept conservative so
   * that studio albums like "Live Through This" are not matched.
   */
  private val LIVE_TITLE_PATTERNS = listOf(
    Regex("""\blive\s+(?:at|in|from|on)\b"""),
    Regex("""\blive$"""),
    Regex("""[(\[]\s*live\b"""),
    Regex("""[-–—:]\s*live\b"""),
    Regex("""\blive\b.*\b(?:19|20)\d{2}\b"""),
    Regex("""\bunplugged\b"""),
    Regex("""\bin\s+concert\b"""),
  )

  private const val YEAR_ONLY_DATE_LENGTH = 4
  private const val YEAR_MONTH_DATE_LENGTH = 7
  private const val FULL_DATE_LENGTH = 10

  /**
   * Detects reissues (e.g. "Album (Deluxe Edition)", "Album (Live)", "Album Revisited") among an artist's albums: an
   * album counts as a reissue of another album in [otherAlbums] if its title contains that other album's title plus a
   * reissue marker word.
   */
  fun isReissue(album: AppAlbum, otherAlbums: List<AppAlbum>): Boolean {
    val title = album.title?.lowercase() ?: return false
    if (!REISSUE_MARKER.containsMatchIn(title)) return false
    return otherAlbums.any { other ->
      other.id != album.id &&
        other.title?.lowercase()?.let { otherTitle -> otherTitle.isNotBlank() && title.contains(otherTitle) } == true
    }
  }

  /** Whether the album title alone marks a live release (see [LIVE_TITLE_PATTERNS]). */
  fun isLiveTitle(title: String?): Boolean {
    val normalized = title?.lowercase()?.trim() ?: return false
    return LIVE_TITLE_PATTERNS.any { it.containsMatchIn(normalized) }
  }

  /**
   * Compares two Spotify release dates at the coarsest precision both share, so "2001" vs "2001-08-21" is a tie
   * instead of the year-only date being padded to January 1st and wrongly treated as earlier. Missing or malformed
   * dates sort after known ones.
   */
  fun compareReleaseDates(a: AppAlbum, b: AppAlbum): Int {
    val dateA = comparableDate(a)
    val dateB = comparableDate(b)
    return when {
      dateA == null && dateB == null -> 0
      dateA == null -> 1
      dateB == null -> -1
      else -> {
        val length = minOf(dateA.length, dateB.length)
        dateA.take(length).compareTo(dateB.take(length))
      }
    }
  }

  /** The release date cut to its declared precision ("YYYY", "YYYY-MM" or "YYYY-MM-DD"), or `null` if unknown. */
  private fun comparableDate(album: AppAlbum): String? {
    val date = album.releaseDate?.takeIf { parseReleaseDate(it) != null } ?: return null
    val precisionLength = when (album.releaseDatePrecision?.lowercase()) {
      "year" -> YEAR_ONLY_DATE_LENGTH
      "month" -> YEAR_MONTH_DATE_LENGTH
      "day" -> FULL_DATE_LENGTH
      else -> date.length
    }
    return date.take(precisionLength)
  }

  /**
   * Parses a Spotify release date ("YYYY", "YYYY-MM" or "YYYY-MM-DD") into the [Instant] at the start of that
   * day (UTC), or `null` if [date] is missing or unparseable.
   */
  fun parseReleaseDate(date: String?): Instant? {
    if (date == null) return null
    val padded = when (date.length) {
      YEAR_ONLY_DATE_LENGTH -> "$date-01-01"
      YEAR_MONTH_DATE_LENGTH -> "$date-01"
      else -> date
    }
    return try {
      LocalDate.parse(padded).atStartOfDayIn(TimeZone.UTC)
    } catch (e: IllegalArgumentException) {
      null
    }
  }
}
