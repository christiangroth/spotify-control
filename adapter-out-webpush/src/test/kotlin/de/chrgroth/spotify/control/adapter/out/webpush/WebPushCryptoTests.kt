package de.chrgroth.spotify.control.adapter.out.webpush

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class WebPushCryptoTests {

  @Test
  fun `encrypted payload can be decrypted by the receiving browser`() {
    // browser side: subscription keys
    val browserKeys = WebPushCrypto.generateKeyPair()
    val uaPublic = WebPushCrypto.encodePublicKey(browserKeys.public as ECPublicKey)
    val authSecret = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val payload = """{"title":"Hello","body":"Wörld"}""".toByteArray()

    val encrypted = WebPushCrypto.encrypt(payload, uaPublic, authSecret)

    // parse aes128gcm header: salt(16) | rs(4) | idlen(1) | keyid(idlen)
    val buffer = ByteBuffer.wrap(encrypted)
    val salt = ByteArray(16).also { buffer.get(it) }
    assertThat(buffer.getInt()).isEqualTo(4096)
    val asPublic = ByteArray(buffer.get().toInt()).also { buffer.get(it) }
    val ciphertext = ByteArray(buffer.remaining()).also { buffer.get(it) }

    val ecdhSecret = KeyAgreement.getInstance("ECDH").run {
      init(browserKeys.private)
      doPhase(WebPushCrypto.decodePublicKey(asPublic), true)
      generateSecret()
    }
    val (cek, nonce) = WebPushCrypto.deriveContentKeys(ecdhSecret, authSecret, uaPublic, asPublic, salt)
    val plaintext = Cipher.getInstance("AES/GCM/NoPadding").run {
      init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
      doFinal(ciphertext)
    }

    assertThat(plaintext.last()).isEqualTo(0x02.toByte())
    assertThat(plaintext.copyOf(plaintext.size - 1)).isEqualTo(payload)
  }

  @Test
  fun `content keys match the RFC 8291 example`() {
    // test vectors from RFC 8291 section 5
    val authSecret = b64("BTBZMqHH6r4Tts7J_aSIgg")
    val salt = b64("DGv6ra1nlYgDCS1FRnbzlw")
    val asPrivate = b64("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")
    val asPublic = b64("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8")
    val uaPublic = b64("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4")
    val expectedCiphertext = b64(
      "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
    )
    val serverKeys = java.security.KeyPair(
      WebPushCrypto.decodePublicKey(asPublic),
      WebPushCrypto.decodePrivateKey(asPrivate),
    )

    val encrypted = WebPushCrypto.encrypt("When I grow up, I want to be a watermelon".toByteArray(), uaPublic, authSecret, serverKeys, salt)

    assertThat(encrypted).isEqualTo(expectedCiphertext)
  }

  @Test
  fun `vapid authorization contains a verifiable ES256 token and the public key`() {
    val keyPair = WebPushCrypto.generateKeyPair()
    val publicKey = WebPushCrypto.encodePublicKey(keyPair.public as ECPublicKey)
    val privateKey = WebPushCrypto.encodePrivateKey(keyPair.private as ECPrivateKey)

    val header = WebPushCrypto.vapidAuthorization("https://web.push.apple.com", "https://example.org", publicKey, privateKey, 1_800_000_000L)

    val (tokenPart, keyPart) = header.removePrefix("vapid ").split(", ")
    val token = tokenPart.removePrefix("t=")
    assertThat(keyPart).isEqualTo("k=${WebPushCrypto.base64Url(publicKey)}")
    val (jwtHeader, claims, signature) = token.split(".")
    assertThat(String(b64(claims))).isEqualTo("""{"aud":"https://web.push.apple.com","exp":1800000000,"sub":"https://example.org"}""")
    val valid = Signature.getInstance("SHA256withECDSAinP1363Format").run {
      initVerify(WebPushCrypto.decodePublicKey(publicKey))
      update("$jwtHeader.$claims".toByteArray())
      verify(b64(signature))
    }
    assertThat(valid).isTrue()
  }

  @Test
  fun `keys survive an encode decode roundtrip`() {
    val keyPair = WebPushCrypto.generateKeyPair()
    val public = keyPair.public as ECPublicKey
    val private = keyPair.private as ECPrivateKey

    assertThat(WebPushCrypto.decodePublicKey(WebPushCrypto.encodePublicKey(public)).w).isEqualTo(public.w)
    assertThat(WebPushCrypto.decodePrivateKey(WebPushCrypto.encodePrivateKey(private)).s).isEqualTo(private.s)
  }

  @Test
  fun `base64 decoding accepts padded standard and url variants`() {
    val bytes = byteArrayOf(-5, -17, 0, 1)
    assertThat(WebPushCrypto.decodeBase64(Base64.getEncoder().encodeToString(bytes))).isEqualTo(bytes)
    assertThat(WebPushCrypto.decodeBase64(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))).isEqualTo(bytes)
  }

  private fun b64(value: String) = WebPushCrypto.decodeBase64(value)
}
