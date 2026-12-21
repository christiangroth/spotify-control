package de.chrgroth.spotify.control.domain.port.out.catalog

import de.chrgroth.spotify.control.domain.model.catalog.AlbumId
import de.chrgroth.spotify.control.domain.model.catalog.AppAlbum
import de.chrgroth.spotify.control.domain.model.catalog.ArtistId

interface AppAlbumRepositoryPort {
  fun upsertAll(items: List<AppAlbum>)
  fun countAll(): Long
  fun findAll(): List<AppAlbum>
  fun searchByTitle(filter: String, limit: Int): List<AppAlbum>
  fun findByAlbumIds(albumIds: Set<AlbumId>): List<AppAlbum>
  fun findByArtistId(artistId: ArtistId): List<AppAlbum>
  fun findByArtistIds(artistIds: Set<ArtistId>): List<AppAlbum>
  fun countByArtistIds(artistIds: Set<ArtistId>): Map<String, Long>

  /**
   * Counts albums where [artistId] is an album artist (primary or additional) and whose type is one of [types].
   */
  fun countByAlbumArtistAndTypes(artistId: ArtistId, types: Set<String>): Long
  fun findRecentlySynced(offset: Int, limit: Int): List<AppAlbum>
  fun deleteByArtistId(artistId: ArtistId)
  fun deleteAll()
}
