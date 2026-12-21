package de.chrgroth.spotify.control.domain.catalog

import de.chrgroth.spotify.control.domain.model.catalog.SyncCause

data class CatalogSyncRequest(
  val trackId: String,
  val artistIds: List<String>,
  val cause: SyncCause,
  // Album the track was found on (known for playlist tracks). Used to sync albums that never show up in the
  // artist discography, e.g. compilations or appearances on other artists' albums.
  val albumId: String? = null,
)
