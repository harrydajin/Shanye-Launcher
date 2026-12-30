package com.example.carlauncher.net

import android.content.Context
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
 * 语音服务令牌的本地加密存储。
 *
 * 令牌属于运行时凭证，不再只依赖构建期内置值：
 * - 用 Android Keystore 里的 AES-256/GCM 密钥加密，SharedPreferences 只保存密文与 IV；
 * - 加密失败时不落盘任何明文，保存操作返回 false；
 * - 读取/解密失败按“未配置”处理，不崩溃。
 */
object ServiceSecretStore {

    private const val TAG = "ServiceSecretStore"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "carlauncher_service_token_v1"
    private const val PREFS = "car_launcher_prefs"
    private const val KEY_TOKEN_ENC = "svc_voice_token_enc"
    private const val KEY_TOKEN_IV = "svc_voice_token_iv"
    private const val KEY_REMEMBER_USERNAME = "svc_account_remember_username"
    private const val KEY_REMEMBER_PASSWORD_ENC = "svc_account_remember_password_enc"
    private const val KEY_REMEMBER_PASSWORD_IV = "svc_account_remember_password_iv"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val MAX_TOKEN_CHARS = 4096
    private const val MAX_PASSWORD_CHARS = 128

    fun hasStoredToken(ctx: Context): Boolean = readToken(ctx).isNotBlank()

    fun readRememberedUsername(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REMEMBER_USERNAME, "")
            .orEmpty()
            .trim()

    fun saveRememberedUsername(ctx: Context, username: String) {
        val clean = username.trim().take(32)
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (clean.isEmpty()) {
            sp.edit().remove(KEY_REMEMBER_USERNAME).apply()
        } else {
            sp.edit().putString(KEY_REMEMBER_USERNAME, clean).apply()
        }
    }

    fun hasRememberedPassword(ctx: Context): Boolean = readRememberedPassword(ctx).isNotBlank()

    fun readRememberedPassword(ctx: Context): String {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getString(KEY_REMEMBER_PASSWORD_ENC + "_scope", null) != AppEndpoints.credentialScope(ctx)) return ""
        return readEncrypted(sp, KEY_REMEMBER_PASSWORD_ENC, KEY_REMEMBER_PASSWORD_IV)
    }

    /** 保存“记住密码”的加密密码；返回 false 表示加密或持久化失败，此时旧值保持不变。 */
    fun saveRememberedPassword(ctx: Context, raw: String): Boolean {
        val password = raw
        if (password.length > MAX_PASSWORD_CHARS) return false
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (password.isEmpty()) {
            clearRememberedPassword(ctx)
            return true
        }
        val key = getOrCreateKey() ?: return false
        val encrypted = encrypt(key, password)
        if (encrypted != null) {
            return sp.edit()
                .putString(KEY_REMEMBER_PASSWORD_ENC + "_scope", AppEndpoints.credentialScope(ctx))
            .putString(KEY_REMEMBER_PASSWORD_ENC, encrypted.first)
                .putString(KEY_REMEMBER_PASSWORD_IV, encrypted.second)
                .commit()
        }
        val fresh = getOrCreateKey(recreate = true) ?: return false
        val retry = encrypt(fresh, password) ?: return false
        return sp.edit()
            .putString(KEY_REMEMBER_PASSWORD_ENC + "_scope", AppEndpoints.credentialScope(ctx))
            .putString(KEY_REMEMBER_PASSWORD_ENC, retry.first)
            .putString(KEY_REMEMBER_PASSWORD_IV, retry.second)
            .commit()
    }

    fun clearRememberedPassword(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_REMEMBER_PASSWORD_ENC + "_scope").remove(KEY_REMEMBER_PASSWORD_ENC)
            .remove(KEY_REMEMBER_PASSWORD_IV)
            .apply()
    }

    /** 保存（或清空）令牌；返回 false 表示加密或持久化失败，此时旧值保持不变。 */
    fun saveToken(ctx: Context, raw: String): Boolean {
        val token = raw.trim()
        if (token.length > MAX_TOKEN_CHARS) return false
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (token.isEmpty()) {
            sp.edit()
                .remove(KEY_TOKEN_ENC + "_scope").remove(KEY_TOKEN_ENC)
                .remove(KEY_TOKEN_IV)
                .apply()
            return true
        }
        val key = getOrCreateKey() ?: return false
        val encrypted = encrypt(key, token)
        if (encrypted != null) {
            return sp.edit()
                .putString(KEY_TOKEN_ENC + "_scope", AppEndpoints.credentialScope(ctx))
            .putString(KEY_TOKEN_ENC, encrypted.first)
                .putString(KEY_TOKEN_IV, encrypted.second)
                .commit()
        }
        // 已有密钥可能因系统事件失效：重建一次密钥再尝试，仍失败则绝不落明文。
        val fresh = getOrCreateKey(recreate = true) ?: return false
        val retry = encrypt(fresh, token) ?: return false
        return sp.edit()
            .putString(KEY_TOKEN_ENC + "_scope", AppEndpoints.credentialScope(ctx))
            .putString(KEY_TOKEN_ENC, retry.first)
            .putString(KEY_TOKEN_IV, retry.second)
            .commit()
    }

    fun readToken(ctx: Context): String {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getString(KEY_TOKEN_ENC + "_scope", null) != AppEndpoints.credentialScope(ctx)) return ""
        return readEncrypted(sp, KEY_TOKEN_ENC, KEY_TOKEN_IV)
    }

    private fun readEncrypted(
        sp: android.content.SharedPreferences,
        encKey: String,
        ivKey: String
    ): String {
        val enc = sp.getString(encKey, null) ?: return ""
        val iv = sp.getString(ivKey, null) ?: return ""
        return runCatching {
            val key = KeyStore.getInstance(ANDROID_KEYSTORE)
                .apply { load(null) }
                .getKey(ALIAS, null) as? SecretKey ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP))
            )
            val plain = cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP))
            String(plain, Charsets.UTF_8)
        }.getOrElse {
            Log.w(TAG, "加密凭证解密失败，按未保存处理")
            ""
        }
    }

    fun clearToken(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_TOKEN_ENC + "_scope").remove(KEY_TOKEN_ENC)
            .remove(KEY_TOKEN_IV)
            .apply()
    }

    private fun encrypt(key: SecretKey, token: String): Pair<String, String>? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ct = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        if (iv == null || iv.isEmpty()) return@runCatching null
        Base64.encodeToString(ct, Base64.NO_WRAP) to Base64.encodeToString(iv, Base64.NO_WRAP)
    }.getOrNull()

    private fun getOrCreateKey(recreate: Boolean = false): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (recreate) runCatching { ks.deleteEntry(ALIAS) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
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
    }.getOrElse {
        Log.w(TAG, "Keystore 密钥不可用")
        null
    }
}