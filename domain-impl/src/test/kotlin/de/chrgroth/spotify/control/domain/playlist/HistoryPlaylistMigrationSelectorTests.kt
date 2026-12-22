package de.chrgroth.spotify.control.domain.playlist

import de.chrgroth.spotify.control.domain.catalog.release.ReleaseCatalog
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistoryPlaylistMigrationSelectorTests {

  private val artistA = ArtistId("artist-a")
  private val artistB = ArtistId("artist-b")

  private val albums = mutableListOf<AppAlbum>()
  private val appTracks = mutableListOf<AppTrack>()

  private fun album(id: String, type: String = "album", releaseDate: String = "2010-01-01", title: String = id, artistId: ArtistId = artistA) =
    AppAlbum(
      id = AlbumId(id),
      type = type,
      releaseDate = releaseDate,
      releaseDatePrecision = "day",
      title = title,
      artistId = artistId,
      lastSync = Instant.fromEpochMilliseconds(0),
    ).also { albums += it }

  private fun track(id: String, title: String, album: AppAlbum?, artistId: ArtistId = artistA) =
    AppTrack(
      id = TrackId(id),
      title = title,
      albumId = album?.id,
      albumName = album?.title,
      artistId = artistId,
      lastSync = Instant.fromEpochMilliseconds(0),
    ).also { appTracks += it }

  private fun pt(id: String, artistId: ArtistId = artistA) = PlaylistTrack(trackId = TrackId(id), artistIds = listOf(artistId), albumId = null)

  private fun select(source: List<PlaylistTrack>, year: List<PlaylistTrack> = emptyList(), history: List<PlaylistTrack> = emptyList()) =
    HistoryPlaylistMigrationSelector.select(
      sourceTracks = source,
      yearTracks = year,
      historyTracks = history,
      appTrackById = appTracks.associateBy { it.id },
      catalog = ReleaseCatalog(
        albumsByArtistId = albums.groupBy { it.artistId!! },
        tracksByAlbumId = appTracks.filter { it.albumId != null }.groupBy { it.albumId!! },
      ),
    )

  @Test
  fun `adds songs not in any year playlist in the order of all`() {
    val album = album("al")
    track("t1", "One", album)
    track("t2", "Two", album)
    track("t3", "Three", album)

    val result = select(source = listOf(pt("t3"), pt("t1"), pt("t2")), year = listOf(pt("t1")))

    assertThat(result.trackIdsToAdd.map { it.value }).containsExactly("t3", "t2")
    assertThat(result.sourceTracks).isEqualTo(3)
    assertThat(result.candidates).isEqualTo(2)
    assertThat(result.alreadyPresent).isZero()
  }

  @Test
  fun `compares by song so another version in a year playlist excludes the song`() {
    val single = album("single", type = "single", releaseDate = "2009-01-01")
    val lp = album("lp", releaseDate = "2010-01-01")
    track("t-single", "Song (Radio Edit)", single)
    track("t-album", "Song", lp)

    val result = select(source = listOf(pt("t-single")), year = listOf(pt("t-album")))

    assertThat(result.trackIdsToAdd).isEmpty()
    assertThat(result.candidates).isZero()
  }

  @Test
  fun `same title by another main artist is a different song`() {
    track("t-a", "Song", album("al-a"))
    track("t-b", "Song", album("al-b", artistId = artistB), artistId = artistB)

    val result = select(source = listOf(pt("t-a")), year = listOf(pt("t-b", artistB)))

    assertThat(result.trackIdsToAdd.map { it.value }).containsExactly("t-a")
  }

  @Test
  fun `adds only one version per song chosen by the original release rules`() {
    val single = album("single", type = "single", releaseDate = "2009-01-01")
    val lp = album("lp", releaseDate = "2010-01-01")
    val deluxe = album("lp-deluxe", releaseDate = "2015-01-01", title = "lp (Deluxe Edition)")
    track("t-single", "Song", single)
    track("t-album", "Song", lp)
    track("t-deluxe", "Song - Remastered", deluxe)
    track("t-other", "Other", lp)

    val result = select(source = listOf(pt("t-deluxe"), pt("t-single"), pt("t-other"), pt("t-album"), pt("t-single")))

    assertThat(result.trackIdsToAdd.map { it.value }).containsExactly("t-album", "t-other")
    assertThat(result.candidates).isEqualTo(2)
    assertThat(result.skippedVersions).isEqualTo(3)
  }

  @Test
  fun `keeps the first occurrence when no version is on an eligible release`() {
    val compilation = album("comp", type = "compilation")
    track("t1", "Song", compilation)
    track("t2", "Song", compilation)

    val result = select(source = listOf(pt("t2"), pt("t1")))

    assertThat(result.trackIdsToAdd.map { it.value }).containsExactly("t2")
  }

  @Test
  fun `tracks without catalog data are compared by track id`() {
    val result = select(source = listOf(pt("x1"), pt("x2"), pt("x1")), year = listOf(pt("x2")))

    assertThat(result.trackIdsToAdd.map { it.value }).containsExactly("x1")
    assertThat(result.candidates).isEqualTo(1)
    assertThat(result.skippedVersions).isEqualTo(1)
  }

  @Test
  fun `track in year playlist by id excludes it even without catalog data on that side`() {
    track("t1", "Song", album("al"))

    val result = select(source = listOf(pt("t1")), year = listOf(pt("t1")))

    assertThat(result.trackIdsToAdd).isEmpty()
  }

  @Test
  fun `is idempotent because songs already in the history playlist are skipped`() {
    val single = album("single", type = "single", releaseDate = "2009-01-01")
    val lp = album("lp")
    track("t-single", "Song", single)
    track("t-album", "Song", lp)
    track("t-new", "New", lp)
    val source = listOf(pt("t-single"), pt("t-album"), pt("t-new"))

    val first = select(source)
    val second = select(source, history = first.trackIdsToAdd.map { pt(it.value) })
    val partial = select(source, history = listOf(pt("t-single")))

    assertThat(first.trackIdsToAdd.map { it.value }).containsExactly("t-album", "t-new")
    assertThat(second.trackIdsToAdd).isEmpty()
    assertThat(second.alreadyPresent).isEqualTo(2)
    assertThat(partial.trackIdsToAdd.map { it.value }).containsExactly("t-new")
    assertThat(partial.alreadyPresent).isEqualTo(1)
  }
}
