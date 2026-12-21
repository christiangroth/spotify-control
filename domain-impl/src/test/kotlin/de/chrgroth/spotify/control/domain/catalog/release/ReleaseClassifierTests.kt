package de.chrgroth.spotify.control.domain.catalog.release

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ReleaseClassifierTests {

  private fun album(id: String, title: String?, releaseDate: String? = null, precision: String? = null) = AppAlbum(
    id = AlbumId(id),
    title = title,
    releaseDate = releaseDate,
    releaseDatePrecision = precision,
    lastSync = Instant.fromEpochMilliseconds(0),
  )

  @ParameterizedTest
  @ValueSource(
    strings = [
      "Album (Deluxe Edition)", "Album (Live)", "Album Revisited", "Album Redux", "Album (Remastered 2015)", "Album (Expanded)",
      "Album (20th Anniversary)", "Album (Special Edition)", "Album (Tour Edition)", "Album Alive", "Album (Reissue)", "Album (Bonus Track Version)",
    ],
  )
  fun `isReissue detects re-releases of another album`(title: String) {
    assertThat(ReleaseClassifier.isReissue(album("reissue", title), listOf(album("original", "Album")))).isTrue()
  }

  @Test
  fun `isReissue ignores marker words without reference to another album`() {
    assertThat(ReleaseClassifier.isReissue(album("a", "Deluxe"), listOf(album("b", "Other Album")))).isFalse()
  }

  @Test
  fun `isReissue ignores albums containing another title without a marker word`() {
    assertThat(ReleaseClassifier.isReissue(album("a", "Toxicity II"), listOf(album("b", "Toxicity")))).isFalse()
  }

  @Test
  fun `isReissue matches markers as whole words only`() {
    assertThat(ReleaseClassifier.isReissue(album("a", "Oliver Specialist"), listOf(album("b", "Oliver")))).isFalse()
  }

  @Test
  fun `isReissue ignores the album itself`() {
    val deluxe = album("a", "Album (Deluxe)")
    assertThat(ReleaseClassifier.isReissue(deluxe, listOf(deluxe))).isFalse()
  }

  @ParameterizedTest
  @ValueSource(
    strings = [
      "Live in Lockdown", "1000th Show Live", "Live And Loud 2009", "Live at Wacken", "Album (Live)", "Album [Live]", "Album - Live",
      "Alive From The Roundhouse - Live", "MTV Unplugged", "In Concert",
    ],
  )
  fun `isLiveTitle detects live releases`(title: String) {
    assertThat(ReleaseClassifier.isLiveTitle(title)).isTrue()
  }

  @ParameterizedTest
  @ValueSource(strings = ["Live Through This", "Live to Win", "Blackwater Park", "Alive", "Deliverance", "Oliver"])
  fun `isLiveTitle ignores studio album titles`(title: String) {
    assertThat(ReleaseClassifier.isLiveTitle(title)).isFalse()
  }

  @Test
  fun `isLiveTitle is false for missing titles`() {
    assertThat(ReleaseClassifier.isLiveTitle(null)).isFalse()
  }

  @Test
  fun `compareReleaseDates orders full dates`() {
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-01-01"), album("b", null, "2001-01-02"))).isNegative()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-01-02"), album("b", null, "2001-01-01"))).isPositive()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-01-01"), album("b", null, "2001-01-01"))).isZero()
  }

  @Test
  fun `compareReleaseDates compares at the shared precision`() {
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001", "year"), album("b", null, "2001-08-21", "day"))).isZero()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-08", "month"), album("b", null, "2001-08-21"))).isZero()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2000", "year"), album("b", null, "2001-08-21"))).isNegative()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-01-01", "year"), album("b", null, "2001-08-21"))).isZero()
  }

  @Test
  fun `compareReleaseDates sorts missing or malformed dates last`() {
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, null), album("b", null, "2001-01-01"))).isPositive()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, "2001-01-01"), album("b", null, "garbage"))).isNegative()
    assertThat(ReleaseClassifier.compareReleaseDates(album("a", null, null), album("b", null, null))).isZero()
  }
}
