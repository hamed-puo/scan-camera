package com.scancamera.app.data

import android.content.Context

data class SavedLogin(val user: String, val password: String, val onvifUrl: String?)

/**
 * Remembers logins per device IP *per network* in app-private storage (only when the user ticks
 * "Remember"). The same IP (e.g. 192.168.1.108) is a different device at every site, so a login
 * is stored under the network's identity:
 *  - "ap:<BSSID>": the Wi-Fi router/modem's MAC (most specific);
 *  - "net:<SSID>|<gateway>": same network through another access point (mesh, repeaters).
 * Never contains guessed/default passwords.
 */
class CredentialStore(ctx: Context, private val networkKeys: () -> List<String>) {
    private val prefs = ctx.getSharedPreferences("logins_v2", Context.MODE_PRIVATE)

    init {
        // v1 stored logins by IP only, which mixed up devices of different sites: drop them.
        ctx.getSharedPreferences("logins", Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun k(net: String, ip: String, f: String) = "$net/$ip.$f"

    fun get(ip: String): SavedLogin? {
        for (net in networkKeys()) {
            val u = prefs.getString(k(net, ip, "user"), null) ?: continue
            return SavedLogin(u, prefs.getString(k(net, ip, "pass"), "") ?: "", prefs.getString(k(net, ip, "url"), null))
        }
        return null
    }

    fun save(ip: String, login: SavedLogin) {
        val e = prefs.edit()
        for (net in networkKeys()) {
            e.putString(k(net, ip, "user"), login.user).putString(k(net, ip, "pass"), login.password)
                .putString(k(net, ip, "url"), login.onvifUrl)
        }
        e.apply()
    }

    fun forget(ip: String) {
        val e = prefs.edit()
        for (net in networkKeys()) e.remove(k(net, ip, "user")).remove(k(net, ip, "pass")).remove(k(net, ip, "url"))
        e.apply()
    }

    companion object {
        /** Identity keys of a network, most specific first. Empty = unknown network: nothing is saved or found. */
        fun keysFor(bssid: String?, ssid: String?, gateway: String?): List<String> = listOfNotNull(
            bssid?.lowercase()?.takeIf { it != "02:00:00:00:00:00" }?.let { "ap:$it" },
            if (ssid != null && gateway != null) "net:$ssid|$gateway" else null,
        )
    }
}
