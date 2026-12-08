package com.scancamera.app.ui

import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Media3's RTSP client parses camera data on its own background thread, where a malformed
 * stream throws an exception nobody can catch, and Android then kills the app. This guard
 * swallows only such background-thread Media3 failures (the player thread dies, the app lives)
 * and bumps [crashes] so the live view switches to libVLC. Everything else crashes as before.
 */
object Media3Guard {
    private val _crashes = MutableStateFlow(0)
    val crashes: StateFlow<Int> = _crashes

    @Volatile private var installed = false

    fun install() {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val fromMedia3 = t !== Looper.getMainLooper().thread &&
                generateSequence(e) { it.cause }.any { c -> c.stackTrace.any { it.className.startsWith("androidx.media3.") } } &&
                e !is VirtualMachineError
            if (fromMedia3) {
                Log.w("Media3Guard", "Media3 failed on ${t.name}; switching to VLC", e)
                _crashes.value++
            } else {
                previous?.uncaughtException(t, e)
            }
        }
    }
}
