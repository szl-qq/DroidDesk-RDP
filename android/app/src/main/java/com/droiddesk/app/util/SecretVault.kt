package com.droiddesk.app.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 中的 AES-256-GCM 密钥加密本地保存的电脑密码。
 * 密钥不出安全硬件/系统密钥库；SharedPreferences 里只存 "v1:" + Base64(IV||密文||Tag)。
 */
object SecretVault {
    private const val TAG = "SecretVault"
    private const val KEY_ALIAS = "droiddesk_rdp_vault_v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val PREFIX = "v1:"

    @Synchronized
    private fun key(): SecretKey? = try {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            gen.generateKey()
        }
    } catch (t: Throwable) {
        Log.w(TAG, "keystore key unavailable", t)
        null
    }

    /** 加密非空字符串；空串返回空串，失败也返回空串（调用方决定是否回退明文）。 */
    @Synchronized
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val k = key() ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, k)
            val iv = cipher.iv
            if (iv.size != IV_LEN) return ""
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val all = ByteArray(IV_LEN + ct.size)
            System.arraycopy(iv, 0, all, 0, IV_LEN)
            System.arraycopy(ct, 0, all, IV_LEN, ct.size)
            PREFIX + Base64.encodeToString(all, Base64.NO_WRAP)
        } catch (t: Throwable) {
            Log.w(TAG, "encrypt failed", t)
            ""
        }
    }

    /** 解密 [encrypt] 生成的密文；格式不对 / 密钥丢失 / 被篡改返回 null。 */
    @Synchronized
    fun decrypt(blob: String): String? {
        if (!blob.startsWith(PREFIX)) return null
        return try {
            val k = key() ?: return null
            val all = Base64.decode(blob.substring(PREFIX.length), Base64.NO_WRAP)
            if (all.size <= IV_LEN) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, all, 0, IV_LEN))
            String(cipher.doFinal(all, IV_LEN, all.size - IV_LEN), Charsets.UTF_8)
        } catch (t: Throwable) {
            Log.w(TAG, "decrypt failed", t)
            null
        }
    }
}
