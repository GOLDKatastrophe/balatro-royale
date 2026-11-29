// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Steam refresh token, encrypted with an AES-GCM key that lives in the
 * Android Keystore and never leaves it. A token that can no longer be
 * decrypted (keystore reset, data copied to another device) is discarded, so
 * the worst case is signing in again.
 */
class TokenStore(context: Context) {

    data class Credentials(val accountName: String, val refreshToken: String)

    private val prefs = context.applicationContext
        .getSharedPreferences("steam_auth", Context.MODE_PRIVATE)

    fun save(accountName: String, refreshToken: String) {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = cipher.doFinal(refreshToken.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(K_ACCOUNT, accountName)
            .putString(K_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(K_TOKEN, Base64.encodeToString(ct, Base64.NO_WRAP))
            .apply()
    }

    fun load(): Credentials? {
        val account = prefs.getString(K_ACCOUNT, null) ?: return null
        val iv = prefs.getString(K_IV, null) ?: return null
        val ct = prefs.getString(K_TOKEN, null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORM).apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            }
            Credentials(account, String(cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP)), Charsets.UTF_8))
        } catch (e: Exception) {
            clear()
            null
        }
    }

    fun isLinked(): Boolean = load() != null

    fun clear() = prefs.edit().clear().apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "steam_refresh_token"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val K_ACCOUNT = "account"
        const val K_IV = "iv"
        const val K_TOKEN = "token"
    }
}
