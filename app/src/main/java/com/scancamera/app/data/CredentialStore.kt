package com.scancamera.app.data

import android.content.Context

data class SavedLogin(val user: String, val password: String, val onvifUrl: String?)

/**
 * Remembers logins per device IP in app-private storage (only when the user
 * ticks "Remember"). Never contains guessed/default passwords.
 */
class CredentialStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("logins", Context.MODE_PRIVATE)

    fun get(ip: String): SavedLogin? {
        val u = prefs.getString("$ip.user", null) ?: return null
        return SavedLogin(u, prefs.getString("$ip.pass", "") ?: "", prefs.getString("$ip.url", null))
    }

    fun save(ip: String, login: SavedLogin) {
        prefs.edit().putString("$ip.user", login.user).putString("$ip.pass", login.password)
            .putString("$ip.url", login.onvifUrl).apply()
    }

    fun forget(ip: String) {
        prefs.edit().remove("$ip.user").remove("$ip.pass").remove("$ip.url").apply()
    }
}
