package de.chrgroth.spotify.control.domain.outbox

import de.chrgroth.quarkus.outbox.domain.ApplicationOutboxEvent
import de.chrgroth.quarkus.outbox.domain.OutboxEventPriority
import de.chrgroth.spotify.control.domain.model.playback.aggregation.AggregationPeriodType
import kotlinx.datetime.LocalDate

sealed interface DomainOutboxEvent : ApplicationOutboxEvent {
  override val partition: DomainOutboxPartition
  override val priority: OutboxEventPriority get() = OutboxEventPriority.MEDIUM
  override val serializePayload: String

  data class FetchPlaybackData(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.ToSpotifyPlayback
    override val priority = OutboxEventPriority.HIGH
    override val serializePayload = ""

    companion object {
      const val KEY = "FetchPlaybackData"
    }
  }

  data class UpdateUserProfile(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.ToSpotifyUser
    override val serializePayload = ""

    companion object {
      const val KEY = "UpdateUserProfile"
    }
  }

  data class SyncPlaylistInfo(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = ""

    companion object {
      const val KEY = "SyncPlaylistInfo"
    }
  }

  /**
   * Syncs track data for a specific page of a playlist.
   * [nextUrl] is the Spotify API URL for the page to fetch; `null` means fetch the first page.
   * [snapshotId] is the Spotify snapshot ID observed when the previous page was fetched; `null` for the first page.
   * If the fetched page's snapshot ID differs from [snapshotId], the sync restarts from the first page.
   * The deduplication key includes both [snapshotId] and [nextUrl] so that each page+snapshot combination
   * can be queued independently while retries of the same page are still correctly deduplicated.
   * payload: "$playlistId" for the first page;
   *          "$playlistId\n$snapshotId\n$nextUrl" for subsequent pages.
   * Legacy payload (no snapshotId): "$playlistId\n$nextUrl" — parsed with snapshotId=null.
   */
  data class SyncPlaylistData(val playlistId: String, val nextUrl: String? = null, val snapshotId: String? = null) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$playlistId:${snapshotId ?: ""}:${nextUrl ?: ""}"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = when {
      nextUrl == null -> playlistId
      snapshotId != null -> "$playlistId\n$snapshotId\n$nextUrl"
      else -> "$playlistId\n$nextUrl"
    }

    companion object {
      const val KEY = "SyncPlaylistData"
      fun fromPayload(payload: String): SyncPlaylistData {
        val firstNewline = payload.indexOf('\n')
        if (firstNewline < 0) {
          return SyncPlaylistData(playlistId = payload.substringAfter(':'))
        }
        val playlistId = payload.substring(0, firstNewline).substringAfter(':')
        val afterFirst = payload.substring(firstNewline + 1)
        val secondNewline = afterFirst.indexOf('\n')
        return if (secondNewline < 0) {
          // Legacy format: no snapshotId
          SyncPlaylistData(playlistId, afterFirst)
        } else {
          // New format: snapshotId\nnextUrl
          val snapshotId = afterFirst.substring(0, secondNewline).takeIf { it.isNotEmpty() }
          val nextUrl = afterFirst.substring(secondNewline + 1)
          SyncPlaylistData(playlistId, nextUrl, snapshotId)
        }
      }
    }
  }

  data class RebuildPlaybackData(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildPlaybackData"
    }
  }

  data class AppendPlaybackData(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "AppendPlaybackData"
    }
  }

  /**
   * Syncs genres and images for a single artist from the Spotify API and updates app_artist.
   * Deduplication is by artistId only (artist data is shared across users).
   * [fromPlaylist] records whether this artist was discovered via a synced playlist rather than playback history,
   * which determines whether a newly discovered artist starts out as SYNC_ASSUMPTION or SHALLOW_ASSUMPTION.
   * payload: "$artistId" for legacy events (fromPlaylist=false); "$artistId\n$fromPlaylist" otherwise.
   */
  data class SyncArtistDetails(val artistId: String, val fromPlaylist: Boolean = false) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId"
    override val partition = DomainOutboxPartition.ToSpotifyCatalog
    override val groupId = artistId
    override val serializePayload = "$artistId\n$fromPlaylist"

    companion object {
      const val KEY = "SyncArtistDetails"
      const val LEGACY_KEY = "EnrichArtistDetails"
      fun fromPayload(payload: String): SyncArtistDetails {
        val newlineIndex = payload.indexOf('\n')
        return if (newlineIndex < 0) {
          SyncArtistDetails(artistId = payload.substringBefore(':'))
        } else {
          SyncArtistDetails(
            artistId = payload.substring(0, newlineIndex).substringBefore(':'),
            fromPlaylist = payload.substring(newlineIndex + 1).toBoolean(),
          )
        }
      }
    }
  }

  /**
   * Syncs a single album by fetching all its tracks via GET /v1/albums/{id}.
   * All returned tracks are upserted. Does not enqueue further artist syncs, to avoid
   * an unbounded fanout into artists without playback events.
   * payload = albumId
   */
  data class SyncAlbumDetails(val albumId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$albumId"
    override val partition = DomainOutboxPartition.ToSpotifyCatalog
    override val groupId = albumId
    override val serializePayload = albumId

    companion object {
      const val KEY = "SyncAlbumDetails"
      fun fromPayload(payload: String): SyncAlbumDetails = SyncAlbumDetails(payload)
    }
  }

  /**
   * Syncs all album IDs for a single artist from the Spotify API and enqueues
   * SyncAlbumDetails for any albums not yet in the catalog.
   * Each page is fetched in a separate outbox task to avoid rate limit bursts.
   * Deduplication is by artistId and nextUrl so that each page can be queued independently.
   * payload: "$artistId" for the first page;
   *          "$artistId\n$nextUrl" for subsequent pages.
   */
  /**
   * Syncs one page of an artist's discography. [fullScan] forces paging through all pages even if a page
   * contains only known albums (set when a gap between Spotify's total and the local catalog was detected).
   * payload = artistId | artistId + LF + nextUrl (legacy, no fullScan) | artistId + LF + "fullScan" + LF + nextUrl
   */
  data class SyncArtistAlbums(val artistId: String, val nextUrl: String? = null, val fullScan: Boolean = false) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId:${nextUrl ?: ""}${if (fullScan) ":$FULL_SCAN_MARKER" else ""}"
    override val partition = DomainOutboxPartition.ToSpotifyCatalog
    override val groupId = artistId
    override val serializePayload = when {
      nextUrl == null && !fullScan -> artistId
      !fullScan -> "$artistId\n$nextUrl"
      else -> "$artistId\n$FULL_SCAN_MARKER\n${nextUrl ?: ""}"
    }

    companion object {
      const val KEY = "SyncArtistAlbums"
      private const val FULL_SCAN_MARKER = "fullScan"
      fun fromPayload(payload: String): SyncArtistAlbums {
        val newlineIndex = payload.indexOf('\n')
        if (newlineIndex < 0) {
          return SyncArtistAlbums(artistId = payload.substringBefore(':'))
        }
        val artistId = payload.substring(0, newlineIndex).substringBefore(':')
        val rest = payload.substring(newlineIndex + 1)
        return if (rest.startsWith("$FULL_SCAN_MARKER\n")) {
          SyncArtistAlbums(artistId, rest.substringAfter('\n').takeIf { it.isNotEmpty() }, fullScan = true)
        } else {
          // Legacy format: no fullScan flag
          SyncArtistAlbums(artistId, rest)
        }
      }
    }
  }

  /**
   * Syncs the current user's followed artists from the Spotify API (GET /v1/me/following?type=artist)
   * and diffs the result against AppArtist.followed to update follow status.
   */
  data class SyncFollowedArtists(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.ToSpotifyUser
    override val serializePayload = ""

    companion object {
      const val KEY = "SyncFollowedArtists"
    }
  }

  /**
   * Confirms an artist's guessed sync status as SYNC, re-enqueues its album sync and
   * rebuilds playback aggregations.
   * payload = artistId
   */
  data class ConfirmArtistSync(val artistId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId"
    override val partition = DomainOutboxPartition.Domain
    override val groupId = artistId
    override val serializePayload = artistId

    companion object {
      const val KEY = "ConfirmArtistSync"
      fun fromPayload(payload: String): ConfirmArtistSync = ConfirmArtistSync(payload)
    }
  }

  /**
   * Confirms an artist's guessed sync status as SHALLOW, removes its cached albums and
   * tracks, and rebuilds playback aggregations.
   * payload = artistId
   */
  data class ConfirmArtistShallow(val artistId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId"
    override val partition = DomainOutboxPartition.Domain
    override val groupId = artistId
    override val serializePayload = artistId

    companion object {
      const val KEY = "ConfirmArtistShallow"
      fun fromPayload(payload: String): ConfirmArtistShallow = ConfirmArtistShallow(payload)
    }
  }

  /**
   * Re-enqueues sync events for all known artists, tracks, and albums in the catalog
   * so that they are refreshed from Spotify.
   * Deduplication ensures only one instance is queued at a time.
   */
  data class ResyncCatalog(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "ResyncCatalog"
    }
  }

  /**
   * Deletes all catalog data (artists, albums, tracks), deactivates all playlist syncs
   * and deletes all playlist checks.
   */
  data class WipeCatalog(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "WipeCatalog"
    }
  }

  /**
   * Runs playlist checks for the user's playlist.
   * [checkType] restricts the run to a single check; `null` runs all applicable checks.
   * payload = "$playlistId" when [checkType] is null; "$playlistId\n$checkType" otherwise.
   */
  data class RunPlaylistChecks(val playlistId: String, val checkType: String? = null) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$playlistId:${checkType ?: ""}"
    override val partition = DomainOutboxPartition.Domain
    override val groupId = playlistId
    override val serializePayload = if (checkType == null) playlistId else "$playlistId\n$checkType"

    companion object {
      const val KEY = "RunPlaylistChecks"
      fun fromPayload(payload: String): RunPlaylistChecks {
        val newlineIndex = payload.indexOf('\n')
        return if (newlineIndex < 0) {
          RunPlaylistChecks(playlistId = payload.substringAfter(':'))
        } else {
          RunPlaylistChecks(playlistId = payload.substring(0, newlineIndex), checkType = payload.substring(newlineIndex + 1))
        }
      }
    }
  }

  /**
   * Applies the fix action of a playlist check to a playlist via the Spotify write API, restricted to
   * [violationIds], then re-enqueues [SyncPlaylistData] to refresh the local mirror.
   * The deduplication key includes the sorted [violationIds] so that distinct partial fixes for the
   * same playlist/check can be queued independently instead of deduplicating against each other.
   * payload = "$playlistId\n$checkType\n${violationIds sorted and comma-joined}"
   */
  data class FixPlaylistCheck(val playlistId: String, val checkType: String, val violationIds: Set<String> = emptySet()) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$playlistId:$checkType:${violationIds.sorted().joinToString(",")}"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = "$playlistId\n$checkType\n${violationIds.sorted().joinToString(",")}"

    companion object {
      const val KEY = "FixPlaylistCheck"
      fun fromPayload(payload: String): FixPlaylistCheck {
        val firstNewline = payload.indexOf('\n')
        val playlistId = payload.substring(0, firstNewline)
        val afterPlaylistId = payload.substring(firstNewline + 1)
        val secondNewline = afterPlaylistId.indexOf('\n')
        if (secondNewline < 0) {
          // Legacy format: no violationIds
          return FixPlaylistCheck(playlistId, afterPlaylistId)
        }
        val checkType = afterPlaylistId.substring(0, secondNewline)
        val idsPart = afterPlaylistId.substring(secondNewline + 1)
        val violationIds = if (idsPart.isEmpty()) emptySet() else idsPart.split(",").toSet()
        return FixPlaylistCheck(playlistId, checkType, violationIds)
      }
    }
  }

  /**
   * Triggers aggregation of playback data for a specific period.
   * payload = "${type.name}:${periodStart}"
   */
  data class AggregatePlaybackData(val type: AggregationPeriodType, val periodStart: LocalDate) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:${type.name}:$periodStart"
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = "${type.name}:$periodStart"

    companion object {
      const val KEY = "AggregatePlaybackData"
      fun fromPayload(payload: String): AggregatePlaybackData {
        val firstColon = payload.indexOf(':')
        require(firstColon > 0) { "Invalid AggregatePlaybackData payload: $payload" }
        val secondColon = payload.indexOf(':', firstColon + 1)
        return if (secondColon < 0) {
          AggregatePlaybackData(
            type = AggregationPeriodType.valueOf(payload.substring(0, firstColon)),
            periodStart = LocalDate.parse(payload.substring(firstColon + 1)),
          )
        } else {
          // Legacy format: "${userId}:${type}:${periodStart}"
          AggregatePlaybackData(
            type = AggregationPeriodType.valueOf(payload.substring(firstColon + 1, secondColon)),
            periodStart = LocalDate.parse(payload.substring(secondColon + 1)),
          )
        }
      }
    }
  }

  /**
   * Deletes all playback aggregation documents and re-enqueues [AggregatePlaybackData]
   * for every period (day/week/month/quarter/year) covered by the existing playback history.
   */
  data class RebuildAllAggregations(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildAllAggregations"
    }
  }

  /**
   * Rebuilds the precomputed Playlist Checks Tab dashboard read model (see ADR-0014). Deduplicated so that
   * a "run all checks" burst enqueuing one [RunPlaylistChecks] per playlist collapses into a single rebuild,
   * instead of one full rebuild per playlist.
   */
  data class RebuildPlaylistChecksDashboard(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildPlaylistChecksDashboard"
    }
  }

  /**
   * Rebuilds the precomputed Playlist Settings Tab read model (see ADR-0014). Deduplicated so
   * that multiple triggers in quick succession (e.g. several playlist syncs) collapse into one rebuild.
   */
  data class RebuildPlaylistSettingsView(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildPlaylistSettingsView"
    }
  }

  /**
   * Rebuilds the precomputed Dashboard read model (see ADR-0014). Deduplicated so that bursts of
   * triggers from its several source services (playlist sync, playlist checks, playback aggregation,
   * playback append, catalog sync) collapse into one rebuild.
   */
  data class RebuildDashboardReadModel(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildDashboardReadModel"
    }
  }

  /**
   * Rebuilds the precomputed Follow Suggestions read model (see ADR-0014). Deduplicated so that bursts of
   * triggers from its unrelated source services (followed-artists sync, weekly playback aggregation) collapse
   * into one rebuild.
   */
  data class RebuildFollowSuggestions(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildFollowSuggestions"
    }
  }

  /**
   * Rebuilds the precomputed Singularity Suggestions read model (see ADR-0014). Deduplicated so that bursts of
   * triggers from its unrelated source services (weekly playback aggregation, manual singularityIncluded changes)
   * collapse into one rebuild.
   */
  data class RebuildSingularitySuggestions(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.Domain
    override val groupId = KEY
    override val serializePayload = ""

    companion object {
      const val KEY = "RebuildSingularitySuggestions"
    }
  }

  /**
   * Accepts an open singularity challenger: replaces the artist's current track on "End of the Road" with
   * [trackId], removes [trackId] from "Start of the Road", and sets AppArtist.singularityCurrentTrackAddedAt
   * to now. payload = "$artistId\n$trackId"
   */
  data class AcceptSingularityChallenger(val artistId: String, val trackId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId:$trackId"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = "$artistId\n$trackId"

    companion object {
      const val KEY = "AcceptSingularityChallenger"
      fun fromPayload(payload: String): AcceptSingularityChallenger {
        val newlineIndex = payload.indexOf('\n')
        return AcceptSingularityChallenger(payload.substring(0, newlineIndex), payload.substring(newlineIndex + 1))
      }
    }
  }

  /**
   * Discards an open singularity challenger: removes [trackId] from "Start of the Road" only.
   * payload = "$artistId\n$trackId"
   */
  data class DiscardSingularityChallenger(val artistId: String, val trackId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$artistId:$trackId"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = "$artistId\n$trackId"

    companion object {
      const val KEY = "DiscardSingularityChallenger"
      fun fromPayload(payload: String): DiscardSingularityChallenger {
        val newlineIndex = payload.indexOf('\n')
        return DiscardSingularityChallenger(payload.substring(0, newlineIndex), payload.substring(newlineIndex + 1))
      }
    }
  }

  /**
   * Enqueued after an album's tracks are synced (see CatalogService.syncAlbumDetails); a no-op unless the
   * album's main artist is fully synced ([de.chrgroth.spotify.control.domain.model.catalog.ArtistSyncStatus.SYNC])
   * and already has a current track on "End of the Road". Stages the artist's own track(s) from the album on
   * "Start of the Road" as challengers when the album's release date is after the artist's
   * singularityReviewedUntil watermark and the album does not classify as a reissue (see
   * [de.chrgroth.spotify.control.domain.catalog.release.ReleaseClassifier], shared with issue #824). Advances
   * singularityReviewedUntil to the release date once staged, so the same release is not staged again.
   * payload = albumId
   */
  data class DetectSingularityChallenger(val albumId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$albumId"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = albumId

    companion object {
      const val KEY = "DetectSingularityChallenger"
      fun fromPayload(payload: String): DetectSingularityChallenger = DetectSingularityChallenger(payload)
    }
  }

  /**
   * Enqueued after every playlist sync completes (see PlaylistService.syncPlaylistData); a no-op unless
   * [playlistId] is the "End of the Road" or "Start of the Road" playlist. Detects a full manual swap done
   * directly in Spotify (artist track on "End of the Road" replaced by a track that is no longer staged on
   * "Start of the Road") and reconciles AppArtist.singularityCurrentTrackAddedAt/singularityCurrentTrackId
   * accordingly, equivalent to what accepting the challenger through the app would have done.
   * payload = playlistId
   */
  data class ReconcileSingularityTracking(val playlistId: String) : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = "$KEY:$playlistId"
    override val partition = DomainOutboxPartition.Domain
    override val groupId = playlistId
    override val serializePayload = playlistId

    companion object {
      const val KEY = "ReconcileSingularityTracking"
      fun fromPayload(payload: String): ReconcileSingularityTracking = ReconcileSingularityTracking(payload)
    }
  }

  /**
   * One-time move of the songs in the history playlist that were released after the history year into the year playlist
   * of their release year (see HistoryToYearPlaylistsService). Only enqueues [MovePlaylistTracks] batches.
   * payload = ""
   */
  data class MoveHistorySongsToYearPlaylists(val placeholder: String = "") : DomainOutboxEvent {
    override val key = KEY
    override val deduplicationKey = KEY
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist
    override val serializePayload = ""

    companion object {
      const val KEY = "MoveHistorySongsToYearPlaylists"
    }
  }

  /**
   * Removes [removeTrackIds] from [sourcePlaylistId], then appends up to 100 [addTrackIds] to [targetPlaylistId] in
   * Spotify and enqueues a [SyncPlaylistData] for both. Removing first keeps a retry free of duplicates: removing again
   * is a no-op, and the add is a single Spotify call.
   * payload = "$sourcePlaylistId\n$targetPlaylistId\n${removeTrackIds comma-joined}\n${addTrackIds comma-joined}"
   */
  data class MovePlaylistTracks(
    val sourcePlaylistId: String,
    val targetPlaylistId: String,
    val removeTrackIds: List<String>,
    val addTrackIds: List<String>,
  ) : DomainOutboxEvent {
    override val key = KEY
    override val serializePayload = listOf(sourcePlaylistId, targetPlaylistId, removeTrackIds.joinToString(","), addTrackIds.joinToString(",")).joinToString("\n")
    override val deduplicationKey = "$KEY:$sourcePlaylistId:$targetPlaylistId:${serializePayload.hashCode()}"
    override val partition = DomainOutboxPartition.ToSpotifyPlaylist

    companion object {
      const val KEY = "MovePlaylistTracks"
      fun fromPayload(payload: String): MovePlaylistTracks {
        val parts = payload.split('\n')
        fun ids(index: Int) = parts.getOrNull(index)?.takeIf { it.isNotEmpty() }?.split(",").orEmpty()
        return MovePlaylistTracks(parts[0], parts[1], ids(2), ids(3))
      }
    }
  }

  companion object {
    val allKeys: List<String> = listOf(
      FetchPlaybackData.KEY,
      UpdateUserProfile.KEY,
      SyncPlaylistInfo.KEY,
      SyncPlaylistData.KEY,
      RebuildPlaybackData.KEY,
      AppendPlaybackData.KEY,
      SyncArtistDetails.KEY,
      SyncArtistAlbums.KEY,
      SyncAlbumDetails.KEY,
      SyncFollowedArtists.KEY,
      ConfirmArtistSync.KEY,
      ConfirmArtistShallow.KEY,
      ResyncCatalog.KEY,
      WipeCatalog.KEY,
      RunPlaylistChecks.KEY,
      FixPlaylistCheck.KEY,
      AggregatePlaybackData.KEY,
      RebuildAllAggregations.KEY,
      RebuildPlaylistChecksDashboard.KEY,
      RebuildPlaylistSettingsView.KEY,
      RebuildDashboardReadModel.KEY,
      RebuildFollowSuggestions.KEY,
      RebuildSingularitySuggestions.KEY,
      AcceptSingularityChallenger.KEY,
      DiscardSingularityChallenger.KEY,
      ReconcileSingularityTracking.KEY,
      DetectSingularityChallenger.KEY,
      MoveHistorySongsToYearPlaylists.KEY,
      MovePlaylistTracks.KEY,
    )

    @Suppress("CyclomaticComplexMethod")
    fun fromKey(key: String, payload: String): DomainOutboxEvent = when (key) {
      FetchPlaybackData.KEY -> FetchPlaybackData()
      UpdateUserProfile.KEY -> UpdateUserProfile()
      SyncPlaylistInfo.KEY -> SyncPlaylistInfo()
      SyncPlaylistData.KEY -> SyncPlaylistData.fromPayload(payload)
      RebuildPlaybackData.KEY -> RebuildPlaybackData()
      AppendPlaybackData.KEY -> AppendPlaybackData()
      SyncArtistDetails.KEY, SyncArtistDetails.LEGACY_KEY -> SyncArtistDetails.fromPayload(payload)
      SyncArtistAlbums.KEY -> SyncArtistAlbums.fromPayload(payload)
      SyncAlbumDetails.KEY -> SyncAlbumDetails.fromPayload(payload)
      SyncFollowedArtists.KEY -> SyncFollowedArtists()
      ConfirmArtistSync.KEY -> ConfirmArtistSync.fromPayload(payload)
      ConfirmArtistShallow.KEY -> ConfirmArtistShallow.fromPayload(payload)
      ResyncCatalog.KEY -> ResyncCatalog()
      WipeCatalog.KEY -> WipeCatalog()
      RunPlaylistChecks.KEY -> RunPlaylistChecks.fromPayload(payload)
      FixPlaylistCheck.KEY -> FixPlaylistCheck.fromPayload(payload)
      AggregatePlaybackData.KEY -> AggregatePlaybackData.fromPayload(payload)
      RebuildAllAggregations.KEY -> RebuildAllAggregations()
      RebuildPlaylistChecksDashboard.KEY -> RebuildPlaylistChecksDashboard()
      RebuildPlaylistSettingsView.KEY -> RebuildPlaylistSettingsView()
      RebuildDashboardReadModel.KEY -> RebuildDashboardReadModel()
      RebuildFollowSuggestions.KEY -> RebuildFollowSuggestions()
      RebuildSingularitySuggestions.KEY -> RebuildSingularitySuggestions()
      AcceptSingularityChallenger.KEY -> AcceptSingularityChallenger.fromPayload(payload)
      DiscardSingularityChallenger.KEY -> DiscardSingularityChallenger.fromPayload(payload)
      ReconcileSingularityTracking.KEY -> ReconcileSingularityTracking.fromPayload(payload)
      DetectSingularityChallenger.KEY -> DetectSingularityChallenger.fromPayload(payload)
      MoveHistorySongsToYearPlaylists.KEY -> MoveHistorySongsToYearPlaylists()
      MovePlaylistTracks.KEY -> MovePlaylistTracks.fromPayload(payload)
      else -> throw IllegalArgumentException("Unknown outbox event type: $key")
    }
  }
}
