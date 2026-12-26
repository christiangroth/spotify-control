package de.chrgroth.spotify.control.domain.playlist

import arrow.core.right
import de.chrgroth.spotify.control.domain.catalog.release.ReleaseClassifier
import de.chrgroth.spotify.control.domain.error.ArtistSettingsError
import de.chrgroth.spotify.control.domain.error.SingularityError
import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.AppArtist
import de.chrgroth.spotify.control.domain.model.catalog.AppTrack
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus
import de.chrgroth.spotify.control.domain.model.catalog.TrackId
import de.chrgroth.spotify.control.domain.model.playlist.Playlist
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistInfo
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistSyncStatus
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistTrack
import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import de.chrgroth.spotify.control.domain.model.user.AccessToken
import de.chrgroth.spotify.control.domain.model.user.UserId
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppArtistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.catalog.AppTrackRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.infra.OutboxPort
import de.chrgroth.spotify.control.domain.port.out.playlist.PlaylistRepositoryPort
import de.chrgroth.spotify.control.domain.port.out.playlist.SpotifyPlaylistPort
import de.chrgroth.spotify.control.domain.port.out.user.SpotifyAccessTokenPort
import de.chrgroth.spotify.control.domain.user.CurrentUserResolver
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlin.time.Clock
import kotlin.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SingularityServiceTests {

  private val currentUserResolver: CurrentUserResolver = mockk()
  private val playlistRepository: PlaylistRepositoryPort = mockk()
  private val appTrackRepository: AppTrackRepositoryPort = mockk()
  private val appAlbumRepository: AppAlbumRepositoryPort = mockk()
  private val appArtistRepository: AppArtistRepositoryPort = mockk()
  private val spotifyPlaylist: SpotifyPlaylistPort = mockk()
  private val spotifyAccessToken: SpotifyAccessTokenPort = mockk()
  private val outboxPort: OutboxPort = mockk()

  private val service = SingularityService(
    currentUserResolver,
    playlistRepository,
    appTrackRepository,
    appAlbumRepository,
    appArtistRepository,
    spotifyPlaylist,
    spotifyAccessToken,
    outboxPort,
  )

  private val userId = UserId("user-1")
  private val accessToken = AccessToken("token")
  private val endPlaylistId = "end-of-the-road"
  private val stagingPlaylistId = "start-of-the-road"
  private val artistId = ArtistId("artist-1")

  private fun buildPlaylistInfo(id: String, type: PlaylistType?) = PlaylistInfo(
    spotifyPlaylistId = id,
    snapshotId = "snap-1",
    lastSnapshotIdSyncTime = Clock.System.now(),
    name = id,
    syncStatus = PlaylistSyncStatus.ACTIVE,
    type = type,
  )

  private fun buildPlaylistTrack(trackId: String, artistId: String) = PlaylistTrack(
    trackId = TrackId(trackId),
    artistIds = listOf(ArtistId(artistId)),
    albumId = null,
  )

  private fun buildAppTrack(trackId: String, title: String, artistId: String, artistName: String? = null, albumId: String? = null) = AppTrack(
    id = TrackId(trackId),
    title = title,
    artistId = ArtistId(artistId),
    artistName = artistName,
    albumId = albumId?.let { AlbumId(it) },
    lastSync = Instant.fromEpochMilliseconds(0),
  )

  private fun buildAppArtist(
    id: ArtistId,
    name: String,
    currentTrackId: TrackId? = null,
    currentTrackAddedAt: Instant? = null,
    syncStatus: ArtistSyncStatus = ArtistSyncStatus.SYNC,
    reviewedUntil: Instant? = null,
  ) = AppArtist(
    id = id,
    artistName = name,
    lastSync = Instant.fromEpochMilliseconds(0),
    syncStatus = syncStatus,
    singularityCurrentTrackId = currentTrackId,
    singularityCurrentTrackAddedAt = currentTrackAddedAt,
    singularityReviewedUntil = reviewedUntil,
  )

  private fun buildAppAlbum(albumId: String, title: String, artistId: String, releaseDate: String?, type: String? = "album") = AppAlbum(
    id = AlbumId(albumId),
    title = title,
    type = type,
    artistId = ArtistId(artistId),
    releaseDate = releaseDate,
    lastSync = Instant.fromEpochMilliseconds(0),
  )

  private fun mockPlaylists(endTracks: List<PlaylistTrack>, stagingTracks: List<PlaylistTrack>) {
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { playlistRepository.findByPlaylistId(endPlaylistId) } returns Playlist(endPlaylistId, endTracks)
    every { playlistRepository.findByPlaylistId(stagingPlaylistId) } returns Playlist(stagingPlaylistId, stagingTracks)
  }

  @Test
  fun `getChallengerGroups returns empty list when no user resolved`() {
    every { currentUserResolver.userId() } returns null

    assertThat(service.getChallengerGroups()).isEmpty()
  }

  @Test
  fun `getChallengerGroups returns empty list when playlists are not configured`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY))

    assertThat(service.getChallengerGroups()).isEmpty()
  }

  @Test
  fun `countChallengerGroups counts artists with staged challengers without track or artist lookups`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = listOf(
        buildPlaylistTrack("challenger-1", "artist-1"),
        buildPlaylistTrack("challenger-2", "artist-1"),
        buildPlaylistTrack("unrelated-1", "artist-2"),
      ),
    )

    assertThat(service.countChallengerGroups()).isEqualTo(1)
    verify(exactly = 0) { appTrackRepository.findByTrackIds(any()) }
    verify(exactly = 0) { appArtistRepository.findByArtistIds(any()) }
  }

  @Test
  fun `getChallengerGroups only includes staged tracks whose artist already has a current track`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = listOf(buildPlaylistTrack("challenger-1", "artist-1"), buildPlaylistTrack("unrelated-1", "artist-2")),
    )
    every { appTrackRepository.findByTrackIds(any()) } returns listOf(
      buildAppTrack("current-1", "Current Song", "artist-1", "Artist One"),
      buildAppTrack("challenger-1", "Challenger Song", "artist-1", "Artist One"),
    )
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(buildAppArtist(artistId, "Artist One"))

    val groups = service.getChallengerGroups()

    assertThat(groups).hasSize(1)
    assertThat(groups[0].artistId).isEqualTo("artist-1")
    assertThat(groups[0].artistName).isEqualTo("Artist One")
    assertThat(groups[0].currentTrack.title).isEqualTo("Current Song")
    assertThat(groups[0].challengers.map { it.title }).containsExactly("Challenger Song")
  }

  @Test
  fun `acceptChallenger returns error when track is not an open challenger`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = emptyList(),
    )

    val result = service.acceptChallenger("artist-1", "challenger-1")

    assertThat(result.isLeft()).isTrue()
    result.mapLeft { assertThat(it).isEqualTo(SingularityError.CHALLENGER_NOT_FOUND) }
    verify(exactly = 0) { outboxPort.enqueue(any()) }
  }

  @Test
  fun `acceptChallenger enqueues accept event for an open challenger`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = listOf(buildPlaylistTrack("challenger-1", "artist-1")),
    )
    every { outboxPort.enqueue(any()) } just runs

    val result = service.acceptChallenger("artist-1", "challenger-1")

    assertThat(result.isRight()).isTrue()
    verify { outboxPort.enqueue(DomainOutboxEvent.AcceptSingularityChallenger("artist-1", "challenger-1")) }
  }

  @Test
  fun `discardChallenger enqueues discard event for an open challenger`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = listOf(buildPlaylistTrack("challenger-1", "artist-1")),
    )
    every { outboxPort.enqueue(any()) } just runs

    val result = service.discardChallenger("artist-1", "challenger-1")

    assertThat(result.isRight()).isTrue()
    verify { outboxPort.enqueue(DomainOutboxEvent.DiscardSingularityChallenger("artist-1", "challenger-1")) }
  }

  @Test
  fun `handle AcceptSingularityChallenger replaces the current track, removes it from staging and updates tracking`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { playlistRepository.findByPlaylistId(endPlaylistId) } returns Playlist(endPlaylistId, listOf(buildPlaylistTrack("current-1", "artist-1")))
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.replacePlaylistTracks(accessToken, endPlaylistId, mapOf("current-1" to "challenger-1")) } returns Unit.right()
    every { spotifyPlaylist.removePlaylistTracks(accessToken, stagingPlaylistId, listOf("challenger-1")) } returns Unit.right()
    every { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("challenger-1"), any()) } just runs
    every { appTrackRepository.findByTrackIds(setOf(TrackId("challenger-1"))) } returns listOf(buildAppTrack("challenger-1", "Challenger Song", "artist-1", "Artist One"))
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(buildAppArtist(artistId, "Artist One"))
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.AcceptSingularityChallenger("artist-1", "challenger-1"))

    assertThat(result.isRight()).isTrue()
    verify { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("challenger-1"), any()) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(endPlaylistId)) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(stagingPlaylistId)) }
  }

  @Test
  fun `handle AcceptSingularityChallenger adds the track when the artist has no current track yet`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { playlistRepository.findByPlaylistId(endPlaylistId) } returns Playlist(endPlaylistId, emptyList())
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.addPlaylistTracks(accessToken, endPlaylistId, listOf("challenger-1")) } returns Unit.right()
    every { spotifyPlaylist.removePlaylistTracks(accessToken, stagingPlaylistId, listOf("challenger-1")) } returns Unit.right()
    every { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("challenger-1"), any()) } just runs
    every { appTrackRepository.findByTrackIds(setOf(TrackId("challenger-1"))) } returns emptyList()
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns emptyList()
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.AcceptSingularityChallenger("artist-1", "challenger-1"))

    assertThat(result.isRight()).isTrue()
    verify { spotifyPlaylist.addPlaylistTracks(accessToken, endPlaylistId, listOf("challenger-1")) }
  }

  @Test
  fun `handle AcceptSingularityChallenger does not add duplicate when track is already on End of the Road`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { playlistRepository.findByPlaylistId(endPlaylistId) } returns Playlist(endPlaylistId, listOf(buildPlaylistTrack("challenger-1", "other-artist")))
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.removePlaylistTracks(accessToken, stagingPlaylistId, listOf("challenger-1")) } returns Unit.right()
    every { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("challenger-1"), any()) } just runs
    every { appTrackRepository.findByTrackIds(setOf(TrackId("challenger-1"))) } returns emptyList()
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns emptyList()
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.AcceptSingularityChallenger("artist-1", "challenger-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
    verify(exactly = 0) { spotifyPlaylist.replacePlaylistTracks(any(), any(), any()) }
    verify { spotifyPlaylist.removePlaylistTracks(accessToken, stagingPlaylistId, listOf("challenger-1")) }
  }

  @Test
  fun `handle DiscardSingularityChallenger only removes the track from staging`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.removePlaylistTracks(accessToken, stagingPlaylistId, listOf("challenger-1")) } returns Unit.right()
    every { appTrackRepository.findByTrackIds(setOf(TrackId("challenger-1"))) } returns listOf(buildAppTrack("challenger-1", "Challenger Song", "artist-1", "Artist One"))
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(buildAppArtist(artistId, "Artist One"))
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.DiscardSingularityChallenger("artist-1", "challenger-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { appArtistRepository.updateSingularityCurrentTrack(any(), any(), any()) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(stagingPlaylistId)) }
  }

  @Test
  fun `handle ReconcileSingularityTracking is a no-op for playlists not part of the singularity workflow`() {
    every { currentUserResolver.userId() } returns userId
    every { playlistRepository.findAll() } returns listOf(buildPlaylistInfo("other-playlist", PlaylistType.HISTORY))

    val result = service.handle(DomainOutboxEvent.ReconcileSingularityTracking("other-playlist"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { appArtistRepository.updateSingularityCurrentTrack(any(), any(), any()) }
  }

  @Test
  fun `handle ReconcileSingularityTracking silently learns the current track when not tracked yet`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("current-1", "artist-1")),
      stagingTracks = emptyList(),
    )
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(buildAppArtist(artistId, "Artist One"))
    every { appArtistRepository.updateSingularityCurrentTrack(any(), any(), any()) } just runs

    val result = service.handle(DomainOutboxEvent.ReconcileSingularityTracking(endPlaylistId))

    assertThat(result.isRight()).isTrue()
    verify { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("current-1"), any()) }
  }

  @Test
  fun `handle ReconcileSingularityTracking reconciles a full manual swap`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("new-track", "artist-1")),
      stagingTracks = emptyList(),
    )
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("old-track")),
    )
    every { appArtistRepository.updateSingularityCurrentTrack(any(), any(), any()) } just runs

    val result = service.handle(DomainOutboxEvent.ReconcileSingularityTracking(stagingPlaylistId))

    assertThat(result.isRight()).isTrue()
    verify { appArtistRepository.updateSingularityCurrentTrack(artistId, TrackId("new-track"), any()) }
  }

  @Test
  fun `handle ReconcileSingularityTracking does not reconcile a partial change where the new track is still staged`() {
    every { currentUserResolver.userId() } returns userId
    mockPlaylists(
      endTracks = listOf(buildPlaylistTrack("new-track", "artist-1")),
      stagingTracks = listOf(buildPlaylistTrack("new-track", "artist-1")),
    )
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("old-track")),
    )

    val result = service.handle(DomainOutboxEvent.ReconcileSingularityTracking(endPlaylistId))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { appArtistRepository.updateSingularityCurrentTrack(any(), any(), any()) }
  }

  @Test
  fun `getArtistsForReview returns only review-pending artists sorted by name`() {
    every { appArtistRepository.findAll() } returns listOf(
      buildAppArtist(ArtistId("artist-2"), "Zeta").copy(singularityReviewPending = true),
      buildAppArtist(ArtistId("artist-1"), "Alpha").copy(singularityReviewPending = true, imageLink = "img"),
      buildAppArtist(ArtistId("artist-3"), "Beta").copy(singularityReviewPending = false),
    )

    val result = service.getArtistsForReview()

    assertThat(result.map { it.artistId }).containsExactly("artist-1", "artist-2")
    assertThat(result[0].artistName).isEqualTo("Alpha")
    assertThat(result[0].imageLink).isEqualTo("img")
  }

  @Test
  fun `setArtistIncluded returns error when artist is not found`() {
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns emptyList()

    val result = service.setArtistIncluded("artist-1", true)

    assertThat(result.isLeft()).isTrue()
    result.mapLeft { assertThat(it).isEqualTo(ArtistSettingsError.ARTIST_NOT_FOUND) }
    verify(exactly = 0) { appArtistRepository.setSingularityIncluded(any(), any()) }
  }

  @Test
  fun `setArtistIncluded persists the new singularityIncluded status`() {
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(buildAppArtist(artistId, "Artist One"))
    every { appArtistRepository.setSingularityIncluded(artistId, true) } just runs
    every { outboxPort.enqueue(any()) } just runs

    val result = service.setArtistIncluded("artist-1", true)

    assertThat(result.isRight()).isTrue()
    verify { appArtistRepository.setSingularityIncluded(artistId, true) }
    verify { outboxPort.enqueue(DomainOutboxEvent.RebuildSingularitySuggestions()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op for an unknown album`() {
    every { currentUserResolver.userId() } returns userId
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-1"))) } returns emptyList()

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op when the artist is not fully synced`() {
    every { currentUserResolver.userId() } returns userId
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-1"))) } returns
      listOf(buildAppAlbum("album-1", "New Album", "artist-1", "2024-06-01"))
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), syncStatus = ArtistSyncStatus.SHALLOW),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op when the artist has no current track on End of the Road`() {
    every { currentUserResolver.userId() } returns userId
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-1"))) } returns
      listOf(buildAppAlbum("album-1", "New Album", "artist-1", "2024-06-01"))
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = null),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op when the release is not after the reviewed watermark`() {
    every { currentUserResolver.userId() } returns userId
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-1"))) } returns
      listOf(buildAppAlbum("album-1", "Old Album", "artist-1", "2020-01-01"))
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(2000000000)),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op for a reissue of an already known album`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-2", "Greatest Hits (Deluxe Edition)", "artist-1", "2024-06-01")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-2"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(
      newAlbum,
      buildAppAlbum("album-1", "Greatest Hits", "artist-1", "2019-01-01"),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-2"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op for a revisited re-recording of an already known album`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-2", "Lykaia Revisited", "artist-1", "2024-06-01")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-2"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(
      newAlbum,
      buildAppAlbum("album-1", "Lykaia", "artist-1", "2017-01-01"),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-2"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger is a no-op for a deluxe edition whose original album is not in the catalog`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-2", "Wrath (Deluxe Edition)", "artist-1", "2024-06-01")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-2"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(newAlbum)

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-2"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger stages the artist's own tracks and advances the reviewed watermark`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-2", "New Album", "artist-1", "2024-06-01")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-2"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(newAlbum)
    every { appTrackRepository.findByAlbumId(AlbumId("album-2")) } returns listOf(
      buildAppTrack("new-track-1", "New Song", "artist-1", "Artist One"),
      buildAppTrack("guest-track-1", "Feature by someone else", "artist-2", "Someone Else"),
    )
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.addPlaylistTracks(accessToken, stagingPlaylistId, listOf("new-track-1")) } returns Unit.right()
    every { appArtistRepository.advanceSingularityReviewedUntil(any(), any()) } just runs
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-2"))

    assertThat(result.isRight()).isTrue()
    val expectedReleaseInstant = ReleaseClassifier.parseReleaseDate("2024-06-01")
    verify { appArtistRepository.advanceSingularityReviewedUntil(artistId, expectedReleaseInstant!!) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(stagingPlaylistId)) }
  }

  @Test
  fun `handle DetectSingularityChallenger returns error when the staging playlist is not configured`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-2", "New Album", "artist-1", "2024-06-01")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-2"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(newAlbum)
    every { appTrackRepository.findByAlbumId(AlbumId("album-2")) } returns listOf(
      buildAppTrack("new-track-1", "New Song", "artist-1", "Artist One"),
    )
    every { playlistRepository.findAll() } returns listOf(buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY))

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-2"))

    assertThat(result.isLeft()).isTrue()
    result.mapLeft { assertThat(it).isEqualTo(SingularityError.PLAYLISTS_NOT_CONFIGURED) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips compilation releases`() {
    every { currentUserResolver.userId() } returns userId
    val compilation = buildAppAlbum("comp-1", "Greatest Hits", "artist-1", "2026-09-30", type = "compilation")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("comp-1"))) } returns listOf(compilation)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(compilation)

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("comp-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips live releases by title`() {
    every { currentUserResolver.userId() } returns userId
    val liveAlbum = buildAppAlbum("live-1", "Live at Wacken", "artist-1", "2026-09-30")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("live-1"))) } returns listOf(liveAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(liveAlbum)

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("live-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips live releases detected by track titles`() {
    every { currentUserResolver.userId() } returns userId
    val liveAlbum = buildAppAlbum("live-1", "The Roundhouse Tapes", "artist-1", "2026-09-30")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("live-1"))) } returns listOf(liveAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(liveAlbum)
    every { appTrackRepository.findByAlbumId(AlbumId("live-1")) } returns listOf(
      buildAppTrack("t1", "Song A - Live", "artist-1", albumId = "live-1"),
      buildAppTrack("t2", "Song B (Live at Wacken)", "artist-1", albumId = "live-1"),
      buildAppTrack("t3", "Intro", "artist-1", albumId = "live-1"),
    )

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("live-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips remaster releases`() {
    every { currentUserResolver.userId() } returns userId
    val remaster = buildAppAlbum("rem-1", "Classic Album (Remastered 2026)", "artist-1", "2026-09-30")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("rem-1"))) } returns listOf(remaster)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(remaster)

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("rem-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger stages nothing and advances watermark for a best-of album with only old songs`() {
    every { currentUserResolver.userId() } returns userId
    val oldAlbum = buildAppAlbum("old-1", "In Rock", "artist-1", "1970-06-05")
    val bestOf = buildAppAlbum("best-1", "Deep Purple - the Best Ballade", "artist-1", "2026-09-30")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("best-1"))) } returns listOf(bestOf)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Deep Purple", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(oldAlbum, bestOf)
    every { appTrackRepository.findByAlbumId(AlbumId("best-1")) } returns listOf(
      buildAppTrack("b1", "Child in Time", "artist-1", albumId = "best-1"),
      buildAppTrack("b2", "Wasted Sunsets", "artist-1", albumId = "best-1"),
    )
    every { appTrackRepository.findByAlbumIds(setOf(AlbumId("old-1"))) } returns listOf(
      buildAppTrack("o1", "Child in Time", "artist-1", albumId = "old-1"),
      buildAppTrack("o2", "Wasted Sunsets", "artist-1", albumId = "old-1"),
    )
    every { appArtistRepository.advanceSingularityReviewedUntil(any(), any()) } just runs

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("best-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
    verify { appArtistRepository.advanceSingularityReviewedUntil(artistId, ReleaseClassifier.parseReleaseDate("2026-09-30")!!) }
  }

  @Test
  fun `handle DetectSingularityChallenger stages nothing and advances watermark for a remaster EP with only old songs`() {
    every { currentUserResolver.userId() } returns userId
    val oldAlbum = buildAppAlbum("old-1", "Human Clay", "artist-1", "1999-09-28")
    val ep = buildAppAlbum("ep-1", "Cousins' Creed", "artist-1", "2026-12-11", type = "single")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("ep-1"))) } returns listOf(ep)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Creed", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(oldAlbum, ep)
    every { appTrackRepository.findByAlbumId(AlbumId("ep-1")) } returns listOf(
      buildAppTrack("e1", "Higher - Remastered 2024", "artist-1", albumId = "ep-1"),
      buildAppTrack("e2", "My Sacrifice - Remastered 2026", "artist-1", albumId = "ep-1"),
      buildAppTrack("e3", "My Own Prison", "artist-1", albumId = "ep-1"),
    )
    every { appTrackRepository.findByAlbumIds(setOf(AlbumId("old-1"))) } returns listOf(
      buildAppTrack("o1", "Higher", "artist-1", albumId = "old-1"),
      buildAppTrack("o2", "My Sacrifice", "artist-1", albumId = "old-1"),
      buildAppTrack("o3", "My Own Prison", "artist-1", albumId = "old-1"),
    )
    every { appArtistRepository.advanceSingularityReviewedUntil(any(), any()) } just runs

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("ep-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
    verify { appArtistRepository.advanceSingularityReviewedUntil(artistId, ReleaseClassifier.parseReleaseDate("2026-12-11")!!) }
  }

  @Test
  fun `handle DetectSingularityChallenger stages only new tracks when a new album contains one old and nine new songs`() {
    every { currentUserResolver.userId() } returns userId
    val oldAlbum = buildAppAlbum("old-1", "Old Album", "artist-1", "2020-01-01")
    val newAlbum = buildAppAlbum("new-1", "New Album", "artist-1", "2026-12-11")
    val newSongs = (1..9).map { i -> buildAppTrack("n$i", "Brand New Song $i", "artist-1", albumId = "new-1") }
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("new-1"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Artist One", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(oldAlbum, newAlbum)
    every { appTrackRepository.findByAlbumId(AlbumId("new-1")) } returns listOf(
      buildAppTrack("dup-1", "Old Hit - Remastered 2026", "artist-1", albumId = "new-1"),
    ) + newSongs
    every { appTrackRepository.findByAlbumIds(setOf(AlbumId("old-1"))) } returns listOf(
      buildAppTrack("o1", "Old Hit", "artist-1", albumId = "old-1"),
    )
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    val expectedIds = newSongs.map { it.id.value }
    every { spotifyPlaylist.addPlaylistTracks(accessToken, stagingPlaylistId, expectedIds) } returns Unit.right()
    every { appArtistRepository.advanceSingularityReviewedUntil(any(), any()) } just runs
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("new-1"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.addPlaylistTracks(accessToken, stagingPlaylistId, expectedIds) }
    verify { appArtistRepository.advanceSingularityReviewedUntil(artistId, ReleaseClassifier.parseReleaseDate("2026-12-11")!!) }
    verify { outboxPort.enqueue(DomainOutboxEvent.SyncPlaylistData(stagingPlaylistId)) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips Parkway Drive live album HOME`() {
    every { currentUserResolver.userId() } returns userId
    val liveAlbum = buildAppAlbum("pwd-live", "HOME (Live at the Sydney Opera House)", "artist-1", "2026-12-04")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("pwd-live"))) } returns listOf(liveAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Parkway Drive", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(liveAlbum)

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("pwd-live"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 0) { spotifyPlaylist.addPlaylistTracks(any(), any(), any()) }
  }

  @Test
  fun `handle DetectSingularityChallenger skips live bonus tracks on a new studio album`() {
    every { currentUserResolver.userId() } returns userId
    val newAlbum = buildAppAlbum("album-live-bonus", "New Studio Album", "artist-1", "2026-12-04")
    every { appAlbumRepository.findByAlbumIds(setOf(AlbumId("album-live-bonus"))) } returns listOf(newAlbum)
    every { appArtistRepository.findByArtistIds(setOf(artistId)) } returns listOf(
      buildAppArtist(artistId, "Parkway Drive", currentTrackId = TrackId("current-1"), reviewedUntil = Instant.fromEpochSeconds(0)),
    )
    every { appAlbumRepository.findByArtistId(artistId) } returns listOf(newAlbum)
    every { appTrackRepository.findByAlbumId(AlbumId("album-live-bonus")) } returns listOf(
      buildAppTrack("s1", "Brand New Song", "artist-1", albumId = "album-live-bonus"),
      buildAppTrack("l1", "Glitch - Live at the Sydney Opera House", "artist-1", albumId = "album-live-bonus"),
    )
    every { playlistRepository.findAll() } returns listOf(
      buildPlaylistInfo(endPlaylistId, PlaylistType.SINGULARITY),
      buildPlaylistInfo(stagingPlaylistId, PlaylistType.SINGULARITY_STAGING),
    )
    every { spotifyAccessToken.getValidAccessToken() } returns accessToken
    every { spotifyPlaylist.addPlaylistTracks(accessToken, stagingPlaylistId, listOf("s1")) } returns Unit.right()
    every { appArtistRepository.advanceSingularityReviewedUntil(any(), any()) } just runs
    every { outboxPort.enqueue(any()) } just runs

    val result = service.handle(DomainOutboxEvent.DetectSingularityChallenger("album-live-bonus"))

    assertThat(result.isRight()).isTrue()
    verify(exactly = 1) { spotifyPlaylist.addPlaylistTracks(accessToken, stagingPlaylistId, listOf("s1")) }
    verify { appArtistRepository.advanceSingularityReviewedUntil(artistId, ReleaseClassifier.parseReleaseDate("2026-12-04")!!) }
  }
}
