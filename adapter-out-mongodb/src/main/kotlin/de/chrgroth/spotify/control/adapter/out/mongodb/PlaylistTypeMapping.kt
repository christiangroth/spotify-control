package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType

// The type ALL was removed; RemovePlaylistTypeAllStarter rewrites stored values, until then read them as UNKNOWN.
private const val REMOVED_TYPE_ALL = "ALL"

internal fun String.toPlaylistType(): PlaylistType =
  if (this == REMOVED_TYPE_ALL) PlaylistType.UNKNOWN else PlaylistType.valueOf(this)
