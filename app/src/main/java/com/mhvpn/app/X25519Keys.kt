package com.mhvpn.app

import java.security.SecureRandom
import java.util.Base64
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

/** RFC 7748 X25519 key operations using Bouncy Castle's constant-time implementation. */
object X25519Keys {

    private const val KEY_BYTES = 32
    private val secureRandom = SecureRandom()

    /** Creates a device key pair: (private key, public key). */
    fun generate(): Pair<ByteArray, ByteArray> {
        val privateKey = ByteArray(KEY_BYTES)
        secureRandom.nextBytes(privateKey)
        return privateKey to publicKey(privateKey)
    }

    /** Calculates X25519(k, 9). */
    fun publicKey(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_BYTES)
        return X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded
    }

    /** X25519 scalar multiplication; both inputs must be 32 bytes. */
    fun scalarMult(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == KEY_BYTES && point.size == KEY_BYTES)
        val output = ByteArray(KEY_BYTES)
        X25519PrivateKeyParameters(scalar, 0).generateSecret(
            X25519PublicKeyParameters(point, 0), output, 0
        )
        return output
    }

    /** Base64 encoding used by Cloudflare's registration API. */
    fun encodeBase64(key: ByteArray): String = Base64.getEncoder().encodeToString(key)

    /** Encodes the raw private key in WireGuard's Base64 format. */
    fun privateKeyForWireGuard(privateKey: ByteArray): String {
        require(privateKey.size == KEY_BYTES)
        val clamped = privateKey.copyOf()
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = (clamped[31].toInt() and 127).toByte()
        clamped[31] = (clamped[31].toInt() or 64).toByte()
        return encodeBase64(clamped)
    }
}
