package de.chrgroth.spotify.control.domain.playlist

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.playlist.HistoryToYearPlaylistsSelector.YearPlaylist
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistoryToYearPlaylistsSelectorTests {

  private fun track(id: String, album: String?, artist: String = "a") = PlaylistTrack(TrackId(id), listOf(ArtistId(artist)), album?.let { AlbumId(it) })

  private fun appTrack(id: String, title: String, artist: String = "a") =
    AppTrack(id = TrackId(id), title = title, artistId = ArtistId(artist), lastSync = Instant.fromEpochMilliseconds(0))

  private val releaseYears = mapOf(AlbumId("old") to 2016, AlbumId("y17") to 2017, AlbumId("y18") to 2018, AlbumId("y19") to 2019, AlbumId("y25") to 2025)

  private fun select(history: List<PlaylistTrack>, years: List<YearPlaylist>, appTracks: List<AppTrack> = emptyList()) =
    HistoryToYearPlaylistsSelector.select(history, 2017, years, releaseYears, appTracks.associateBy { it.id })

  @Test
  fun `moves only songs released after the history year that have a year playlist`() {
    val history = listOf(track("t16", "old"), track("t17", "y17"), track("t18", "y18"), track("t19", "y19"), track("t25", "y25"), track("tx", null))
    val moves = select(history, listOf(YearPlaylist("p18", 2018, emptyList()), YearPlaylist("p19", 2019, emptyList())))

    assertThat(moves).containsExactly(
      HistoryToYearPlaylistsSelector.YearMove("p18", 2018, listOf(TrackId("t18")), listOf(TrackId("t18"))),
      HistoryToYearPlaylistsSelector.YearMove("p19", 2019, listOf(TrackId("t19")), listOf(TrackId("t19"))),
    )
  }

  @Test
  fun `does not add songs already on the year playlist by track id or as another version`() {
    val history = listOf(track("same", "y18"), track("version", "y18"), track("new", "y18"))
    val year = YearPlaylist("p18", 2018, listOf(track("same", "y18"), track("other", "single")))
    val appTracks = listOf(appTrack("version", "Song (Remastered)"), appTrack("other", "Song"), appTrack("new", "New Song"))

    val move = select(history, listOf(year), appTracks).single()

    assertThat(move.trackIdsToRemove).containsExactly(TrackId("same"), TrackId("version"), TrackId("new"))
    assertThat(move.trackIdsToAdd).containsExactly(TrackId("new"))
  }

  @Test
  fun `adds only one version when the history holds a song twice`() {
    val history = listOf(track("v1", "y18"), track("v2", "y18"), track("v1", "y18"))
    val appTracks = listOf(appTrack("v1", "Song"), appTrack("v2", "Song - Single Version"))

    val move = select(history, listOf(YearPlaylist("p18", 2018, emptyList())), appTracks).single()

    assertThat(move.trackIdsToRemove).containsExactly(TrackId("v1"), TrackId("v2"))
    assertThat(move.trackIdsToAdd).containsExactly(TrackId("v1"))
  }
}
