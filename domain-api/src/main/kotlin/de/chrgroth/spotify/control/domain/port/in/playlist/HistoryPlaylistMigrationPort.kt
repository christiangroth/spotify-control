package de.chrgroth.spotify.control.domain.port.`in`.playlist

import arrow.core.Either
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent

/** One-time migration of the "All" playlist into the "2017-history" playlist. */
interface HistoryPlaylistMigrationPort {
  /** Refreshes the playlist metadata and enqueues the migration behind it. */
  fun enqueueMigration()
  fun handle(event: DomainOutboxEvent.MigrateAllToHistoryPlaylist): Either<DomainError, Unit>
  fun handle(event: DomainOutboxEvent.AddPlaylistTracks): Either<DomainError, Unit>
}
