package de.chrgroth.spotify.control.domain.catalog.release

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class TrackTitleNormalizerTests {

  @ParameterizedTest
  @CsvSource(
    delimiter = '|',
    value = [
      "Hells Bells|hells bells",
      "  Hells   Bells |hells bells",
      "Hells Bells - Remastered 2003|hells bells",
      "Hells Bells - Remastered|hells bells",
      "Song - 2011 Remaster|song",
      "Song - 2015 Remastered Version|song",
      "Song - Remastered Version|song",
      "Song - Digital Remaster|song",
      "Song (Remastered)|song",
      "Song [2009 Remaster]|song",
      "Song (Remastered 2015)|song",
      "Song - Radio Edit|song",
      "Song - Edit|song",
      "Song (Radio Edit)|song",
      "Song - Single Version|song",
      "Song - Album Version|song",
      "Song - Mono|song",
      "Song - Stereo|song",
      "Song - Mono Version|song",
      "Song – Remastered 2003|song",
      "Song (Single Version) - 2011 Remaster|song",
    ],
  )
  fun `normalize strips version suffixes`(title: String, expected: String) {
    assertThat(TrackTitleNormalizer.normalize(title)).isEqualTo(expected)
  }

  @ParameterizedTest
  @CsvSource(
    delimiter = '|',
    value = [
      "Song - Live|song - live",
      "Song (Live at Wacken 2015)|song (live at wacken 2015)",
      "Song - Live / Remastered|song - live / remastered",
      "Song (Live) - Remastered 2003|song (live)",
      "Song - Acoustic|song - acoustic",
      "Song (feat. Someone)|song (feat. someone)",
      "Song - Demo|song - demo",
      "Edit|edit",
      "(Remastered)|(remastered)",
      "Hells Bells - Part 2|hells bells - part 2",
    ],
  )
  fun `normalize keeps live and other non-version suffixes`(title: String, expected: String) {
    assertThat(TrackTitleNormalizer.normalize(title)).isEqualTo(expected)
  }
}
