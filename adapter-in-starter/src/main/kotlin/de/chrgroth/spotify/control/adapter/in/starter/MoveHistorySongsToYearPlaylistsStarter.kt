package de.chrgroth.spotify.control.adapter.`in`.starter

import de.chrgroth.quarkus.starters.domain.Starter
import de.chrgroth.spotify.control.domain.port.`in`.playlist.HistoryToYearPlaylistsPort
import jakarta.enterprise.context.ApplicationScoped

// Moves the songs of the history playlist released after the history year (e.g. 2018+ in "history-2017") into the
// year playlist of their release year, adding them only if the song is not on it yet (see HistoryToYearPlaylistsService).
// The work runs via the outbox; without a synced history playlist it logs a WARN and does nothing.
@ApplicationScoped
@Suppress("Unused")
class MoveHistorySongsToYearPlaylistsStarter(
  private val historyToYearPlaylists: HistoryToYearPlaylistsPort,
) : Starter {

  override val id = "MoveHistorySongsToYearPlaylistsStarter-v1"

  override fun execute() {
    historyToYearPlaylists.enqueueMove()
  }
}
