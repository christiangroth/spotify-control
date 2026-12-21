package de.chrgroth.spotify.control.domain.error

sealed interface DomainError {
  val code: String
}

enum class AuthError(override val code: String) : DomainError {
  ANOTHER_USER_ALREADY_REGISTERED("AUTH-001"),
  TOKEN_EXCHANGE_FAILED("AUTH-002"),
  PROFILE_FETCH_FAILED("AUTH-003"),
  TOKEN_REFRESH_FAILED("AUTH-004"),
  UNEXPECTED("AUTH-099"),
  ;
}

enum class ApiTokenError(override val code: String) : DomainError {
  TOKEN_NOT_FOUND("APITOKEN-001"),
  NAME_BLANK("APITOKEN-002"),
  NO_SCOPES("APITOKEN-003"),
  ;
}

enum class NotificationError(override val code: String) : DomainError {
  NOTIFICATION_NOT_FOUND("NOTIFICATION-001"),
  INVALID_SUBSCRIPTION("NOTIFICATION-002"),
  NOT_CONFIGURABLE("NOTIFICATION-003"),
  VAPID_KEYS_UNAVAILABLE("NOTIFICATION-004"),
  ;
}

enum class OAuthError(override val code: String) : DomainError {
  SPOTIFY_DENIED("OAUTH-001"),
  INVALID_REQUEST("OAUTH-002"),
  STATE_MISMATCH("OAUTH-003"),
  ;
}

enum class TokenError(override val code: String) : DomainError {
  ENCRYPTION_FAILED("TOKEN-001"),
  DECRYPTION_FAILED("TOKEN-002"),
  INVALID_FORMAT("TOKEN-003"),
  ;
}

enum class PlaybackError(override val code: String) : DomainError {
  RECENTLY_PLAYED_FETCH_FAILED("PLAY-001"),
  CURRENTLY_PLAYING_FETCH_FAILED("PLAY-002"),
  ;
}

enum class SyncError(override val code: String) : DomainError {
  ARTIST_DETAILS_FETCH_FAILED("SYNC-001"),
  TRACK_DETAILS_FETCH_FAILED("SYNC-002"),
  FOLLOWED_ARTISTS_FETCH_FAILED("SYNC-003"),
  ;
}

enum class PlaylistSyncError(override val code: String) : DomainError {
  PLAYLIST_FETCH_FAILED("PLAYLIST-001"),
  PLAYLIST_NOT_FOUND("PLAYLIST-002"),
  PLAYLIST_TRACKS_FETCH_FAILED("PLAYLIST-003"),
  PLAYLIST_SYNC_INACTIVE("PLAYLIST-004"),
  PLAYLIST_NOT_ACTIVE("PLAYLIST-005"),
  PLAYLIST_TYPE_CONFLICT("PLAYLIST-006"),
  PLAYLIST_FETCH_EMPTY("PLAYLIST-007"),
  ;
}

enum class ArtistSettingsError(override val code: String) : DomainError {
  ARTIST_NOT_FOUND("ARTIST-001"),
  ;
}

enum class PlaylistFixError(override val code: String) : DomainError {
  FIX_NOT_FOUND("FIX-001"),
  PLAYLIST_NOT_FOUND("FIX-002"),
  FIX_FAILED("FIX-003"),
  NO_VIOLATIONS_SELECTED("FIX-004"),
  ;
}

enum class SingularityError(override val code: String) : DomainError {
  CHALLENGER_NOT_FOUND("SINGULARITY-001"),
  PLAYLISTS_NOT_CONFIGURED("SINGULARITY-002"),
  ;
}

data class SpotifyRateLimitError(val retryAfter: kotlin.time.Duration) : DomainError {
  override val code: String = "SPOTIFY-429"
}
