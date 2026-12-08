package com.scancamera.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedLogin(val user: String, val password: String, val onvifUrl: String?)

/**
 * Remembers logins per device IP *per network* in app-private storage (only when the user ticks
 * "Remember"). The same IP (e.g. 192.168.1.108) is a different device at every site, so a login
 * is stored under the network's identity:
 *  - "ap:<BSSID>": the Wi-Fi router/modem's MAC (most specific);
 *  - "net:<SSID>|<gateway>": same network through another access point (mesh, repeaters);
 *  - "rt:<id>": the modem's own identity (UPnP UUID, or its web server banner) — the app has no
 *    Location permission, so Android hides SSID/BSSID and this is what tells sites apart;
 *  - "gw:<gateway>/<prefix>|<router IPv6 link-local>": fallback until the modem has answered.
 *
 * User names and passwords are encrypted with AES-256-GCM under a key that lives in the
 * Android Keystore (hardware-backed where available) and never leaves it, so the prefs file
 * alone (root, backup, copy) does not reveal them. Never contains guessed/default passwords.
 */
class CredentialStore(ctx: Context, private val networkKeys: () -> List<String>) {
    private val prefs = ctx.getSharedPreferences("logins_v2", Context.MODE_PRIVATE)

    /** Bumped on every save/forget so screens showing the "saved" badge recompose. */
    val version = MutableStateFlow(0)

    init {
        // v1 stored logins by IP only, which mixed up devices of different sites: drop them.
        ctx.getSharedPreferences("logins", Context.MODE_PRIVATE).edit().clear().apply()
        migratePlaintext()
    }

    private fun k(net: String, ip: String, f: String) = "$net/$ip.$f"

    fun get(ip: String): SavedLogin? {
        for (net in networkKeys()) {
            val u = prefs.getString(k(net, ip, "user"), null)?.let(::open) ?: continue
            val p = prefs.getString(k(net, ip, "pass"), null)?.let(::open) ?: continue
            return SavedLogin(u, p, prefs.getString(k(net, ip, "url"), null))
        }
        return null
    }

    fun save(ip: String, login: SavedLogin) {
        val e = prefs.edit()
        for (net in networkKeys()) {
            e.putString(k(net, ip, "user"), seal(login.user)).putString(k(net, ip, "pass"), seal(login.password))
                .putString(k(net, ip, "url"), login.onvifUrl)
        }
        e.apply()
        version.value++
    }

    fun forget(ip: String) {
        val e = prefs.edit()
        for (net in networkKeys()) e.remove(k(net, ip, "user")).remove(k(net, ip, "pass")).remove(k(net, ip, "url"))
        e.apply()
        version.value++
    }

    // ------------------------------------------------------------ crypto

    @Volatile private var cachedKey: SecretKey? = null
    /** ciphertext -> plain text, so the device list does not hit the Keystore on every redraw. */
    private val plainCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun key(): SecretKey = cachedKey ?: loadKey().also { cachedKey = it }

    private fun loadKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    /** Null when the value cannot be decrypted (e.g. the Keystore key was wiped): treated as not saved. */
    private fun open(stored: String): String? {
        if (!stored.startsWith(PREFIX)) return stored // written by an older version; migrated at start-up
        plainCache[stored]?.let { return it }
        return runCatching {
            val b = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
        }.getOrNull()?.also { plainCache[stored] = it }
    }

    /** Encrypts logins saved in plain text by earlier versions, so nobody has to type them again. */
    private fun migratePlaintext() = runCatching {
        val e = prefs.edit()
        var changed = false
        for ((name, v) in prefs.all) {
            if ((name.endsWith(".user") || name.endsWith(".pass")) && v is String && !v.startsWith(PREFIX)) {
                e.putString(name, seal(v)); changed = true
            }
        }
        if (changed) e.apply()
    }

    companion object {
        private const val ALIAS = "scan_camera_logins"
        private const val PREFIX = "enc1:"

        /** Identity keys of a network, most specific first. Empty = unknown network: nothing is saved or found. */
        fun keysFor(
            bssid: String?, ssid: String?, gateway: String?, prefix: Int? = null, gateway6: String? = null,
            routerId: String? = null,
        ): List<String> = listOfNotNull(
            routerId?.let { "rt:$it" },
            bssid?.lowercase()?.takeIf { it != "02:00:00:00:00:00" }?.let { "ap:$it" },
            if (ssid != null && gateway != null) "net:$ssid|$gateway" else null,
            // Works with Location off (no SSID/BSSID). The router's IPv6 link-local address
            // usually comes from its MAC, which keeps two "192.168.1.1" sites apart.
            if (gateway != null) "gw:$gateway/${prefix ?: ""}|${gateway6?.lowercase() ?: ""}" else null,
        )
    }
}
