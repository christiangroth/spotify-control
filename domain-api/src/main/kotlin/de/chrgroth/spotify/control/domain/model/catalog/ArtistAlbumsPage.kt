package de.chrgroth.spotify.control.domain.model.catalog

/**
 * Result of a single page from the Spotify artist albums API.
 * Albums carry their full metadata as returned by the discography endpoint, so callers
 * do not need a separate request to fetch metadata for newly discovered albums.
 * [totalAlbums] is the total number of releases Spotify reports for the requested album groups
 * (across all pages), or null if the response did not contain it.
 */
data class ArtistAlbumsPage(
  val albums: List<AppAlbum>,
  val nextUrl: String?,
  val totalAlbums: Int? = null,
)
