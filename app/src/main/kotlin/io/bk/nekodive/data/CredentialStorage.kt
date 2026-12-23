// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CredentialStorage(context: Context) {
    private val storageDir = File(context.noBackupFilesDir, STORAGE_DIR_NAME)
    private val lock = Any()

    fun read(providerId: String): String? = synchronized(lock) {
        val file = fileFor(providerId)
        if (!file.exists()) return null
        return runCatching {
            val raw = AtomicFile(file).readFully()
            if (raw.size < 3 || raw[0] != FORMAT_VERSION) return null
            val ivLength = raw[1].toInt() and 0xFF
            if (ivLength <= 0 || raw.size <= 2 + ivLength) return null
            val iv = raw.copyOfRange(2, 2 + ivLength)
            val ciphertext = raw.copyOfRange(2 + ivLength, raw.size)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(providerId.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    fun write(providerId: String, secret: String) {
        synchronized(lock) {
            if (secret.isBlank()) {
                deleteLocked(providerId)
                return
            }
            if (!storageDir.exists()) {
                storageDir.mkdirs()
            }
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(providerId.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(2 + iv.size + ciphertext.size)
            payload[0] = FORMAT_VERSION
            payload[1] = iv.size.toByte()
            System.arraycopy(iv, 0, payload, 2, iv.size)
            System.arraycopy(ciphertext, 0, payload, 2 + iv.size, ciphertext.size)

            val atomicFile = AtomicFile(fileFor(providerId))
            val out = atomicFile.startWrite()
            try {
                out.write(payload)
                out.flush()
                atomicFile.finishWrite(out)
            } catch (t: Throwable) {
                atomicFile.failWrite(out)
                throw t
            }
        }
    }

    fun delete(providerId: String) = synchronized(lock) {
        deleteLocked(providerId)
    }

    fun hasCredential(providerId: String): Boolean = synchronized(lock) {
        fileFor(providerId).exists()
    }

    private fun deleteLocked(providerId: String) {
        val file = fileFor(providerId)
        if (file.exists()) {
            AtomicFile(file).delete()
        }
    }

    private fun fileFor(providerId: String): File {
        val encoded = Base64.encodeToString(
            providerId.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return File(storageDir, "$encoded.bin")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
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

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "io.bk.nekodive.credentials.v1"
        const val STORAGE_DIR_NAME = "nekodive_credentials"
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val FORMAT_VERSION: Byte = 1
    }
}
