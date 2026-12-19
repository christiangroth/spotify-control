package de.chrgroth.spotify.control.domain.infra

import jakarta.enterprise.context.ApplicationScoped
import java.util.concurrent.atomic.AtomicBoolean

// Dirty flags for CatalogStatsCache and PlaylistStatsCache. Writers mark the stats stale after changing data; the
// caches check the flag on a cheap schedule and only query MongoDB when something actually changed, so a batch
// sync results in a single recount instead of one per item. Both flags start dirty to force an initial refresh.
@ApplicationScoped
class StatsInvalidator {

  private val catalogDirty = AtomicBoolean(true)
  private val playlistDirty = AtomicBoolean(true)

  fun markCatalogDirty() = catalogDirty.set(true)

  fun markPlaylistDirty() = playlistDirty.set(true)

  fun consumeCatalogDirty(): Boolean = catalogDirty.getAndSet(false)

  fun consumePlaylistDirty(): Boolean = playlistDirty.getAndSet(false)
}
