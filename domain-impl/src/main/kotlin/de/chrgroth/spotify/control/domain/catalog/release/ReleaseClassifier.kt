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

  /** Words marking a remaster, anniversary or reissue release (a subset of reissue markers). */
  private const val REMASTER_WORDS = """remaster\w*|anniversary|reissue\w*"""

  /** Words marking a re-release of an existing album; matched as whole words (prefix match for "remaster..."/"reissue..."). */
  private val REISSUE_MARKER = Regex(
    """\b(?:edition|live|alive|deluxe|expanded|bonus|revisited|redux|special|tour|$REMASTER_WORDS)\b""",
  )

  private val REMASTER_MARKER = Regex("""\b(?:$REMASTER_WORDS)\b""")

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

  /** Unambiguous reissue words, recognized from the title alone when they appear in a trailing bracket group or dash suffix. */
  private const val REISSUE_TITLE_WORDS =
    """edition|deluxe|expanded|bonus|special|tour|legacy|collector'?s|super\s+deluxe|$REMASTER_WORDS"""

  /**
   * Matches trailing bracket groups, dash suffixes, or "... Edition" endings containing one of [words]/[editionPrefixes],
   * so that ordinary titles ("Special", "Deluxe", "Anniversary") are not matched.
   */
  private fun trailingTitlePatterns(words: String, editionPrefixes: String): List<Regex> = listOf(
    Regex("""[(\[][^()\[\]]*\b(?:$words)\b[^()\[\]]*[)\]]$"""),
    Regex("""\s[-–—]\s+[^-–—]*\b(?:$words)\b[^-–—]*$"""),
    Regex("""\S\s+(?:$editionPrefixes)\s+edition$"""),
  )

  /**
   * Album titles that mark a reissue on their own, without another album with the base title in the catalog, e.g.
   * "Wrath (Deluxe Edition)", "Leftoverture (Expanded Edition)", "Meteora (Bonus Edition)", "Album - Remastered 2011" or
   * "Meteora 20th Anniversary Edition".
   */
  private val REISSUE_TITLE_PATTERNS = trailingTitlePatterns(
    words = REISSUE_TITLE_WORDS,
    editionPrefixes = """(?:\d+(?:st|nd|rd|th)\s+)?anniversary|deluxe|expanded|special|tour|bonus|collector'?s|limited|legacy|remaster\w*|reissue\w*""",
  )

  /**
   * Album titles that mark a remaster, anniversary edition or reissue on their own, e.g. "Clayman (Reissue 2014)",
   * "Album - Remastered 2011" or "Meteora 20th Anniversary Edition". Deluxe, bonus, special, expanded and tour editions
   * are excluded.
   */
  private val REMASTER_TITLE_PATTERNS = trailingTitlePatterns(
    words = REMASTER_WORDS,
    editionPrefixes = """(?:\d+(?:st|nd|rd|th)\s+)?anniversary|remaster\w*|reissue\w*""",
  )

  /** Track titles like "Song - Live", "Song (Live at Wacken)" or "Song [Live]". */
  private val LIVE_TRACK_MARKER = Regex("""(?:[-–—]\s*|[(\[]\s*)live\b""")

  private const val YEAR_ONLY_DATE_LENGTH = 4
  private const val YEAR_MONTH_DATE_LENGTH = 7
  private const val FULL_DATE_LENGTH = 10

  /**
   * Detects reissues (e.g. "Album (Deluxe Edition)", "Album (Live)", "Album Revisited") among an artist's albums: an
   * album counts as a reissue if its title alone marks it as one ([isReissueTitle]), or if its title contains the title
   * of another album in [otherAlbums] plus a reissue marker word.
   */
  fun isReissue(album: AppAlbum, otherAlbums: List<AppAlbum>): Boolean {
    val title = album.title?.lowercase() ?: return false
    if (isReissueTitle(title)) return true
    if (!REISSUE_MARKER.containsMatchIn(title)) return false
    return containsOtherAlbumTitle(title, album, otherAlbums)
  }

  /**
   * Detects remasters, anniversary editions and reissues (e.g. "Clayman (Reissue 2014)", "Album (Remastered 2011)",
   * "Album (20th Anniversary Edition)") as a subset of reissues: by title alone ([isRemasterTitle]), or if the title
   * contains another album's title in [otherAlbums] plus a remaster/anniversary/reissue marker word. Deluxe, bonus,
   * special, expanded, tour and revisited editions are not remasters.
   */
  fun isRemaster(album: AppAlbum, otherAlbums: List<AppAlbum>): Boolean {
    val title = album.title?.lowercase() ?: return false
    if (isRemasterTitle(title)) return true
    if (!REMASTER_MARKER.containsMatchIn(title)) return false
    return containsOtherAlbumTitle(title, album, otherAlbums)
  }

  /** Whether the album title alone marks a reissue (see [REISSUE_TITLE_PATTERNS]). */
  fun isReissueTitle(title: String?): Boolean {
    val normalized = title?.lowercase()?.trim()?.replace(Regex("""\s+"""), " ") ?: return false
    return REISSUE_TITLE_PATTERNS.any { it.containsMatchIn(normalized) }
  }

  /** Whether the album title alone marks a remaster, anniversary edition or reissue (see [REMASTER_TITLE_PATTERNS]). */
  fun isRemasterTitle(title: String?): Boolean {
    val normalized = title?.lowercase()?.trim()?.replace(Regex("""\s+"""), " ") ?: return false
    return REMASTER_TITLE_PATTERNS.any { it.containsMatchIn(normalized) }
  }

  private fun containsOtherAlbumTitle(title: String, album: AppAlbum, otherAlbums: List<AppAlbum>): Boolean =
    otherAlbums.any { other ->
      other.id != album.id &&
        other.title?.lowercase()?.let { otherTitle -> otherTitle.isNotBlank() && title.contains(otherTitle) } == true
    }

  /** Whether a title marks a deluxe, bonus, special, expanded or tour edition eligible for its own new tracks. */
  fun isDeluxeEditionTitle(title: String?): Boolean {
    val normalized = title?.lowercase()?.trim()?.replace(Regex("""\s+"""), " ") ?: return false
    if (isRemasterTitle(normalized)) return false
    return Regex("""\b(?:deluxe|bonus|special|expanded|tour)\b""").containsMatchIn(normalized) && isReissueTitle(normalized)
  }
  /** Whether the album title alone marks a live release (see [LIVE_TITLE_PATTERNS]). */
  fun isLiveTitle(title: String?): Boolean {
    val normalized = title?.lowercase()?.trim() ?: return false
    return LIVE_TITLE_PATTERNS.any { it.containsMatchIn(normalized) }
  }

  /** Whether an individual track title marks a live recording (e.g. "Song - Live", "Song (Live at Wacken)"). */
  fun isLiveTrackTitle(title: String): Boolean =
    LIVE_TRACK_MARKER.containsMatchIn(title.lowercase())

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

  /** Whether the album has a well-formed release date that [compareReleaseDates] can order. */
  fun hasComparableReleaseDate(album: AppAlbum): Boolean = comparableDate(album) != null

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
