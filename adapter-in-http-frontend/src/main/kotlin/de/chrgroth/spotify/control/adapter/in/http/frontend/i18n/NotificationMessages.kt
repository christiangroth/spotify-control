package de.chrgroth.spotify.control.adapter.`in`.http.frontend.i18n

import io.quarkus.qute.i18n.Message
import io.quarkus.qute.i18n.MessageBundle

/**
 * UI strings for the notifications page (`templates/notifications.html`), its backing resource and the header bell.
 */
@MessageBundle("notifications")
interface NotificationMessages {

  @Message
  fun notificationsTitle(): String

  @Message
  fun notificationsTabInbox(): String

  @Message
  fun notificationsTabPush(): String

  @Message
  fun notificationsMarkAllRead(): String

  @Message
  fun notificationsEmpty(): String

  @Message
  fun notificationsUnreadLabel(): String

  @Message
  fun notificationsRequestFailedPrefix(): String

  @Message
  fun notificationsNotFoundError(): String

  @Message
  fun notificationsPushDeviceHeading(): String

  @Message
  fun notificationsPushDeviceDescription(): String

  @Message
  fun notificationsPushUnsupported(): String

  @Message
  fun notificationsPushDenied(): String

  @Message
  fun notificationsPushEnableButton(): String

  @Message
  fun notificationsPushDisableButton(): String

  @Message
  fun notificationsPushEnabledStatus(): String

  @Message
  fun notificationsPushDisabledStatus(): String

  @Message
  fun notificationsPushEnabledSuccess(): String

  @Message
  fun notificationsPushDisabledSuccess(): String

  @Message
  fun notificationsPushTestButton(): String

  @Message
  fun notificationsPushTestResult(delivered: Int, devices: Int): String

  @Message
  fun notificationsPushTestNoDevices(): String

  @Message
  fun notificationsPushTypesHeading(): String

  @Message
  fun notificationsPushTypesDescription(): String

  @Message
  fun notificationsPushSettingSaved(): String

  @Message
  fun notificationsPushDevicesHeading(): String

  @Message
  fun notificationsPushDevicesEmpty(): String

  @Message
  fun notificationsPushThisDeviceBadge(): String

  @Message
  fun notificationsPushInvalidSubscriptionError(): String

  @Message
  fun notificationsPushNotConfigurableError(): String

  @Message
  fun notificationsPushKeysUnavailableError(): String

  @Message
  fun notificationsTypePlaylistCheckViolationsChanged(): String

  @Message
  fun notificationsTypePlaylistCheckPassed(): String

  @Message
  fun notificationsTypePlaylistSyncFailed(): String

  @Message
  fun notificationsTypeSpotifyLoginInvalid(): String

  @Message
  fun notificationsTypeWeeklyDigest(): String

  @Message
  fun notificationsTypeArtistDiscographyGapDetected(): String

  @Message
  fun notificationsTypeOutboxPartitionPaused(): String

  @Message
  fun notificationsTypeOutboxPartitionResumed(): String

  @Message
  fun notificationsTypeOutboxTaskFailed(): String

  @Message
  fun notificationsTypeTest(): String

  @Message
  fun notificationsBellLabel(): String
}
