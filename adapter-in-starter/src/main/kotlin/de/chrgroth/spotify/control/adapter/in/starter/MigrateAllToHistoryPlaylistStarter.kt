package de.chrgroth.spotify.control.adapter.`in`.starter

import de.chrgroth.quarkus.starters.domain.Starter
import de.chrgroth.spotify.control.domain.port.`in`.playlist.HistoryPlaylistMigrationPort
import jakarta.enterprise.context.ApplicationScoped

// Copies the songs of "All" that are in no year playlist into "history-2017" (see HistoryPlaylistMigrationService).
// The work runs via the outbox; if "All" or "history-2017" is missing it logs a WARN and does nothing. The migration
// is idempotent (songs already in "history-2017" are skipped), so it can be repeated by bumping the id.
@ApplicationScoped
@Suppress("Unused")
class MigrateAllToHistoryPlaylistStarter(
  private val historyPlaylistMigration: HistoryPlaylistMigrationPort,
) : Starter {

  override val id = "MigrateAllToHistoryPlaylistStarter-v2"

  override fun execute() {
    historyPlaylistMigration.enqueueMigration()
  }
}
