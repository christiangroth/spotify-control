package de.chrgroth.spotify.control.domain.catalog.release

/**
 * Normalizes track titles so that different releases of the *same recording* compare equal, e.g.
 * "Hells Bells - Remastered 2003", "Hells Bells (2011 Remaster)" and "Hells Bells - Radio Edit" all become "hells bells".
 *
 * Only pure version suffixes are removed (remaster, radio/single/album edit or version, mono/stereo). Live versions
 * ("Song - Live", "Song (Live at Wacken)") are a different recording and keep their suffix, so they never match the
 * studio version. Suffixes are recognized after a dash (" - ", " – ") or in trailing parentheses/brackets.
 */
object TrackTitleNormalizer {

  private val VERSION_SUFFIX = Regex(
    "^(?:" +
      "(?:\\d{4}\\s+)?(?:digital(?:ly)?\\s+)?re-?master(?:ed)?(?:\\s+version)?(?:\\s+(?:in\\s+)?\\d{4})?(?:\\s+version)?" +
      "|radio\\s+edit|single\\s+edit|edit" +
      "|(?:single|album|radio)\\s+version" +
      "|(?:\\d{4}\\s+)?(?:mono|stereo)(?:\\s+version|\\s+mix)?" +
      ")$",
  )
  private val DASH_SUFFIX = Regex("\\s+[-–—]\\s+([^-–—]+)$")
  private val BRACKET_SUFFIX = Regex("\\s*[(\\[]([^()\\[\\]]+)[)\\]]$")
  private val WHITESPACE = Regex("\\s+")

  fun normalize(title: String): String {
    var current = title.trim().lowercase().replace(WHITESPACE, " ")
    while (true) {
      val stripped = stripVersionSuffix(current)
      if (stripped == current || stripped.isBlank()) return current
      current = stripped
    }
  }

  private fun stripVersionSuffix(title: String): String {
    listOf(DASH_SUFFIX, BRACKET_SUFFIX).forEach { pattern ->
      val match = pattern.find(title)
      if (match != null && VERSION_SUFFIX.matches(match.groupValues[1].trim())) {
        return title.substring(0, match.range.first).trim()
      }
    }
    return title
  }
}
