package de.chrgroth.spotify.control.adapter.out.spotify.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class CurrentlyPlayingContextObject(
  val item: JsonElement? = null,
  @SerialName("progress_ms") val progressMs: Long? = null,
  @SerialName("is_playing") val isPlaying: Boolean = false,
)

@Serializable
data class PlaylistTrackObject(
  val item: JsonElement? = null,
  @SerialName("added_at") val addedAt: String? = null,
)

@Serializable
data class PagingPlaylistTrackObject(
  val items: List<PlaylistTrackObject?> = emptyList(),
  val next: String? = null,
  @SerialName("snapshot_id") val snapshotId: String? = null,
)

/**
 * Lenient replacement for the generated PagingSimplifiedTrackObject.
 * All fields are optional so that partial API responses don't cause MissingFieldException.
 */
@Serializable
data class PagingSimplifiedTrackObject(
  val items: List<SimplifiedTrackObject> = emptyList(),
  val next: String? = null,
)

/**
 * Lenient replacement for the generated AlbumObject.
 * All fields are optional so that partial API responses don't cause MissingFieldException.
 */
@Serializable
data class AlbumObject(
  val id: String? = null,
  val name: String? = null,
  val images: List<ImageObject> = emptyList(),
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("release_date_precision") val releaseDatePrecision: String? = null,
  @SerialName("album_type") val albumType: String? = null,
  @SerialName("total_tracks") val totalTracks: Int? = null,
  val artists: List<SimplifiedArtistObject> = emptyList(),
  val tracks: PagingSimplifiedTrackObject = PagingSimplifiedTrackObject(),
)

/**
 * Lenient replacement for the generated SimplifiedAlbumObject.
 * All fields are optional so that partial API responses don't cause MissingFieldException.
 */
@Serializable
data class SimplifiedAlbumObject(
  val id: String? = null,
  val name: String? = null,
  val images: List<ImageObject> = emptyList(),
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("release_date_precision") val releaseDatePrecision: String? = null,
  @SerialName("album_type") val albumType: String? = null,
  @SerialName("total_tracks") val totalTracks: Int? = null,
  val artists: List<SimplifiedArtistObject> = emptyList(),
  @SerialName("external_urls") val externalUrls: ExternalUrlObject? = null,
)

/**
 * Lenient replacement for the generated ArtistDiscographyAlbumObject.
 * All fields are optional so that partial API responses don't cause MissingFieldException.
 */
@Serializable
data class ArtistDiscographyAlbumObject(
  val id: String? = null,
  val name: String? = null,
  val images: List<ImageObject> = emptyList(),
  @SerialName("release_date") val releaseDate: String? = null,
  @SerialName("release_date_precision") val releaseDatePrecision: String? = null,
  @SerialName("album_type") val albumType: String? = null,
  @SerialName("total_tracks") val totalTracks: Int? = null,
  val artists: List<SimplifiedArtistObject> = emptyList(),
  @SerialName("external_urls") val externalUrls: ExternalUrlObject? = null,
  @SerialName("available_markets") val availableMarkets: List<String> = emptyList(),
  @SerialName("album_group") val albumGroup: String? = null,
)

/**
 * Lenient replacement for the generated PagingArtistDiscographyAlbumObject.
 * All fields are optional so that partial API responses don't cause MissingFieldException.
 */
@Serializable
data class PagingArtistDiscographyAlbumObject(
  val items: List<ArtistDiscographyAlbumObject> = emptyList(),
  val next: String? = null,
  val total: Int? = null,
)

/**
 * Wraps the response of GET /v1/me/following?type=artist, which nests the cursor-paged
 * artist list under an "artists" key instead of returning it directly.
 */
@Serializable
data class FollowedArtistsObject(
  val artists: CursorPagingSimplifiedArtistObject? = null,
)
