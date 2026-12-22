package de.chrgroth.spotify.control.adapter.out.mongodb

import de.chrgroth.spotify.control.domain.model.playlist.PlaylistType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PlaylistTypeMappingTests {

  @Test
  fun `maps stored type names to playlist types`() {
    PlaylistType.entries.forEach { assertThat(it.name.toPlaylistType()).isEqualTo(it) }
  }

  @Test
  fun `maps removed type ALL to UNKNOWN`() {
    assertThat("ALL".toPlaylistType()).isEqualTo(PlaylistType.UNKNOWN)
  }
}
