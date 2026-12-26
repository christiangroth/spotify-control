package de.chrgroth.spotify.control.domain.playlist.check

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import de.chrgroth.spotify.control.domain.error.PlaylistFixError
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseClassification
import de.chrgroth.spotify.control.domain.model.playlist.ReleaseIneligibleReason
import de.chrgroth.spotify.control.domain.model.playlist.ViolationRelease
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TrackFromLatestReleaseCheckRunnerTests {

  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val spotifyPlaylist: SpotifyPlaylistPort = mockk()
  private val meterRegistry = SimpleMeterRegistry()
  private val runner = TrackFromLatestReleaseCheckRunner(appTrackRepository, appAlbumRepository, spotifyPlaylist, meterRegistry)

  private val accessToken = AccessToken("token")
  private val playlistId = "playlist-1"
  private val artistId = ArtistId("artist-1")

  private val albumsByArtist = mutableMapOf<ArtistId, List<AppAlbum>>()
  private val tracksByAlbum = mutableMapOf<AlbumId, List<AppTrack>>()

  init {
    every { appAlbumRepository.findByArtistIds(any()) } answers { firstArg<Set<ArtistId>>().flatMap { albumsByArtist[it].orEmpty() } }
    every { appTrackRepository.findByAlbumIds(any()) } answers { firstArg<Set<AlbumId>>().flatMap { tracksByAlbum[it].orEmpty() } }
  }

  private fun buildPlaylistTrack(trackId: String, albumId: String? = null) = PlaylistTrack(
    trackId = TrackId(trackId),
    artistIds = listOf(artistId),
    albumId = albumId?.let { AlbumId(it) },
  )

  private fun buildAppTrack(trackId: String, title: String, albumId: String? = null, artistName: String? = "Artist A") = AppTrack(
    id = TrackId(trackId),
    title = title,
    albumId = albumId?.let { AlbumId(it) },
    artistId = artistId,
    artistName = artistName,
    lastSync = Instant.fromEpochMilliseconds(0),
  )

  private fun buildAppAlbum(
    albumId: String,
    type: String? = "album",
    releaseDate: String? = "2020-01-01",
    title: String? = albumId,
    totalTracks: Int? = null,
    releaseDatePrecision: String? = null,
  ) = AppAlbum(
    id = AlbumId(albumId),
    type = type,
    releaseDate = releaseDate,
    releaseDatePrecision = releaseDatePrecision,
    totalTracks = totalTracks,
    title = title,
    artistId = artistId,
    lastSync = Instant.fromEpochMilliseconds(0),
  )

  private fun buildPlaylist(vararg tracks: PlaylistTrack) = Playlist(
    spotifyPlaylistId = playlistId,
    tracks = tracks.toList(),
  )

  @Test
  fun `run returns no violations for empty playlist`() {
    val result = runner.run(playlistId, buildPlaylist(), null, emptyList())

    assertThat(result.succeeded).isTrue()
    assertThat(result.violations.map { it.message }).isEmpty()
  }

  @Test
  fun `run returns no violations when track has only one candidate`() {
    val track = buildPlaylistTrack("t1", "album-1")
    val appTrack = buildAppTrack("t1", "Song A", "album-1")
    val album = buildAppAlbum("album-1")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"))) } returns listOf(appTrack)
    albumsByArtist[artistId] = listOf(album)
    tracksByAlbum[AlbumId("album-1")] = listOf(appTrack)

    val result = runner.run(playlistId, buildPlaylist(track), null, emptyList())

    assertThat(result.succeeded).isTrue()
    assertThat(result.violations.map { it.message }).isEmpty()
  }

  private fun givenCatalog(current: AppTrack, vararg releases: Pair<AppAlbum, List<AppTrack>>) {
    every { appTrackRepository.findByTrackIds(setOf(current.id)) } returns listOf(current)
    albumsByArtist[artistId] = releases.map { it.first }
    releases.forEach { (album, tracks) -> tracksByAlbum[album.id] = tracks }
  }

  private fun violationsFor(current: AppTrack): List<String> =
    runner.run(playlistId, buildPlaylist(buildPlaylistTrack(current.id.value, current.albumId?.value)), null, emptyList()).violations.map { it.message }

  @Test
  fun `run returns no violations when track is already on the original album`() {
    val current = buildAppTrack("t1", "Song A", "album-old")
    givenCatalog(
      current,
      buildAppAlbum("album-old", releaseDate = "2019-01-01", title = "Old Album") to listOf(current),
      buildAppAlbum("album-new", releaseDate = "2021-01-01", title = "New Album") to listOf(buildAppTrack("t2", "Song A", "album-new")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run prefers the earlier album over a later album with the same song`() {
    val current = buildAppTrack("t2", "Song A", "album-new")
    givenCatalog(
      current,
      buildAppAlbum("album-old", releaseDate = "2019-01-01", title = "Old Album") to listOf(buildAppTrack("t1", "Song A", "album-old")),
      buildAppAlbum("album-new", releaseDate = "2021-01-01", title = "New Album") to listOf(current),
    )

    val result = runner.run(playlistId, buildPlaylist(buildPlaylistTrack("t2", "album-new")), null, emptyList())

    assertThat(result.succeeded).isFalse()
    assertThat(result.violations.map { it.message }).containsExactly("Artist A – Song A (New Album → Old Album)")
    assertThat(result.violations.map { it.id }).containsExactly("t2@0")
    assertThat(result.checkId).isEqualTo("$playlistId:track-from-latest-release")
  }

  @Test
  fun `run replaces a single with the later album`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("album", releaseDate = "2020-01-01", title = "Debut") to listOf(buildAppTrack("t2", "Song A", "album")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Song A → Debut)")
  }

  @Test
  fun `run replaces a single with the later EP`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 2) to listOf(current),
      buildAppAlbum("ep", type = "single", releaseDate = "2019-06-01", title = "Songs - EP", totalTracks = 4) to listOf(buildAppTrack("t2", "Song A", "ep")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Song A → Songs - EP)")
  }

  @Test
  fun `run detects an EP from the known catalog tracks when total tracks are missing`() {
    val current = buildAppTrack("t1", "Song A", "single")
    val epTracks = listOf("Song A", "Song B", "Song C", "Song D").mapIndexed { i, title -> buildAppTrack("ep-$i", title, "ep") }
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A") to listOf(current),
      buildAppAlbum("ep", type = "single", releaseDate = "2019-06-01", title = "Songs") to epTracks,
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Song A → Songs)")
  }

  @Test
  fun `run treats a single release with three tracks as a single and prefers the earliest single`() {
    val current = buildAppTrack("t1", "Song A", "maxi")
    givenCatalog(
      current,
      buildAppAlbum("first", type = "single", releaseDate = "2018-01-01", title = "First Single", totalTracks = 1) to listOf(buildAppTrack("t2", "Song A", "first")),
      buildAppAlbum("maxi", type = "single", releaseDate = "2019-01-01", title = "Maxi Single", totalTracks = 3) to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Maxi Single → First Single)")
  }

  @Test
  fun `run replaces an EP with the later album`() {
    val current = buildAppTrack("t1", "Song A", "ep")
    givenCatalog(
      current,
      buildAppAlbum("ep", type = "single", releaseDate = "2019-01-01", title = "Songs Of The Dusk - EP", totalTracks = 5) to listOf(current),
      buildAppAlbum("album", releaseDate = "2021-01-01", title = "Full Album") to listOf(buildAppTrack("t2", "Song A", "album")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Songs Of The Dusk - EP → Full Album)")
  }

  @Test
  fun `run keeps a remastered track even when the original album is present`() {
    val current = buildAppTrack("t2", "Hells Bells - Remastered 2003", "remaster")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "1980-07-25", title = "Back In Black") to listOf(buildAppTrack("t1", "Hells Bells", "original")),
      buildAppAlbum("remaster", releaseDate = "2003-03-04", title = "Back In Black (Remastered)") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run keeps a track on a reissue edition even when the original album is present`() {
    val current = buildAppTrack("t2", "Only for the Weak", "reissue")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "2000-07-03", title = "Clayman") to listOf(buildAppTrack("t1", "Only for the Weak", "original")),
      buildAppAlbum("reissue", releaseDate = "2014-01-01", title = "Clayman (Reissue 2014)") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run keeps a track on an anniversary edition even when the original album is present`() {
    val current = buildAppTrack("t2", "Numb", "anniversary")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "2003-03-25", title = "Meteora") to listOf(buildAppTrack("t1", "Numb", "original")),
      buildAppAlbum("anniversary", releaseDate = "2023-04-07", title = "Meteora (20th Anniversary Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run still replaces a compilation track even if the compilation title says remastered`() {
    val current = buildAppTrack("t2", "Song A", "hits")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "1997-05-20", title = "Original Album") to listOf(buildAppTrack("t1", "Song A", "original")),
      buildAppAlbum("hits", type = "compilation", releaseDate = "2015-01-01", title = "Greatest Hits (Remastered)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Greatest Hits (Remastered) → Original Album)")
  }

  @Test
  fun `run never replaces the original with a later remaster even if it is the only album`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "1990-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("best", releaseDate = "2010-01-01", title = "Song A (2010 Remaster)") to listOf(buildAppTrack("t2", "Song A - 2010 Remaster", "best")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run replaces a deluxe edition track with the standard edition`() {
    val current = buildAppTrack("t2", "Song A", "album-deluxe")
    givenCatalog(
      current,
      buildAppAlbum("album-original", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t1", "Song A", "album-original")),
      buildAppAlbum("album-deluxe", releaseDate = "2022-01-01", title = "Album (Deluxe Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album (Deluxe Edition) → Album)")
  }

  @Test
  fun `run replaces a bonus track edition with the standard edition`() {
    val current = buildAppTrack("t2", "Song A", "album-bonus")
    givenCatalog(
      current,
      buildAppAlbum("album-original", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t1", "Song A", "album-original")),
      buildAppAlbum("album-bonus", releaseDate = "2022-01-01", title = "Album (Bonus Track Version)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album (Bonus Track Version) → Album)")
  }

  @Test
  fun `run replaces an expanded edition track with the original album`() {
    val current = buildAppTrack("t2", "Bomber", "expanded")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "1979-10-27", title = "Bomber") to listOf(buildAppTrack("t1", "Bomber", "original")),
      buildAppAlbum("expanded", releaseDate = "2005-01-01", title = "Bomber (Expanded Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Bomber (Bomber (Expanded Edition) → Bomber)")
  }

  @Test
  fun `run prefers the standard edition over a deluxe edition released on the same day`() {
    val current = buildAppTrack("t2", "Song A", "album-deluxe")
    givenCatalog(
      current,
      buildAppAlbum("album-deluxe", releaseDate = "2020-01-01", title = "Album (Deluxe)") to listOf(current),
      buildAppAlbum("album-original", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t1", "Song A", "album-original")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album (Deluxe) → Album)")
  }

  @Test
  fun `run keeps the standard edition when a deluxe edition was released on the same day`() {
    val current = buildAppTrack("t1", "Song A", "album-original")
    givenCatalog(
      current,
      buildAppAlbum("album-original", releaseDate = "2020-01-01", title = "Album") to listOf(current),
      buildAppAlbum("album-deluxe", releaseDate = "2020-01-01", title = "Album (Deluxe)") to listOf(buildAppTrack("t2", "Song A", "album-deluxe")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run keeps a song that only exists on a deluxe edition`() {
    val current = buildAppTrack("t3", "Bonus Song", "album-deluxe")
    givenCatalog(
      current,
      buildAppAlbum("album-original", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t1", "Song A", "album-original")),
      buildAppAlbum("album-deluxe", releaseDate = "2022-01-01", title = "Album (Deluxe Edition)") to
        listOf(buildAppTrack("t2", "Song A", "album-deluxe"), current),
      buildAppAlbum("album-anniversary", releaseDate = "2030-01-01", title = "Album (10th Anniversary)") to
        listOf(buildAppTrack("t4", "Bonus Song", "album-anniversary")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  /** "No Way Out" by Bullet for My Valentine: an earlier standalone single, then only on the deluxe edition of the album. */
  private fun venomCatalog(current: AppTrack, vararg extra: Pair<AppAlbum, List<AppTrack>>) = givenCatalog(
    current,
    buildAppAlbum("single", type = "single", releaseDate = "2015-06-12", title = "No Way Out", totalTracks = 1) to
      listOf(if (current.albumId?.value == "single") current else buildAppTrack("s1", "No Way Out", "single")),
    buildAppAlbum("venom", releaseDate = "2015-08-14", title = "Venom") to listOf(buildAppTrack("v1", "You Want a Battle? (Here's a War)", "venom")),
    buildAppAlbum("venom-deluxe", releaseDate = "2015-08-14", title = "Venom (Deluxe)") to
      listOf(
        buildAppTrack("d1", "You Want a Battle? (Here's a War)", "venom-deluxe"),
        if (current.albumId?.value == "venom-deluxe") current else buildAppTrack("d2", "No Way Out", "venom-deluxe"),
      ),
    *extra,
  )

  @Test
  fun `run keeps a deluxe-only song on the deluxe edition even if an earlier single exists`() {
    val current = buildAppTrack("d2", "No Way Out", "venom-deluxe")
    venomCatalog(current)

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run replaces the single of a deluxe-only song with the deluxe edition`() {
    val current = buildAppTrack("s1", "No Way Out", "single")
    venomCatalog(current)

    assertThat(violationsFor(current)).containsExactly("Artist A – No Way Out (No Way Out → Venom (Deluxe))")
  }

  @Test
  fun `run keeps a bonus edition track when the base album is absent`() {
    val current = buildAppTrack("bonus", "Untethered Angel", "bonus")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-30", title = "Untethered Angel", totalTracks = 1) to
        listOf(buildAppTrack("single-track", "Untethered Angel", "single")),
      buildAppAlbum("bonus", releaseDate = "2019-02-22", title = "Distance Over Time (Bonus Track Version)") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run replaces a single with a bonus edition when the base album is absent`() {
    val current = buildAppTrack("single-track", "Untethered Angel", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-30", title = "Untethered Angel", totalTracks = 1) to listOf(current),
      buildAppAlbum("bonus", releaseDate = "2019-02-22", title = "Distance Over Time (Bonus Track Version)") to
        listOf(buildAppTrack("bonus-track", "Untethered Angel", "bonus")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Untethered Angel (Untethered Angel → Distance Over Time (Bonus Track Version))")
    assertThat(releasesFor(current).single { it.albumId == "bonus" }.classification).isEqualTo(ReleaseClassification.DELUXE_ONLY)
  }

  @Test
  fun `run prefers the earliest deluxe edition of a deluxe-only song`() {
    val current = buildAppTrack("x1", "No Way Out", "venom-expanded")
    venomCatalog(
      current,
      buildAppAlbum("venom-expanded", releaseDate = "2020-01-01", title = "Venom (Expanded Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – No Way Out (Venom (Expanded Edition) → Venom (Deluxe))")
  }

  @Test
  fun `run still replaces a deluxe edition track that is also on the standard album with the album`() {
    val current = buildAppTrack("t3", "Song A", "album-deluxe")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-06-01", title = "Song A", totalTracks = 1) to listOf(buildAppTrack("t1", "Song A", "single")),
      buildAppAlbum("album", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t2", "Song A", "album")),
      buildAppAlbum("album-deluxe", releaseDate = "2020-01-01", title = "Album (Deluxe Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album (Deluxe Edition) → Album)")
  }

  @Test
  fun `run never targets a live release or compilation of a deluxe-only song`() {
    val current = buildAppTrack("s1", "No Way Out", "single")
    venomCatalog(current)
    albumsByArtist[artistId] = albumsByArtist[artistId].orEmpty().filterNot { it.id.value == "venom-deluxe" } + listOf(
      buildAppAlbum("venom-live", releaseDate = "2016-01-01", title = "Venom (Live)"),
      buildAppAlbum("hits", type = "compilation", releaseDate = "2017-01-01", title = "Venom Greatest Hits"),
    )
    tracksByAlbum[AlbumId("venom-live")] = listOf(buildAppTrack("l1", "No Way Out - Live", "venom-live"))
    tracksByAlbum[AlbumId("hits")] = listOf(buildAppTrack("h1", "No Way Out", "hits"))

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run keeps a live track of a deluxe-only song on its live release`() {
    val current = buildAppTrack("l1", "No Way Out", "venom-live")
    venomCatalog(current, buildAppAlbum("venom-live", releaseDate = "2016-01-01", title = "Live at Wacken") to listOf(current))

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run lists the deluxe edition of a deluxe-only song as eligible in the release details`() {
    val current = buildAppTrack("s1", "No Way Out", "single")
    venomCatalog(current)

    val releases = releasesFor(current)

    val deluxe = releases.single { it.albumId == "venom-deluxe" }
    assertThat(deluxe.classification).isEqualTo(ReleaseClassification.DELUXE_ONLY)
    assertThat(deluxe.ineligibleReason).isNull()
    assertThat(deluxe.chosen).isTrue()
  }

  @Test
  fun `run replaces a revisited album track with the original and never the other way round`() {
    val original = buildAppTrack("t1", "Song A", "original")
    val revisited = buildAppTrack("t2", "Song A", "revisited")
    givenCatalog(
      revisited,
      buildAppAlbum("original", releaseDate = "2017-01-01", title = "Lykaia") to listOf(original),
      buildAppAlbum("revisited", releaseDate = "2018-01-01", title = "Lykaia Revisited") to listOf(revisited),
    )

    assertThat(violationsFor(revisited)).containsExactly("Artist A – Song A (Lykaia Revisited → Lykaia)")

    every { appTrackRepository.findByTrackIds(setOf(original.id)) } returns listOf(original)
    assertThat(violationsFor(original)).isEmpty()
  }

  @Test
  fun `run never targets a live album recognized by its title`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2005-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("live", releaseDate = "2021-01-01", title = "Live in Lockdown") to listOf(buildAppTrack("t2", "Song A", "live")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run never targets a live album recognized by its track titles`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2005-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("live", releaseDate = "2007-01-01", title = "The Roundhouse Tapes") to listOf(
        buildAppTrack("t2", "Song A", "live"),
        buildAppTrack("t3", "Song B - Live", "live"),
        buildAppTrack("t4", "Song C (Live at The Roundhouse)", "live"),
      ),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run does not merge a live track with the studio version`() {
    val current = buildAppTrack("t2", "Song A - Live", "live")
    givenCatalog(
      current,
      buildAppAlbum("studio", releaseDate = "2001-01-01", title = "Blackwater Park") to listOf(buildAppTrack("t1", "Song A", "studio")),
      buildAppAlbum("live", releaseDate = "2007-01-01", title = "The Roundhouse Tapes") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run never targets a compilation`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "1995-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("hits", type = "compilation", releaseDate = "2009-01-01", title = "Greatest Hits") to listOf(buildAppTrack("t2", "Song A", "hits")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run replaces a compilation track with the original album`() {
    val current = buildAppTrack("t2", "Everlong", "hits")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "1997-05-20", title = "The Colour And The Shape") to listOf(buildAppTrack("t1", "Everlong", "original")),
      buildAppAlbum("hits", type = "compilation", releaseDate = "2009-11-03", title = "Greatest Hits") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Everlong (Greatest Hits → The Colour And The Shape)")
  }

  @Test
  fun `run replaces a track from another artist's compilation with the original`() {
    val current = buildAppTrack("t2", "Song A", "various-artists").copy(albumName = "Various Hits")
    givenCatalog(
      current,
      buildAppAlbum("original", releaseDate = "1997-05-20", title = "Original Album") to listOf(buildAppTrack("t1", "Song A", "original")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Various Hits → Original Album)")
  }

  @Test
  fun `run reports no violation for two releases with the same title and date`() {
    val current = buildAppTrack("t2", "Toxicity", "toxicity-2")
    givenCatalog(
      current,
      buildAppAlbum("toxicity-1", releaseDate = "2001-09-04", title = "Toxicity") to listOf(buildAppTrack("t1", "Toxicity", "toxicity-1")),
      buildAppAlbum("toxicity-2", releaseDate = "2001-09-04", title = "Toxicity") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run reports no violation for releases of the same rank and date`() {
    val current = buildAppTrack("t2", "Song A", "b")
    givenCatalog(
      current,
      buildAppAlbum("a", type = "single", releaseDate = "2020-05-01", title = "Single A", totalTracks = 1) to listOf(buildAppTrack("t1", "Song A", "a")),
      buildAppAlbum("b", type = "single", releaseDate = "2020-05-01", title = "Single B", totalTracks = 2) to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run matches tracks by normalized title`() {
    val current = buildAppTrack("t2", "Song A - Radio Edit", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("album", releaseDate = "2020-01-01", title = "Album") to listOf(buildAppTrack("t1", "song a (album version)", "album")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A - Radio Edit (Song A → Album)")
  }

  @Test
  fun `run ignores a deluxe edition reissue even when original album track listing has not synced the current track yet`() {
    val current = buildAppTrack("t1", "Cirice", "album-original")
    givenCatalog(
      current,
      // Simulates the original album's track listing not (yet) containing the current track itself.
      buildAppAlbum("album-original", releaseDate = "2015-08-21", title = "Meliora") to emptyList(),
      buildAppAlbum("album-deluxe", releaseDate = "2016-09-16", title = "Meliora (Deluxe Edition)") to listOf(buildAppTrack("t2", "Cirice", "album-deluxe")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run treats a year-only release date as a tie with full dates of the same year`() {
    val current = buildAppTrack("t2", "Song A", "album-b")
    givenCatalog(
      current,
      buildAppAlbum("album-a", releaseDate = "2019", releaseDatePrecision = "year", title = "Album A") to listOf(buildAppTrack("t1", "Song A", "album-a")),
      buildAppAlbum("album-b", releaseDate = "2019-06-15", releaseDatePrecision = "day", title = "Album B") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run compares year-only release dates by year`() {
    val current = buildAppTrack("t2", "Song A", "album-b")
    givenCatalog(
      current,
      buildAppAlbum("album-a", releaseDate = "2018", releaseDatePrecision = "year", title = "Album A") to listOf(buildAppTrack("t1", "Song A", "album-a")),
      buildAppAlbum("album-b", releaseDate = "2019-01-15", title = "Album B") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album B → Album A)")
  }

  @Test
  fun `run compares year-month release dates by month`() {
    val current = buildAppTrack("t2", "Song A", "album-b")
    givenCatalog(
      current,
      buildAppAlbum("album-a", releaseDate = "2020-01", title = "Album A") to listOf(buildAppTrack("t1", "Song A", "album-a")),
      buildAppAlbum("album-b", releaseDate = "2020-02-15", title = "Album B") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Song A (Album B → Album A)")
  }

  private fun opethLiveAlbum(current: AppTrack) =
    buildAppAlbum("rah", releaseDate = "2010-09-20", title = "In Live Concert at the Royal Albert Hall") to listOf(
      buildAppTrack("rah-1", "The Leper Affinity - Live", "rah"),
      buildAppTrack("rah-2", "Bleak - Live", "rah"),
      buildAppTrack("rah-3", "The Drapery Falls - Live", "rah"),
      buildAppTrack("rah-4", "Harvest - Live", "rah"),
    ).map { if (it.id == current.id) current else it }

  @Test
  fun `run keeps a live track from a live album instead of an earlier studio album with an equally titled live bonus track`() {
    val current = buildAppTrack("rah-1", "The Leper Affinity - Live", "rah")
    givenCatalog(
      current,
      opethLiveAlbum(current),
      buildAppAlbum("bwp", releaseDate = "2001-02-27", title = "Blackwater Park") to listOf(
        buildAppTrack("bwp-1", "The Leper Affinity", "bwp"),
        buildAppTrack("bwp-2", "Bleak", "bwp"),
        buildAppTrack("bwp-9", "The Leper Affinity - Live", "bwp"),
      ),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run keeps a live track from a live album instead of a later studio album with an equally titled live bonus track`() {
    val current = buildAppTrack("rah-3", "The Drapery Falls - Live", "rah")
    givenCatalog(
      current,
      opethLiveAlbum(current),
      buildAppAlbum("sorceress", releaseDate = "2016-09-30", title = "Sorceress") to listOf(
        buildAppTrack("s-1", "Persephone", "sorceress"),
        buildAppTrack("s-2", "Sorceress", "sorceress"),
        buildAppTrack("s-15", "The Drapery Falls - Live", "sorceress"),
      ),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run never replaces a track from a live album with the studio version even without a live suffix`() {
    val current = buildAppTrack("live-1", "Song A", "live")
    givenCatalog(
      current,
      buildAppAlbum("studio", releaseDate = "2001-01-01", title = "Studio Album") to listOf(buildAppTrack("t1", "Song A", "studio")),
      buildAppAlbum("live", releaseDate = "2007-01-01", title = "Live at Wacken") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run moves a live track from a deluxe edition to the same live recording on the standard edition`() {
    val current = buildAppTrack("deluxe-live", "Simple Man - Live", "deluxe")
    givenCatalog(
      current,
      buildAppAlbum("standard", releaseDate = "2005-10-04", title = "Us and Them") to listOf(
        buildAppTrack("std-1", "Shed Some Light", "standard"),
        buildAppTrack("std-live", "Simple Man - Live", "standard"),
      ),
      buildAppAlbum("deluxe", releaseDate = "2006-01-01", title = "Us and Them (Deluxe Edition)") to listOf(buildAppTrack("dlx-1", "Shed Some Light", "deluxe"), current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Simple Man - Live (Us and Them (Deluxe Edition) → Us and Them)")
  }

  @Test
  fun `run never targets a reissue when the original album is missing from the catalog`() {
    val current = buildAppTrack("bonus", "Somewhere I Belong", "bonus")
    givenCatalog(
      current,
      buildAppAlbum("bonus", releaseDate = "2003-03-25", title = "Meteora (Bonus Edition)") to listOf(current),
      buildAppAlbum("anniversary", releaseDate = "2023-04-07", title = "Meteora 20th Anniversary Edition") to
        listOf(buildAppTrack("t2", "Somewhere I Belong", "anniversary")),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run never replaces one edition with another edition`() {
    val current = buildAppTrack("special", "In Your Words", "special")
    givenCatalog(
      current,
      buildAppAlbum("deluxe", releaseDate = "2009-02-23", title = "Wrath (Deluxe Edition)") to listOf(buildAppTrack("t2", "In Your Words", "deluxe")),
      buildAppAlbum("special", releaseDate = "2010-01-01", title = "Wrath (Special Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run never replaces a compilation-like album track with an expanded edition`() {
    val kansas = buildAppTrack("best", "Carry On Wayward Son - Single Version", "best")
    givenCatalog(
      kansas,
      buildAppAlbum("best", releaseDate = "1977-01-01", title = "The Best Year Of My Life: 1977") to listOf(kansas),
      buildAppAlbum("expanded", releaseDate = "2001-01-01", title = "Leftoverture (Expanded Edition)") to
        listOf(buildAppTrack("t2", "Carry On Wayward Son", "expanded")),
    )
    assertThat(violationsFor(kansas)).isEmpty()

    val ccr = buildAppTrack("hitpac", "Bad Moon Rising", "hitpac")
    givenCatalog(
      ccr,
      buildAppAlbum("hitpac", releaseDate = "2009-01-01", title = "Creedence Clearwater Revival Hit Pac - 5 Series") to listOf(ccr),
      buildAppAlbum("green-river", releaseDate = "2008-01-01", title = "Green River (Expanded Edition)") to listOf(buildAppTrack("t3", "Bad Moon Rising", "green-river")),
    )
    assertThat(violationsFor(ccr)).isEmpty()
  }

  @Test
  fun `run reports no violation for an equally titled album of the same rank with another date`() {
    val current = buildAppTrack("t2", "Absolution", "absolution-2")
    givenCatalog(
      current,
      buildAppAlbum("absolution-1", releaseDate = "2003-09-15", title = "Absolution") to listOf(buildAppTrack("t1", "Absolution", "absolution-1")),
      buildAppAlbum("absolution-2", releaseDate = "2004-03-23", title = "Absolution") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run treats album titles differing only in case, whitespace and punctuation as equal`() {
    val current = buildAppTrack("t2", "Devil's Dance", "reload-2")
    givenCatalog(
      current,
      buildAppAlbum("reload-1", releaseDate = "1997-11-18", title = "Reload…") to listOf(buildAppTrack("t1", "Devil's Dance", "reload-1")),
      buildAppAlbum("reload-2", releaseDate = "1998-01-01", title = "  reload... ") to listOf(current),
    )

    assertThat(violationsFor(current)).isEmpty()
  }

  @Test
  fun `run still replaces a reissue with the equally named original album`() {
    val current = buildAppTrack("t2", "Tears Don't Fall", "fever-tour")
    givenCatalog(
      current,
      buildAppAlbum("fever", releaseDate = "2010-04-26", title = "Fever") to listOf(buildAppTrack("t1", "Tears Don't Fall", "fever")),
      buildAppAlbum("fever-tour", releaseDate = "2011-01-01", title = "Fever (Tour Edition)") to listOf(current),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – Tears Don't Fall (Fever (Tour Edition) → Fever)")
  }

  @Test
  fun `run still replaces a single with the equally named album`() {
    val current = buildAppTrack("t1", "City of Gold", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2016-01-01", title = "City of Gold", totalTracks = 1) to listOf(current),
      buildAppAlbum("album", releaseDate = "2016-03-01", title = "City Of Gold") to listOf(buildAppTrack("t2", "City of Gold", "album")),
    )

    assertThat(violationsFor(current)).containsExactly("Artist A – City of Gold (City of Gold → City Of Gold)")
  }

  @Test
  fun `run falls back to unknown artist and album when names are null`() {
    val current = buildAppTrack("t1", "Song A", "single", artistName = null)
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = null, totalTracks = 1) to listOf(current),
      buildAppAlbum("album", releaseDate = "2021-01-01", title = null) to listOf(buildAppTrack("t2", "Song A", "album")),
    )

    assertThat(violationsFor(current)).containsExactly("Unknown Artist – Song A (Unknown Album → Unknown Album)")
  }

  private fun releasesFor(current: AppTrack): List<ViolationRelease> =
    runner.run(playlistId, buildPlaylist(buildPlaylistTrack(current.id.value, current.albumId?.value)), null, emptyList()).violations.single().releases

  @Test
  fun `run lists all releases of the song newest first with classification, reason and markers`() {
    val current = buildAppTrack("t3", "Song A", "hits")
    givenCatalog(
      current,
      buildAppAlbum("hits", type = "compilation", releaseDate = "2009-11-03", title = "Greatest Hits") to listOf(current),
      buildAppAlbum("deluxe", releaseDate = "2015-01-01", title = "Debut (Deluxe Edition)") to listOf(buildAppTrack("t4", "Song A", "deluxe")),
      buildAppAlbum("album", releaseDate = "2000-03-01", title = "Debut") to listOf(buildAppTrack("t2", "Song A", "album")),
      buildAppAlbum("single", type = "single", releaseDate = "1999-10-01", title = "Song A", totalTracks = 2) to listOf(buildAppTrack("t1", "Song A", "single")),
      buildAppAlbum("live", releaseDate = "2005", title = "Live at Wacken", releaseDatePrecision = "year") to listOf(buildAppTrack("t5", "Song A", "live")),
    )

    val releases = releasesFor(current)

    assertThat(releases.map { it.albumId }).containsExactly("deluxe", "hits", "live", "album", "single")
    assertThat(releases.map { it.classification }).containsExactly(
      ReleaseClassification.ALBUM, ReleaseClassification.OTHER, ReleaseClassification.ALBUM, ReleaseClassification.ALBUM, ReleaseClassification.SINGLE,
    )
    assertThat(releases.map { it.ineligibleReason }).containsExactly(
      ReleaseIneligibleReason.REISSUE, ReleaseIneligibleReason.COMPILATION, ReleaseIneligibleReason.LIVE, null, null,
    )
    assertThat(releases.filter { it.current }.map { it.albumId }).containsExactly("hits")
    assertThat(releases.filter { it.chosen }.map { it.albumId }).containsExactly("album")
    assertThat(releases.last()).isEqualTo(
      ViolationRelease(
        albumId = "single",
        title = "Song A",
        releaseDate = "1999-10-01",
        albumType = "single",
        classification = ReleaseClassification.SINGLE,
        ineligibleReason = null,
        current = false,
        chosen = false,
      ),
    )
  }

  @Test
  fun `run classifies a single release with enough tracks as an EP in the release details`() {
    val current = buildAppTrack("t1", "Song A", "single")
    givenCatalog(
      current,
      buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 1) to listOf(current),
      buildAppAlbum("ep", type = "single", releaseDate = "2019-06-01", title = "First EP", totalTracks = 5) to listOf(buildAppTrack("t2", "Song A", "ep")),
    )

    val releases = releasesFor(current)

    assertThat(releases.map { Triple(it.albumId, it.classification, it.albumType) }).containsExactly(
      Triple("ep", ReleaseClassification.EP, "single"),
      Triple("single", ReleaseClassification.SINGLE, "single"),
    )
    assertThat(releases.map { it.current to it.chosen }).containsExactly(false to true, true to false)
  }

  @Test
  fun `run sorts releases without a release date last in the release details`() {
    val current = buildAppTrack("t2", "Song A", "album-new")
    givenCatalog(
      current,
      buildAppAlbum("undated", releaseDate = null, title = "Undated", type = "compilation") to listOf(buildAppTrack("t3", "Song A", "undated")),
      buildAppAlbum("album-new", releaseDate = "2021-01-01", title = "New Album") to listOf(current),
      buildAppAlbum("album-old", releaseDate = "2019-01-01", title = "Old Album") to listOf(buildAppTrack("t1", "Song A", "album-old")),
    )

    assertThat(releasesFor(current).map { it.albumId }).containsExactly("album-new", "album-old", "undated")
  }

  @Test
  fun `run lists the current release as unknown when its album is not in the catalog`() {
    val current = buildAppTrack("t9", "Song A", "foreign").copy(albumName = "Other Artist Hits")
    givenCatalog(
      current,
      buildAppAlbum("album", releaseDate = "2020-01-01", title = "Debut") to listOf(buildAppTrack("t2", "Song A", "album")),
    )

    val releases = releasesFor(current)

    assertThat(releases.map { it.albumId }).containsExactly("album", "foreign")
    assertThat(releases.last()).isEqualTo(
      ViolationRelease(
        albumId = "foreign",
        title = "Other Artist Hits",
        releaseDate = null,
        albumType = null,
        classification = ReleaseClassification.UNKNOWN,
        ineligibleReason = null,
        current = true,
        chosen = false,
      ),
    )
  }

  @Test
  fun `canFix returns true`() {
    assertThat(runner.canFix()).isTrue()
  }

  @Test
  fun `fix returns success and makes no Spotify call when no violations`() {
    val track = buildPlaylistTrack("t1", "album-1")
    val appTrack = buildAppTrack("t1", "Song A", "album-1")
    val album = buildAppAlbum("album-1")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"))) } returns listOf(appTrack)
    albumsByArtist[artistId] = listOf(album)
    tracksByAlbum[AlbumId("album-1")] = listOf(appTrack)

    val result = runner.fix(accessToken, playlistId, buildPlaylist(track), null, emptyList(), emptySet())

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.replacePlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `fix replaces outdated track`() {
    val track = buildPlaylistTrack("t1", "album-old")
    val appTrackOld = buildAppTrack("t1", "Song A", "album-old")
    val appTrackNew = buildAppTrack("t2", "Song A", "album-new")
    val albumOld = buildAppAlbum("album-old", type = "single", releaseDate = "2019-01-01")
    val albumNew = buildAppAlbum("album-new", releaseDate = "2021-01-01")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"))) } returns listOf(appTrackOld)
    albumsByArtist[artistId] = listOf(albumOld, albumNew)
    tracksByAlbum[AlbumId("album-old")] = listOf(appTrackOld)
    tracksByAlbum[AlbumId("album-new")] = listOf(appTrackNew)
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2")) } returns Unit.right()

    val result = runner.fix(accessToken, playlistId, buildPlaylist(track), null, emptyList(), setOf("t1@0"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2")) }
  }

  @Test
  fun `fix replaces multiple violations in one call`() {
    val track0 = buildPlaylistTrack("t1", "album-old")
    val track1 = buildPlaylistTrack("t3", "album-current")
    val track2 = buildPlaylistTrack("t5", "album-old")
    val appTrackOld1 = buildAppTrack("t1", "Song A", "album-old")
    val appTrackNew1 = buildAppTrack("t2", "Song A", "album-new")
    val appTrackCurrent = buildAppTrack("t3", "Song B", "album-current")
    val appTrackOld2 = buildAppTrack("t5", "Song C", "album-old")
    val appTrackNew2 = buildAppTrack("t6", "Song C", "album-new")
    val albumOld = buildAppAlbum("album-old", type = "single", releaseDate = "2019-01-01")
    val albumNew = buildAppAlbum("album-new", releaseDate = "2021-01-01")
    val albumCurrent = buildAppAlbum("album-current")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"), TrackId("t3"), TrackId("t5"))) } returns
      listOf(appTrackOld1, appTrackCurrent, appTrackOld2)
    albumsByArtist[artistId] = listOf(albumOld, albumNew, albumCurrent)
    tracksByAlbum[AlbumId("album-old")] = listOf(appTrackOld1, appTrackOld2)
    tracksByAlbum[AlbumId("album-new")] = listOf(appTrackNew1, appTrackNew2)
    tracksByAlbum[AlbumId("album-current")] = listOf(appTrackCurrent)
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2", "t5" to "t6")) } returns Unit.right()

    val result = runner.fix(accessToken, playlistId, buildPlaylist(track0, track1, track2), null, emptyList(), setOf("t1@0", "t5@2"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2", "t5" to "t6")) }
  }

  @Test
  fun `fix only replaces the selected violation, leaving the other untouched`() {
    val track0 = buildPlaylistTrack("t1", "album-old")
    val track1 = buildPlaylistTrack("t3", "album-current")
    val track2 = buildPlaylistTrack("t5", "album-old")
    val appTrackOld1 = buildAppTrack("t1", "Song A", "album-old")
    val appTrackNew1 = buildAppTrack("t2", "Song A", "album-new")
    val appTrackCurrent = buildAppTrack("t3", "Song B", "album-current")
    val appTrackOld2 = buildAppTrack("t5", "Song C", "album-old")
    val appTrackNew2 = buildAppTrack("t6", "Song C", "album-new")
    val albumOld = buildAppAlbum("album-old", type = "single", releaseDate = "2019-01-01")
    val albumNew = buildAppAlbum("album-new", releaseDate = "2021-01-01")
    val albumCurrent = buildAppAlbum("album-current")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"), TrackId("t3"), TrackId("t5"))) } returns
      listOf(appTrackOld1, appTrackCurrent, appTrackOld2)
    albumsByArtist[artistId] = listOf(albumOld, albumNew, albumCurrent)
    tracksByAlbum[AlbumId("album-old")] = listOf(appTrackOld1, appTrackOld2)
    tracksByAlbum[AlbumId("album-new")] = listOf(appTrackNew1, appTrackNew2)
    tracksByAlbum[AlbumId("album-current")] = listOf(appTrackCurrent)
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2")) } returns Unit.right()

    val result = runner.fix(accessToken, playlistId, buildPlaylist(track0, track1, track2), null, emptyList(), setOf("t1@0"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2")) }
  }

  @Test
  fun `fix propagates error from replacePlaylistTracks`() {
    val track0 = buildPlaylistTrack("t1", "album-old")
    val track1 = buildPlaylistTrack("t3", "album-old")
    val appTrackOld1 = buildAppTrack("t1", "Song A", "album-old")
    val appTrackNew1 = buildAppTrack("t2", "Song A", "album-new")
    val appTrackOld2 = buildAppTrack("t3", "Song B", "album-old")
    val appTrackNew2 = buildAppTrack("t4", "Song B", "album-new")
    val albumOld = buildAppAlbum("album-old", type = "single", releaseDate = "2019-01-01")
    val albumNew = buildAppAlbum("album-new", releaseDate = "2021-01-01")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t1"), TrackId("t3"))) } returns listOf(appTrackOld1, appTrackOld2)
    albumsByArtist[artistId] = listOf(albumOld, albumNew)
    tracksByAlbum[AlbumId("album-old")] = listOf(appTrackOld1, appTrackOld2)
    tracksByAlbum[AlbumId("album-new")] = listOf(appTrackNew1, appTrackNew2)
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t1" to "t2", "t3" to "t4")) } returns PlaylistFixError.FIX_FAILED.left()

    val result = runner.fix(accessToken, playlistId, buildPlaylist(track0, track1), null, emptyList(), setOf("t1@0", "t3@1"))

    assertThat(result.isLeft()).isTrue()
    assertThat((result as Either.Left).value).isEqualTo(PlaylistFixError.FIX_FAILED)
  }

  @Test
  fun `fix passes replacement targeting album track when single and album version are both in playlist`() {
    val singleTrack = buildPlaylistTrack("t-single", "single")
    val albumTrack = buildPlaylistTrack("t-album", "album")
    val appSingle = buildAppTrack("t-single", "Song A", "single")
    val appAlbum = buildAppTrack("t-album", "Song A", "album")
    val singleRelease = buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 1)
    val albumRelease = buildAppAlbum("album", releaseDate = "2020-01-01", title = "Debut")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t-single"), TrackId("t-album"))) } returns listOf(appSingle, appAlbum)
    albumsByArtist[artistId] = listOf(singleRelease, albumRelease)
    tracksByAlbum[AlbumId("single")] = listOf(appSingle)
    tracksByAlbum[AlbumId("album")] = listOf(appAlbum)
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t-single" to "t-album")) } returns Unit.right()

    val playlist = buildPlaylist(singleTrack, albumTrack)
    val violations = runner.run(playlistId, playlist, null, emptyList()).violations
    assertThat(violations.map { it.id }).containsExactly("t-single@0")

    val result = runner.fix(accessToken, playlistId, playlist, null, emptyList(), setOf("t-single@0"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t-single" to "t-album")) }
  }

  @Test
  fun `fix maps multiple outdated versions of the same song to the same original track`() {
    val singleTrack = buildPlaylistTrack("t-single", "single")
    val deluxeTrack = buildPlaylistTrack("t-deluxe", "deluxe")
    val appSingle = buildAppTrack("t-single", "Song A", "single")
    val appDeluxe = buildAppTrack("t-deluxe", "Song A", "deluxe")
    val appAlbum = buildAppTrack("t-album", "Song A", "album")
    val singleRelease = buildAppAlbum("single", type = "single", releaseDate = "2019-01-01", title = "Song A", totalTracks = 1)
    val albumRelease = buildAppAlbum("album", releaseDate = "2020-01-01", title = "Debut")
    val deluxeRelease = buildAppAlbum("deluxe", releaseDate = "2021-01-01", title = "Debut (Deluxe Edition)")

    every { appTrackRepository.findByTrackIds(setOf(TrackId("t-single"), TrackId("t-deluxe"))) } returns listOf(appSingle, appDeluxe)
    albumsByArtist[artistId] = listOf(singleRelease, albumRelease, deluxeRelease)
    tracksByAlbum[AlbumId("single")] = listOf(appSingle)
    tracksByAlbum[AlbumId("album")] = listOf(appAlbum)
    tracksByAlbum[AlbumId("deluxe")] = listOf(appDeluxe)
    every {
      spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t-single" to "t-album", "t-deluxe" to "t-album"))
    } returns Unit.right()

    val result = runner.fix(accessToken, playlistId, buildPlaylist(singleTrack, deluxeTrack), null, emptyList(), setOf("t-single@0", "t-deluxe@1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) {
      spotifyPlaylist.replacePlaylistTracks(accessToken, playlistId, mapOf("t-single" to "t-album", "t-deluxe" to "t-album"))
    }
  }
}
