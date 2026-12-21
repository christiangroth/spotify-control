package de.chrgroth.spotify.control.adapter.out.webpush

import de.chrgroth.spotify.control.domain.model.notification.PushMessage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WebPushAdapterTests {

  @Test
  fun `vapid subject keeps mailto and reduces https urls to their origin`() {
    assertThat(WebPushAdapter.vapidSubject("mailto:me@example.org")).isEqualTo("mailto:me@example.org")
    assertThat(WebPushAdapter.vapidSubject("https://spctl.example.org/oauth/callback")).isEqualTo("https://spctl.example.org")
  }

  @Test
  fun `payload is valid json with escaped content`() {
    val payload = WebPushAdapter.payload(PushMessage("n-1", "Say \"hi\"", "line1\nline2", "/stats", "weekly_digest", 3))

    assertThat(payload).isEqualTo("""{"id":"n-1","title":"Say \"hi\"","body":"line1\nline2","link":"/stats","tag":"weekly_digest","unreadCount":3}""")
  }

  @Test
  fun `generated vapid keys have the raw P-256 sizes`() {
    val keys = WebPushAdapter("https://example.org").generateVapidKeys()

    assertThat(WebPushCrypto.decodeBase64(keys.publicKey)).hasSize(65)
    assertThat(WebPushCrypto.decodeBase64(keys.privateKey)).hasSize(32)
  }
}
