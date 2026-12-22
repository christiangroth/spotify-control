package de.chrgroth.spotify.control.adapter.`in`.http.frontend.i18n

import io.quarkus.qute.i18n.Message
import io.quarkus.qute.i18n.MessageBundle

/**
 * UI strings specific to the playlists domain (`templates/settings/playlist.html`, `templates/playlist-checks.html`) and
 * the playlist settings/checks endpoints they call. Shared/reusable app-shell strings live in [AppMessages] instead.
 */
@MessageBundle("playlists")
interface PlaylistsMessages {

  // settings/playlist.html
  @Message
  fun settingsTitle(): String

  @Message
  fun settingsSyncNowButton(): String

  @Message
  fun settingsSyncNowSuccess(): String

  @Message
  fun settingsSyncNowErrorPrefix(): String

  @Message
  fun settingsEmptyState(): String

  @Message
  fun settingsToggleSyncTooltip(): String

  @Message("Toggle sync status for {name}")
  fun settingsToggleSyncAriaLabel(name: String): String

  @Message
  fun settingsSyncPlaylistTooltip(): String

  @Message("Sync playlist {name}")
  fun settingsSyncPlaylistAriaLabel(name: String): String

  @Message
  fun settingsSyncStatusUpdatedSuccess(): String

  @Message
  fun settingsSyncStatusUpdateErrorPrefix(): String

  @Message
  fun settingsSyncPlaylistSuccess(): String

  @Message
  fun settingsSyncPlaylistErrorPrefix(): String

  @Message("Show missing artists for {name}")
  fun settingsShowMissingArtistsAriaLabel(name: String): String

  @Message
  fun settingsMissingArtistsModalTitle(): String

  @Message
  fun settingsMissingArtistsModalCloseAriaLabel(): String

  @Message
  fun settingsMissingArtistsCloseButton(): String

  @Message
  fun settingsMissingArtistsLoading(): String

  @Message
  fun settingsMissingArtistsEmptyState(): String

  @Message
  fun settingsMissingArtistsUnknownName(): String

  @Message
  fun settingsMissingArtistsErrorPrefix(): String

  // playlist settings errors (surfaced via /settings/playlist/* JSON responses)
  @Message("Invalid sync status: {syncStatus}")
  fun settingsErrorInvalidSyncStatus(syncStatus: String): String

  @Message
  fun settingsErrorPlaylistNotFound(): String

  @Message("Invalid playlist type: {type}")
  fun settingsErrorInvalidPlaylistType(type: String): String

  @Message
  fun settingsErrorPlaylistTypeConflict(): String

  @Message
  fun settingsErrorPlaylistTypeInactive(): String

  @Message("Sync enqueue failed: {errorCode}")
  fun settingsErrorSyncEnqueueFailed(errorCode: String): String

  // playlist-checks.html
  @Message
  fun checksTitle(): String

  @Message
  fun checksTriggerAllLabel(): String

  @Message
  fun checksTriggerAllSuccess(): String

  @Message
  fun checksTriggerErrorPrefix(): String

  @Message
  fun checksEmptyState(): String

  @Message("Run {checkName} check")
  fun checksTriggerGroupLabel(checkName: String): String

  @Message
  fun checksTriggerGroupSuccess(): String

  @Message
  fun checksNoViolationsPlaceholder(): String

  @Message("Show violations for {checkName} on {playlistName}")
  fun checksShowViolationsAriaLabel(checkName: String, playlistName: String): String

  @Message
  fun checksSelectAllButton(): String

  @Message("Toggle fix for {message}")
  fun checksToggleFixAriaLabel(message: String): String

  @Message
  fun checksFixSuccess(): String

  @Message
  fun checksFixErrorPrefix(): String

  // segmented control / mobile layout
  @Message
  fun segOverview(): String

  @Message
  fun segChecks(): String

  @Message
  fun segChallengers(): String

  @Message
  fun settingsRowSummary(tracks: String, artists: String): String

  @Message
  fun settingsLastSyncLabel(time: String): String

  @Message
  fun settingsCounts(active: String, inactive: String): String

  @Message
  fun settingsFilterActiveOnly(): String

  @Message
  fun settingsFilterShowAll(): String

  @Message
  fun settingsSyncEnabledLabel(): String

  @Message
  fun checksSummary(problems: String): String

  @Message
  fun checksShowAll(): String

  @Message
  fun checksShowProblemsOnly(): String

  @Message
  fun checksAllOk(): String

  @Message
  fun checksViolationCount(count: String): String

  @Message
  fun checksSelectedCount(count: String): String

  @Message
  fun checksApplyFix(): String

  @Message
  fun checksCancelSelection(): String

  @Message
  fun checksReleasesSummary(count: String): String

  @Message
  fun checksReleaseCurrent(): String

  @Message
  fun checksReleaseChosen(): String

  @Message
  fun checksReleaseDateUnknown(): String

  @Message
  fun checksReleaseSpotifyType(type: String): String

  @Message
  fun checksReleaseClassAlbum(): String

  @Message
  fun checksReleaseClassEp(): String

  @Message
  fun checksReleaseClassSingle(): String

  @Message
  fun checksReleaseClassDeluxeOnly(): String

  @Message
  fun checksReleaseClassOther(): String

  @Message
  fun checksReleaseClassUnknown(): String

  @Message
  fun checksReleaseIneligibleLive(): String

  @Message
  fun checksReleaseIneligibleCompilation(): String

  @Message
  fun checksReleaseIneligibleReissue(): String
}
