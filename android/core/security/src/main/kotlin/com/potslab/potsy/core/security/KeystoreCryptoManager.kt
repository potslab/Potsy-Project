package com.potslab.potsy.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM через Android Keystore: ключ не покидает TEE/StrongBox, IV случаен
 * и префиксуется к шифртексту (12 байт IV + ciphertext+tag).
 */
class KeystoreCryptoManager(
    private val keyAlias: String = DEFAULT_ALIAS,
) : CryptoManager {

    override fun isAvailable(): Boolean = runCatching { keyStore() }.isSuccess

    override fun encrypt(plaintext: String): String =
        Base64.encodeToString(encryptBytes(plaintext.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    override fun decrypt(ciphertext: String): String =
        String(decryptBytes(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)

    override fun encryptBytes(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext)
        return iv + encrypted
    }

    override fun decryptBytes(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > IV_LENGTH) { "Шифртекст короче IV" }
        val iv = ciphertext.copyOfRange(0, IV_LENGTH)
        val body = ciphertext.copyOfRange(IV_LENGTH, ciphertext.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(body)
    }

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        val ks = keyStore()
        (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec =
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val TAG_BITS = 128
        const val DEFAULT_ALIAS = "potsy_secret_storage_key"
    }
}
