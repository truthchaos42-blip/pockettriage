package com.example.textextracter

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object KeystoreCrypto {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "text_triage_aes_gcm"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val IV_LENGTH_BYTES = 12
    private val MAGIC_HEADER = byteArrayOf('E'.code.toByte(), 'N'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte())
    private val keyLock = Any()

    fun writeEncryptedText(file: File, plaintext: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val payload = ByteArray(MAGIC_HEADER.size + iv.size + ciphertext.size)
        MAGIC_HEADER.copyInto(payload, destinationOffset = 0)
        iv.copyInto(payload, destinationOffset = MAGIC_HEADER.size)
        ciphertext.copyInto(payload, destinationOffset = MAGIC_HEADER.size + iv.size)

        val parentDir = file.parentFile
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs()
        }
        val tempFile = File(parentDir, "${file.name}.tmp")
        tempFile.writeBytes(payload)
        if (!tempFile.renameTo(file)) {
            file.writeBytes(payload)
            tempFile.delete()
        }
    }

    fun readEncryptedText(file: File): String? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return ""

        val hasHeader = bytes.size > MAGIC_HEADER.size + IV_LENGTH_BYTES &&
            bytes.sliceArray(0 until MAGIC_HEADER.size).contentEquals(MAGIC_HEADER)

        if (!hasHeader) {
            // Migrate legacy plaintext file if valid UTF-8, otherwise discard
            return runCatching {
                val legacyText = bytes.toString(Charsets.UTF_8)
                writeEncryptedText(file, legacyText)
                legacyText
            }.getOrNull()
        }

        val ivStart = MAGIC_HEADER.size
        val cipherStart = ivStart + IV_LENGTH_BYTES
        val iv = bytes.copyOfRange(ivStart, cipherStart)
        val ciphertext = bytes.copyOfRange(cipherStart, bytes.size)

        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
        synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }
}
