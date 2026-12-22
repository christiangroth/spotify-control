package de.chrgroth.spotify.control.domain.port.`in`.playlist

import arrow.core.Either
import de.chrgroth.spotify.control.domain.error.DomainError
import de.chrgroth.spotify.control.domain.outbox.DomainOutboxEvent

/** One-time move of the songs in the history playlist released after the history year into their year playlists. */
interface HistoryToYearPlaylistsPort {
  fun enqueueMove()
  fun handle(event: DomainOutboxEvent.MoveHistorySongsToYearPlaylists): Either<DomainError, Unit>
  fun handle(event: DomainOutboxEvent.MovePlaylistTracks): Either<DomainError, Unit>
}
