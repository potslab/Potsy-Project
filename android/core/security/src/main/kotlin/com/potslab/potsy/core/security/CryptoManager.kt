package com.potslab.potsy.core.security

/** Симметричное шифрование секретов (prod: Android Keystore AES-GCM). */
interface CryptoManager {
    fun isAvailable(): Boolean

    fun encrypt(plaintext: String): String

    fun decrypt(ciphertext: String): String

    fun encryptBytes(plaintext: ByteArray): ByteArray

    fun decryptBytes(ciphertext: ByteArray): ByteArray
}
