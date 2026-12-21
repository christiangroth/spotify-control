package de.chrgroth.spotify.control.domain.port.out.catalog

import de.chrgroth.spotify.control.domain.model.catalog.ArtistId

interface CatalogNotificationPort {
  fun notifyDiscographyGapDetected(artistId: ArtistId, artistName: String?, spotifyTotal: Int, localCount: Long)
}
