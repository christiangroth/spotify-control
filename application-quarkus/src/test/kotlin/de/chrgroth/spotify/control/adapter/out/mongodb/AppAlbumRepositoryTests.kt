package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId
import de.chrgroth.spotify.control.domain.port.out.catalog.AppAlbumRepositoryPort
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

@QuarkusTest
class AppAlbumRepositoryTests {

  @Inject
  lateinit var appAlbumRepository: AppAlbumRepositoryPort

  private fun album(suffix: String) = AppAlbum(
    id = AlbumId("album-$suffix-${UUID.randomUUID()}"),
    totalTracks = 10,
    title = "Album $suffix",
    imageLink = "https://img.example.com/cover-$suffix.jpg",
    releaseDate = "2023-01-01",
    releaseDatePrecision = "day",
    type = "album",
    artistId = ArtistId("artist-$suffix"),
    artistName = "Artist $suffix",
    lastSync = kotlin.time.Instant.fromEpochSeconds(1),
  )

  @Test
  fun `upsertAll persists new items and findByAlbumIds returns them`() {
    val item = album("new")
    appAlbumRepository.upsertAll(listOf(item))

    val result = appAlbumRepository.findByAlbumIds(setOf(item.id))

    assertThat(result).hasSize(1)
    assertThat(result[0].id).isEqualTo(item.id)
    assertThat(result[0].title).isEqualTo(item.title)
    assertThat(result[0].artistId).isEqualTo(item.artistId)
    assertThat(result[0].artistName).isEqualTo(item.artistName)
    assertThat(result[0].type).isEqualTo(item.type)
    assertThat(result[0].totalTracks).isEqualTo(item.totalTracks)
    assertThat(result[0].releaseDate).isEqualTo(item.releaseDate)
    assertThat(result[0].lastSync).isNotNull()
  }

  @Test
  fun `upsertAll overwrites existing fields on re-upsert`() {
    val albumId = "album-overwrite-${UUID.randomUUID()}"
    appAlbumRepository.upsertAll(listOf(AppAlbum(id = AlbumId(albumId), title = "Original Title", lastSync = kotlin.time.Instant.fromEpochSeconds(1))))

    appAlbumRepository.upsertAll(listOf(AppAlbum(id = AlbumId(albumId), title = "Updated Title", lastSync = kotlin.time.Instant.fromEpochSeconds(1))))

    val result = appAlbumRepository.findByAlbumIds(setOf(AlbumId(albumId)))
    assertThat(result).hasSize(1)
    assertThat(result[0].title).isEqualTo("Updated Title")
  }

  @Test
  fun `upsertAll persists additional artist fields`() {
    val albumId = "album-multi-artist-${UUID.randomUUID()}"
    val item = AppAlbum(
      id = AlbumId(albumId),
      title = "Collab Album",
      artistId = ArtistId("artist-1"),
      artistName = "Artist One",
      additionalArtistIds = listOf(ArtistId("artist-2")),
      additionalArtistNames = listOf("Artist Two"),
      lastSync = kotlin.time.Instant.fromEpochSeconds(1),
    )
    appAlbumRepository.upsertAll(listOf(item))

    val result = appAlbumRepository.findByAlbumIds(setOf(AlbumId(albumId)))
    assertThat(result).hasSize(1)
    assertThat(result[0].additionalArtistIds).containsExactly(ArtistId("artist-2"))
    assertThat(result[0].additionalArtistNames).containsExactly("Artist Two")
  }

  @Test
  fun `findByAlbumIds returns empty list for unknown albumIds`() {
    val result = appAlbumRepository.findByAlbumIds(setOf(AlbumId("unknown-album-${UUID.randomUUID()}")))
    assertThat(result).isEmpty()
  }

  @Test
  fun `findByAlbumIds returns empty list for empty input`() {
    val result = appAlbumRepository.findByAlbumIds(emptySet())
    assertThat(result).isEmpty()
  }

  @Test
  fun `findByArtistId returns albums for the given artist`() {
    val artistId = ArtistId("artist-find-${UUID.randomUUID()}")
    val album1 = album("a1").copy(artistId = artistId)
    val album2 = album("a2").copy(artistId = artistId)
    val other = album("other").copy(artistId = ArtistId("other-artist-${UUID.randomUUID()}"))
    appAlbumRepository.upsertAll(listOf(album1, album2, other))

    val result = appAlbumRepository.findByArtistId(artistId)

    assertThat(result.map { it.id }).containsExactlyInAnyOrder(album1.id, album2.id)
  }

  @Test
  fun `findByArtistId returns empty list when no albums match`() {
    val artistId = ArtistId("artist-none-${UUID.randomUUID()}")

    val result = appAlbumRepository.findByArtistId(artistId)

    assertThat(result).isEmpty()
  }

  @Test
  fun `findByArtistIds returns albums for all given artists in a single batch`() {
    val artistId1 = ArtistId("artist-bulk1-${UUID.randomUUID()}")
    val artistId2 = ArtistId("artist-bulk2-${UUID.randomUUID()}")
    val album1 = album("bulk1").copy(artistId = artistId1)
    val album2 = album("bulk2").copy(artistId = artistId2)
    val other = album("bulk-other").copy(artistId = ArtistId("other-artist-${UUID.randomUUID()}"))
    appAlbumRepository.upsertAll(listOf(album1, album2, other))

    val result = appAlbumRepository.findByArtistIds(setOf(artistId1, artistId2))

    assertThat(result.map { it.id }).containsExactlyInAnyOrder(album1.id, album2.id)
  }

  @Test
  fun `findByArtistIds returns empty list for empty input`() {
    val result = appAlbumRepository.findByArtistIds(emptySet())
    assertThat(result).isEmpty()
  }

  @Test
  fun `countByArtistIds returns album counts per artist for all given artists in a single batch`() {
    val artistId1 = ArtistId("artist-count1-${UUID.randomUUID()}")
    val artistId2 = ArtistId("artist-count2-${UUID.randomUUID()}")
    val album1 = album("count-bulk1").copy(artistId = artistId1)
    val album2 = album("count-bulk2").copy(artistId = artistId1)
    val album3 = album("count-bulk3").copy(artistId = artistId2)
    val other = album("count-bulk-other").copy(artistId = ArtistId("other-artist-${UUID.randomUUID()}"))
    appAlbumRepository.upsertAll(listOf(album1, album2, album3, other))

    val result = appAlbumRepository.countByArtistIds(setOf(artistId1, artistId2))

    assertThat(result).containsExactlyInAnyOrderEntriesOf(mapOf(artistId1.value to 2L, artistId2.value to 1L))
  }

  @Test
  fun `countByArtistIds returns empty map for empty input`() {
    val result = appAlbumRepository.countByArtistIds(emptySet())
    assertThat(result).isEmpty()
  }

  @Test
  fun `countByAlbumArtistAndTypes counts primary and additional album artist matches of the given types only`() {
    val artistId = ArtistId("artist-disco-${UUID.randomUUID()}")
    val primaryAlbum = album("disco-album").copy(artistId = artistId, type = "album")
    val primarySingle = album("disco-single").copy(artistId = artistId, type = "single")
    val additionalAlbum = album("disco-additional").copy(additionalArtistIds = listOf(ArtistId("someone-else"), artistId), type = "album")
    val compilation = album("disco-compilation").copy(artistId = artistId, type = "compilation")
    val otherArtist = album("disco-other").copy(artistId = ArtistId("other-artist-${UUID.randomUUID()}"), type = "album")
    appAlbumRepository.upsertAll(listOf(primaryAlbum, primarySingle, additionalAlbum, compilation, otherArtist))

    val result = appAlbumRepository.countByAlbumArtistAndTypes(artistId, setOf("album", "single"))

    assertThat(result).isEqualTo(3L)
  }

  @Test
  fun `countByAlbumArtistAndTypes returns zero for empty types`() {
    val artistId = ArtistId("artist-disco-empty-${UUID.randomUUID()}")
    appAlbumRepository.upsertAll(listOf(album("disco-empty").copy(artistId = artistId)))

    assertThat(appAlbumRepository.countByAlbumArtistAndTypes(artistId, emptySet())).isEqualTo(0L)
  }

  @Test
  fun `findRecentlySynced returns albums ordered by lastSync descending`() {
    val older = album("recent-older")
    appAlbumRepository.upsertAll(listOf(older))
    Thread.sleep(5)
    val newer = album("recent-newer")
    appAlbumRepository.upsertAll(listOf(newer))

    val ids = appAlbumRepository.findRecentlySynced(offset = 0, limit = 10000).map { it.id }

    assertThat(ids.indexOf(newer.id)).isLessThan(ids.indexOf(older.id))
  }

  @Test
  fun `searchByTitle matches case-insensitively by substring`() {
    val suffix = UUID.randomUUID().toString()
    appAlbumRepository.upsertAll(listOf(album("search-$suffix").copy(title = "The Search Album $suffix")))

    val result = appAlbumRepository.searchByTitle("search album $suffix".uppercase(), 10)

    assertThat(result.map { it.title }).containsExactly("The Search Album $suffix")
  }

  @Test
  fun `searchByTitle returns empty list when nothing matches`() {
    val result = appAlbumRepository.searchByTitle("no-such-album-${UUID.randomUUID()}", 10)
    assertThat(result).isEmpty()
  }

  @Test
  fun `searchByTitle honors limit`() {
    val suffix = UUID.randomUUID().toString()
    appAlbumRepository.upsertAll(
      listOf(
        album("limit1-$suffix").copy(title = "Limit Album One $suffix"),
        album("limit2-$suffix").copy(title = "Limit Album Two $suffix"),
      ),
    )

    val result = appAlbumRepository.searchByTitle("Limit Album", 1)

    assertThat(result).hasSize(1)
  }

  @Test
  fun `deleteByArtistId deletes only albums for the given artist`() {
    val artistId = ArtistId("artist-delete-${UUID.randomUUID()}")
    val toDelete1 = album("delete1").copy(artistId = artistId)
    val toDelete2 = album("delete2").copy(artistId = artistId)
    val other = album("keep").copy(artistId = ArtistId("other-artist-${UUID.randomUUID()}"))
    appAlbumRepository.upsertAll(listOf(toDelete1, toDelete2, other))

    appAlbumRepository.deleteByArtistId(artistId)

    assertThat(appAlbumRepository.findByArtistId(artistId)).isEmpty()
    assertThat(appAlbumRepository.findByAlbumIds(setOf(other.id))).hasSize(1)
  }

  @Test
  fun `countAll returns total number of albums`() {
    val before = appAlbumRepository.countAll()
    val album1 = album("count1")
    val album2 = album("count2")
    appAlbumRepository.upsertAll(listOf(album1, album2))

    val after = appAlbumRepository.countAll()

    assertThat(after).isEqualTo(before + 2)
  }
}
