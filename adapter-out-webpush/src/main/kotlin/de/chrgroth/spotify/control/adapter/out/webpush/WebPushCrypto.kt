package de.chrgroth.spotify.control.adapter.out.webpush

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Web Push message encryption (RFC 8291, `aes128gcm` content coding of RFC 8188) and VAPID authentication (RFC 8292)
 * implemented with JDK crypto only, so no extra security provider is needed (keeps the native image simple).
 */
object WebPushCrypto {

  private const val CURVE = "secp256r1"
  private const val COORDINATE_LENGTH = 32
  private const val UNCOMPRESSED_POINT_LENGTH = 65
  private const val UNCOMPRESSED_POINT_PREFIX: Byte = 0x04
  private const val SALT_LENGTH = 16
  private const val CEK_LENGTH = 16
  private const val NONCE_LENGTH = 12
  private const val GCM_TAG_BITS = 128
  private const val RECORD_SIZE = 4096
  private const val LAST_RECORD_DELIMITER: Byte = 0x02

  // lazy so the SecureRandom is not created during build-time class initialization and baked into the native image heap
  private val random: SecureRandom by lazy { SecureRandom() }
  private val base64UrlEncoder = Base64.getUrlEncoder().withoutPadding()

  private val curveParams: ECParameterSpec by lazy {
    AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(CURVE)) }.getParameterSpec(ECParameterSpec::class.java)
  }

  fun generateKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE), random) }.generateKeyPair()

  fun encodePublicKey(key: ECPublicKey): ByteArray =
    byteArrayOf(UNCOMPRESSED_POINT_PREFIX) + key.w.affineX.toFixedLength() + key.w.affineY.toFixedLength()

  fun encodePrivateKey(key: ECPrivateKey): ByteArray = key.s.toFixedLength()

  fun decodePublicKey(encoded: ByteArray): ECPublicKey {
    require(encoded.size == UNCOMPRESSED_POINT_LENGTH && encoded[0] == UNCOMPRESSED_POINT_PREFIX) { "Expected an uncompressed P-256 point" }
    val x = BigInteger(1, encoded.copyOfRange(1, 1 + COORDINATE_LENGTH))
    val y = BigInteger(1, encoded.copyOfRange(1 + COORDINATE_LENGTH, UNCOMPRESSED_POINT_LENGTH))
    return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curveParams)) as ECPublicKey
  }

  fun decodePrivateKey(encoded: ByteArray): ECPrivateKey =
    KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, encoded), curveParams)) as ECPrivateKey

  fun base64Url(bytes: ByteArray): String = base64UrlEncoder.encodeToString(bytes)

  /** Accepts base64url with or without padding as well as standard base64. */
  fun decodeBase64(value: String): ByteArray = Base64.getUrlDecoder().decode(value.trim().replace('+', '-').replace('/', '_').trimEnd('='))

  /**
   * Encrypts [payload] for the browser identified by its public key [uaPublic] and [authSecret].
   * [serverKeys] and [salt] are only injected by tests; normally both are fresh random values per message.
   */
  fun encrypt(
    payload: ByteArray,
    uaPublic: ByteArray,
    authSecret: ByteArray,
    serverKeys: KeyPair = generateKeyPair(),
    salt: ByteArray = ByteArray(SALT_LENGTH).also { random.nextBytes(it) },
  ): ByteArray {
    val asPublic = encodePublicKey(serverKeys.public as ECPublicKey)
    val ecdhSecret = KeyAgreement.getInstance("ECDH").run {
      init(serverKeys.private)
      doPhase(decodePublicKey(uaPublic), true)
      generateSecret()
    }
    val (cek, nonce) = deriveContentKeys(ecdhSecret, authSecret, uaPublic, asPublic, salt)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
      init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
    }
    val ciphertext = cipher.doFinal(payload + LAST_RECORD_DELIMITER)
    val header = ByteBuffer.allocate(SALT_LENGTH + Int.SIZE_BYTES + 1 + asPublic.size)
      .put(salt)
      .putInt(RECORD_SIZE)
      .put(asPublic.size.toByte())
      .put(asPublic)
      .array()
    return header + ciphertext
  }

  /** Derives content encryption key and nonce (RFC 8291 section 3.4 / RFC 8188 section 2.2). */
  internal fun deriveContentKeys(ecdhSecret: ByteArray, authSecret: ByteArray, uaPublic: ByteArray, asPublic: ByteArray, salt: ByteArray): Pair<ByteArray, ByteArray> {
    val prkKey = hmac(authSecret, ecdhSecret)
    val keyInfo = "WebPush: info".toByteArray() + 0 + uaPublic + asPublic
    val ikm = hmac(prkKey, keyInfo + 1)
    val prk = hmac(salt, ikm)
    val cek = hmac(prk, "Content-Encoding: aes128gcm".toByteArray() + 0 + 1).copyOf(CEK_LENGTH)
    val nonce = hmac(prk, "Content-Encoding: nonce".toByteArray() + 0 + 1).copyOf(NONCE_LENGTH)
    return cek to nonce
  }

  /** Creates the `Authorization: vapid t=..., k=...` header value for a push service [audience] (origin of the endpoint). */
  fun vapidAuthorization(audience: String, subject: String, publicKey: ByteArray, privateKey: ByteArray, expiresAtEpochSeconds: Long): String {
    val header = base64Url("""{"typ":"JWT","alg":"ES256"}""".toByteArray())
    val claims = base64Url("""{"aud":${jsonString(audience)},"exp":$expiresAtEpochSeconds,"sub":${jsonString(subject)}}""".toByteArray())
    val signingInput = "$header.$claims"
    val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
      initSign(decodePrivateKey(privateKey))
      update(signingInput.toByteArray())
      sign()
    }
    return "vapid t=$signingInput.${base64Url(signature)}, k=${base64Url(publicKey)}"
  }

  internal fun jsonString(value: String): String = buildString {
    append('"')
    for (char in value) {
      when {
        char == '"' -> append("\\\"")
        char == '\\' -> append("\\\\")
        char == '\n' -> append("\\n")
        char == '\r' -> append("\\r")
        char == '\t' -> append("\\t")
        char < ' ' -> append("\\u%04x".format(char.code))
        else -> append(char)
      }
    }
    append('"')
  }

  private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
      init(SecretKeySpec(key, "HmacSHA256"))
      doFinal(data)
    }

  private operator fun ByteArray.plus(value: Int): ByteArray = this + byteArrayOf(value.toByte())

  private fun BigInteger.toFixedLength(): ByteArray {
    val bytes = toByteArray()
    return when {
      bytes.size == COORDINATE_LENGTH -> bytes
      bytes.size > COORDINATE_LENGTH -> bytes.copyOfRange(bytes.size - COORDINATE_LENGTH, bytes.size)
      else -> ByteArray(COORDINATE_LENGTH - bytes.size) + bytes
    }
  }
}
