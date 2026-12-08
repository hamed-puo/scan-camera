package com.scancamera.app.net

import android.net.Network
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

enum class CheckState { OK, FAIL, WARN }

data class CheckStep(val state: CheckState, val ms: Long?, val detail: String?)

data class InternetReport(
    val gateway: CheckStep?,
    val dns: CheckStep?,
    val http: CheckStep?,
    /** HTTP got an answer, but not the expected one: a login page (hotel/office Wi-Fi) is intercepting. */
    val captivePortal: Boolean = false,
) {
    val online get() = http?.state == CheckState.OK
}

/**
 * Tests internet over a specific [network] (the Wi-Fi), step by step, so a technician can
 * see *where* it breaks: phone → gateway, DNS, then real HTTP to several independent servers.
 */
object InternetCheck {
    private val DNS_NAMES = listOf("www.google.com", "one.one.one.one", "www.microsoft.com", "www.aparat.com")

    /** (url, expected HTTP code, expected body prefix or null). Several vendors in case one is filtered. */
    private val PROBES = listOf(
        Triple("http://connectivitycheck.gstatic.com/generate_204", 204, null),
        Triple("http://cp.cloudflare.com/generate_204", 204, null),
        Triple("http://www.msftconnecttest.com/connecttest.txt", 200, "Microsoft Connect Test"),
        Triple("http://captive.apple.com/hotspot-detect.html", 200, "<HTML><HEAD><TITLE>Success"),
    )

    fun gateway(gateway: String?, network: Network?): CheckStep {
        gateway ?: return CheckStep(CheckState.FAIL, null, "no gateway")
        val t0 = System.nanoTime()
        // A TCP answer (even "refused") proves the router is there; fall back to ICMP echo.
        for (port in listOf(80, 443, 53)) {
            try {
                val s = network?.socketFactory?.createSocket() ?: Socket()
                s.use { it.connect(InetSocketAddress(gateway, port), 1200) }
                return CheckStep(CheckState.OK, ms(t0), "$gateway:$port")
            } catch (e: java.net.ConnectException) {
                if (e.message?.contains("refused", true) == true) return CheckStep(CheckState.OK, ms(t0), gateway)
            } catch (_: Exception) {
            }
        }
        val t1 = System.nanoTime()
        val reach = runCatching { InetAddress.getByName(gateway).isReachable(1500) }.getOrDefault(false)
        return if (reach) CheckStep(CheckState.OK, ms(t1), gateway) else CheckStep(CheckState.FAIL, null, gateway)
    }

    fun dns(network: Network?): CheckStep {
        for (name in DNS_NAMES) {
            val t0 = System.nanoTime()
            val addr = runCatching { (network?.getAllByName(name) ?: InetAddress.getAllByName(name)).firstOrNull() }.getOrNull()
            if (addr != null) return CheckStep(CheckState.OK, ms(t0), "$name → ${addr.hostAddress}")
        }
        return CheckStep(CheckState.FAIL, null, null)
    }

    /** Returns the step and whether a captive portal answered instead of the real server. */
    fun http(network: Network?): Pair<CheckStep, Boolean> {
        var portal = false
        var lastErr: String? = null
        for ((url, code, body) in PROBES) {
            val t0 = System.nanoTime()
            try {
                val u = URL(url)
                val c = (network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
                try {
                    c.connectTimeout = 3000; c.readTimeout = 3000
                    c.instanceFollowRedirects = false
                    c.useCaches = false
                    val rc = c.responseCode
                    val text = runCatching { (if (rc >= 400) c.errorStream else c.inputStream)?.use { s -> val b = ByteArray(256); val n = s.read(b); if (n > 0) String(b, 0, n) else "" } }.getOrNull() ?: ""
                    val good = rc == code && (body == null || text.startsWith(body))
                    if (good) return CheckStep(CheckState.OK, ms(t0), u.host) to false
                    // Reached *something* on the internet's behalf, but the wrong answer: redirect / login page.
                    if (rc in 200..399) portal = true
                    lastErr = "${u.host}: HTTP $rc"
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                lastErr = "${URL(url).host}: ${e.javaClass.simpleName}"
            }
        }
        return CheckStep(if (portal) CheckState.WARN else CheckState.FAIL, null, lastErr) to portal
    }

    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
}
