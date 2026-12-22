package de.chrgroth.spotify.control.adapter.`in`.starter

import de.chrgroth.quarkus.starters.domain.Starter
import de.chrgroth.spotify.control.domain.port.`in`.playlist.HistoryPlaylistMigrationPort
import jakarta.enterprise.context.ApplicationScoped

// Copies the songs of "All" that are in no year playlist into "2017-history" (see HistoryPlaylistMigrationService).
// The work runs via the outbox; if "All" or "2017-history" is missing it logs a WARN and does nothing. The migration
// is idempotent (songs already in "2017-history" are skipped), so it can be repeated by bumping the id.
@ApplicationScoped
@Suppress("Unused")
class MigrateAllToHistoryPlaylistStarter(
  private val historyPlaylistMigration: HistoryPlaylistMigrationPort,
) : Starter {

  override val id = "MigrateAllToHistoryPlaylistStarter-v1"

  override fun execute() {
    historyPlaylistMigration.enqueueMigration()
  }
}
