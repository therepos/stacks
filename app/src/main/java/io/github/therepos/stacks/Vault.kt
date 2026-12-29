package io.github.therepos.stacks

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
 * What the app remembers. The Portainer key is stored encrypted with a key that never leaves the
 * phone's secure hardware (Android Keystore); the password is never stored at all.
 */
class Vault(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("stacks", Context.MODE_PRIVATE)

    var base: String?
        get() = prefs.getString("base", null)
        set(v) = prefs.edit().putString("base", v).apply()
    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(v) = prefs.edit().putString("username", v).apply()
    var userId: Int
        get() = prefs.getInt("userId", 0)
        set(v) = prefs.edit().putInt("userId", v).apply()
    /** The number of the key this app made in Portainer, so Sign out can remove it. 0: not ours. */
    var keyId: Int
        get() = prefs.getInt("keyId", 0)
        set(v) = prefs.edit().putInt("keyId", v).apply()
    var envId: Int
        get() = prefs.getInt("envId", 0)
        set(v) = prefs.edit().putInt("envId", v).apply()
    var envName: String
        get() = prefs.getString("envName", "") ?: ""
        set(v) = prefs.edit().putString("envName", v).apply()
    var version: String
        get() = prefs.getString("version", "") ?: ""
        set(v) = prefs.edit().putString("version", v).apply()
    var lock: Boolean
        get() = prefs.getBoolean("lock", true)
        set(v) = prefs.edit().putBoolean("lock", v).apply()
    /** "device", "light" or "dark". */
    var theme: String
        get() = prefs.getString("theme", "device") ?: "device"
        set(v) = prefs.edit().putString("theme", v).apply()
    /** Names of the stacks opened most recently, newest first. */
    var recent: List<String>
        get() = (prefs.getString("recent", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("recent", v.take(2).joinToString("\n")).apply()

    var apiKey: String?
        get() = prefs.getString("key", null)?.let { open(it) }
        set(v) = prefs.edit().putString("key", v?.let { seal(it) }).apply()

    /** The compose repos, encrypted as a whole because they can carry an access token. */
    var repos: List<Repo>
        get() = try {
            val a = org.json.JSONArray(prefs.getString("repos", null)?.let { open(it) } ?: "[]")
            (0 until a.length()).map { a.getJSONObject(it) }.map { Repo(it.getString("slug"), it.getString("branch"), it.optString("token")) }
        } catch (e: org.json.JSONException) {
            emptyList()
        }
        set(v) {
            val a = org.json.JSONArray()
            v.forEach { a.put(org.json.JSONObject().put("slug", it.slug).put("branch", it.branch).put("token", it.token)) }
            prefs.edit().putString("repos", if (v.isEmpty()) null else seal(a.toString())).apply()
        }

    val signedIn get() = base != null && prefs.contains("key") && prefs.getString("key", null) != null

    /** Forgets the sign-in but keeps the address, the display choices and the compose repos. */
    fun signOut() {
        prefs.edit().remove("key").remove("keyId").remove("userId").remove("envId").remove("envName").remove("recent").apply()
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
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

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        val out = c.doFinal(plain.toByteArray())
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String? = try {
        val (iv, data) = sealed.split(":")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)))
    } catch (e: Exception) {
        null // the phone's key was reset: the person signs in again
    }

    private companion object {
        const val ALIAS = "stacks_vault"
    }
}
