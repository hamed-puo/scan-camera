package com.scancamera.app.net

import android.net.Network
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Whether cameras behind this router can be reached from the internet with port forwarding. */
enum class NatVerdict { PUBLIC, CGNAT, DOUBLE_NAT, BEHIND_NAT, UNKNOWN }

data class Latency(val label: String, val host: String, val ms: Long?)

data class WanInfo(
    val publicIp: String? = null,
    val ipv6: String? = null,
    val isp: String? = null,
    val org: String? = null,
    val asn: String? = null,
    val country: String? = null,
    val city: String? = null,
    val timezone: String? = null,
    /** Reverse DNS of the public IP; ISPs often encode the access type / city in it. */
    val ptr: String? = null,
    val routerWanIp: String? = null,
    val nat: NatVerdict = NatVerdict.UNKNOWN,
    /** The lookup could only go through the VPN: the public IP shown is the VPN's. */
    val viaVpn: Boolean = false,
    val latencies: List<Latency> = emptyList(),
    val lookupError: String? = null,
)

object WanInfoReader {

    private val LATENCY = listOf(
        Latency("Cloudflare DNS", "1.1.1.1", null),
        Latency("Google DNS", "8.8.8.8", null),
        Latency("google.com", "www.google.com", null),
        Latency("aparat.com", "www.aparat.com", null),
        Latency("digikala.com", "www.digikala.com", null),
    )

    fun read(network: Network?, routerWanIp: String?, vpnActive: Boolean): WanInfo {
        // Bound to the Wi-Fi network so a running VPN does not hide the real line; if the VPN
        // forbids that, fall back to the default route and say so.
        var viaVpn = false
        var json = lookup(network)
        if (json == null && network != null && vpnActive) { json = lookup(null); viaVpn = json != null }
        val ip = json?.first?.optString("ip")?.ifEmpty { null } ?: json?.first?.optString("query")?.ifEmpty { null }
        val info = json?.let { (o, src) -> parse(o, src) } ?: WanInfo(lookupError = "lookup failed")
        val pool = Executors.newCachedThreadPool()
        try {
            val v6 = pool.submit<String?> { text("https://api6.ipify.org", network) ?: text("https://v6.ident.me", network) }
            val ptr = pool.submit<String?> { ip?.let { a -> runCatching { InetAddress.getByName(a).canonicalHostName.takeIf { it != a } }.getOrNull() } }
            val lat = LATENCY.map { l -> pool.submit<Latency> { l.copy(ms = connectMs(l.host, network)) } }
            return info.copy(
                publicIp = ip,
                ipv6 = runCatching { v6.get(6, TimeUnit.SECONDS) }.getOrNull()?.trim()?.takeIf { ':' in it && it.length < 50 },
                ptr = runCatching { ptr.get(4, TimeUnit.SECONDS) }.getOrNull(),
                latencies = lat.mapIndexed { i, f -> runCatching { f.get(8, TimeUnit.SECONDS) }.getOrNull() ?: LATENCY[i] },
                routerWanIp = routerWanIp,
                nat = verdict(routerWanIp, ip),
                viaVpn = viaVpn,
            )
        } finally {
            pool.shutdownNow()
        }
    }

    fun verdict(routerWan: String?, publicIp: String?): NatVerdict {
        if (routerWan == null || !Ipv4.isValid(routerWan)) return NatVerdict.UNKNOWN
        fun inNet(base: String, prefix: Int) = Ipv4.sameSubnet(routerWan, base, prefix)
        return when {
            inNet("100.64.0.0", 10) -> NatVerdict.CGNAT
            inNet("10.0.0.0", 8) || inNet("172.16.0.0", 12) || inNet("192.168.0.0", 16) -> NatVerdict.DOUBLE_NAT
            publicIp != null && publicIp != routerWan -> NatVerdict.BEHIND_NAT
            publicIp != null -> NatVerdict.PUBLIC
            else -> NatVerdict.UNKNOWN
        }
    }

    private fun parse(o: JSONObject, src: String): WanInfo = if (src == "ipwho") {
        val c = o.optJSONObject("connection")
        WanInfo(
            isp = c?.optString("isp")?.ifEmpty { null },
            org = c?.optString("org")?.ifEmpty { null },
            asn = c?.optLong("asn")?.takeIf { it > 0 }?.let { "AS$it" },
            country = listOfNotNull(o.optString("country").ifEmpty { null }, o.optString("country_code").ifEmpty { null }?.let { "($it)" })
                .joinToString(" ").ifEmpty { null },
            city = listOfNotNull(o.optString("city").ifEmpty { null }, o.optString("region").ifEmpty { null }).distinct().joinToString(", ").ifEmpty { null },
            timezone = o.optJSONObject("timezone")?.optString("id")?.ifEmpty { null },
        )
    } else WanInfo(
        isp = o.optString("isp").ifEmpty { null },
        org = o.optString("org").ifEmpty { null },
        asn = o.optString("as").ifEmpty { null },
        country = listOfNotNull(o.optString("country").ifEmpty { null }, o.optString("countryCode").ifEmpty { null }?.let { "($it)" })
            .joinToString(" ").ifEmpty { null },
        city = listOfNotNull(o.optString("city").ifEmpty { null }, o.optString("regionName").ifEmpty { null }).distinct().joinToString(", ").ifEmpty { null },
        timezone = o.optString("timezone").ifEmpty { null },
    )

    /** Two independent services, in case one is blocked. */
    private fun lookup(network: Network?): Pair<JSONObject, String>? {
        text("https://ipwho.is/", network)?.let { t ->
            runCatching { JSONObject(t) }.getOrNull()?.takeIf { it.optBoolean("success", false) }?.let { return it to "ipwho" }
        }
        text("http://ip-api.com/json/?fields=status,query,country,countryCode,regionName,city,isp,org,as,timezone", network)?.let { t ->
            runCatching { JSONObject(t) }.getOrNull()?.takeIf { it.optString("status") == "success" }?.let { return it to "ipapi" }
        }
        return null
    }

    private fun text(url: String, network: Network?): String? = runCatching {
        val u = URL(url)
        val c = (network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
        try {
            c.connectTimeout = 4000; c.readTimeout = 4000
            c.setRequestProperty("User-Agent", "NetworkScan/1.0")
            if (c.responseCode != 200) return@runCatching null
            c.inputStream.use { s ->
                val buf = ByteArray(16 * 1024); var n = 0
                while (n < buf.size) { val k = s.read(buf, n, buf.size - n); if (k < 0) break; n += k }
                String(buf, 0, n, Charsets.UTF_8)
            }
        } finally { c.disconnect() }
    }.getOrNull()

    /** Best of three TCP handshakes to port 443 (or 53 for bare DNS IPs). */
    private fun connectMs(host: String, network: Network?): Long? {
        val addr = runCatching { (network?.getAllByName(host) ?: InetAddress.getAllByName(host)).first { it is java.net.Inet4Address } }
            .getOrNull() ?: return null
        val port = if (host[0].isDigit()) 53 else 443
        return (1..3).mapNotNull {
            runCatching {
                val t0 = System.nanoTime()
                (network?.socketFactory?.createSocket() ?: Socket()).use { s -> s.connect(InetSocketAddress(addr, port), 2500) }
                (System.nanoTime() - t0) / 1_000_000
            }.getOrNull()
        }.minOrNull()
    }
}
