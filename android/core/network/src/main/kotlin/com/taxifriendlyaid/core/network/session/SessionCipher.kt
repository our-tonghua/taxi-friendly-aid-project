package com.taxifriendlyaid.core.network.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the stored session. Kept behind an interface because the Android Keystore is unavailable in JVM tests. */
interface SessionCipher {
    fun encrypt(plaintext: ByteArray): ByteArray

    /** Throws [GeneralSecurityException] when the data was not produced by [encrypt] with the current key. */
    fun decrypt(ciphertext: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key that lives in the Android Keystore and cannot be
 * exported. Output: a format byte, the IV length, the IV, then ciphertext
 * with its authentication tag. If the key is lost (app data cleared, device
 * restored), old ciphertext no longer decrypts and the person signs in again.
 */
internal class KeystoreSessionCipher : SessionCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        return byteArrayOf(FORMAT_VERSION, iv.size.toByte()) + iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < 2 ||
            ciphertext[0] != FORMAT_VERSION
        ) {
            throw GeneralSecurityException("Unknown session format")
        }
        val ivLength = ciphertext[1].toInt()
        val bodyStart = 2 + ivLength
        if (ivLength <= 0 || ciphertext.size <= bodyStart) throw GeneralSecurityException("Truncated session")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, ciphertext, 2, ivLength))
        return cipher.doFinal(ciphertext, bodyStart, ciphertext.size - bodyStart)
    }

    @Synchronized
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "tfa_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val FORMAT_VERSION: Byte = 1
    }
}
