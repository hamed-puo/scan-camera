package com.scancamera.app.net

import android.net.Network
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL

/** What the modem/router tells about itself (UPnP IGD, its web page, open services). */
data class RouterInfo(
    val name: String? = null,
    val maker: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val adminUrl: String? = null,
    /** The router's own internet-side address, from UPnP. */
    val wanIp: String? = null,
    val wanStatus: String? = null,
    val uptimeSec: Long? = null,
    /** "DSL", "Ethernet", "POTS"… */
    val wanType: String? = null,
    val wanLink: String? = null,
    val upKbps: Long? = null,
    val downKbps: Long? = null,
    val upnp: Boolean = false,
    val webTitle: String? = null,
    val webServer: String? = null,
    val webRealm: String? = null,
    /** (port, service) pairs that answered. */
    val openPorts: List<Pair<Int, String>> = emptyList(),
    val pingMs: Long? = null,
)

object RouterInfoReader {

    private val PORTS = listOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 53 to "DNS", 80 to "HTTP", 443 to "HTTPS", 1900 to "UPnP",
        5000 to "UPnP/HTTP", 7547 to "TR-069", 8080 to "HTTP-alt", 8291 to "Winbox (MikroTik)", 8443 to "HTTPS-alt",
        49152 to "UPnP", 52869 to "UPnP",
    )

    fun read(gateway: String, network: Network?): RouterInfo {
        var r = RouterInfo()
        r = r.copy(pingMs = ping(gateway, network))
        runCatching { upnp(gateway, network) }.getOrNull()?.let { u ->
            r = u.copy(pingMs = r.pingMs)
        }
        val open = PORTS.filter { (p, _) -> tcpOpen(gateway, p, network) }
        r = r.copy(openPorts = open)
        val webPort = listOf(80, 8080).firstOrNull { p -> open.any { it.first == p } }
        webPort?.let { p ->
            Banner.http(gateway, p)?.let { b -> r = r.copy(webTitle = b.title, webServer = b.server, webRealm = b.realm) }
        }
        if (r.adminUrl == null) r = r.copy(
            adminUrl = when {
                open.any { it.first == 80 } -> "http://$gateway"
                open.any { it.first == 443 } -> "https://$gateway"
                webPort != null -> "http://$gateway:$webPort"
                else -> null
            },
        )
        return r
    }

    private fun ping(ip: String, network: Network?): Long? {
        val times = (1..3).mapNotNull {
            val t0 = System.nanoTime()
            if (tcpOpen(ip, 80, network, 800, refusedOk = true) || tcpOpen(ip, 53, network, 800, refusedOk = true))
                (System.nanoTime() - t0) / 1_000_000 else null
        }
        return times.minOrNull()
    }

    private fun tcpOpen(ip: String, port: Int, network: Network?, timeout: Int = 700, refusedOk: Boolean = false): Boolean = try {
        val s = network?.socketFactory?.createSocket() ?: Socket()
        s.use { it.connect(InetSocketAddress(ip, port), timeout) }
        true
    } catch (e: Exception) {
        refusedOk && e.message?.contains("refused", true) == true
    }

    // ------------------------------------------------------------ UPnP IGD

    private const val IGD = "urn:schemas-upnp-org:device:InternetGatewayDevice:1"

    private fun upnp(gateway: String, network: Network?): RouterInfo? {
        val location = ssdpLocation(gateway, network) ?: return null
        val u = URL(location)
        if (u.host != gateway) return null
        val xml = get(u, network) ?: return null
        fun tag(name: String, src: String = xml) =
            Regex("<(?:\\w+:)?$name>\\s*([^<]*?)\\s*</(?:\\w+:)?$name>").find(src)?.groupValues?.get(1)?.ifEmpty { null }
        val base = tag("URLBase")?.let { runCatching { URL(it) }.getOrNull() } ?: u
        val services = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }
            .mapNotNull { s -> (tag("serviceType", s) ?: return@mapNotNull null) to (tag("controlURL", s) ?: return@mapNotNull null) }
            .toList()
        var r = RouterInfo(
            upnp = true,
            name = tag("friendlyName"),
            maker = tag("manufacturer"),
            model = listOfNotNull(tag("modelName"), tag("modelNumber")).distinct().joinToString(" ").ifEmpty { null },
            serial = tag("serialNumber"),
            adminUrl = tag("presentationURL")?.let { p -> runCatching { URL(base, p).toString() }.getOrNull() }
                ?.takeIf { URL(it).host == gateway },
        )
        val wan = services.firstOrNull { "WANIPConnection" in it.first } ?: services.firstOrNull { "WANPPPConnection" in it.first }
        wan?.let { (type, ctl) ->
            val url = URL(base, ctl)
            soap(url, type, "GetExternalIPAddress", network)?.let { b -> r = r.copy(wanIp = tag("NewExternalIPAddress", b)) }
            soap(url, type, "GetStatusInfo", network)?.let { b ->
                r = r.copy(wanStatus = tag("NewConnectionStatus", b), uptimeSec = tag("NewUptime", b)?.toLongOrNull())
            }
        }
        services.firstOrNull { "WANCommonInterfaceConfig" in it.first }?.let { (type, ctl) ->
            soap(URL(base, ctl), type, "GetCommonLinkProperties", network)?.let { b ->
                r = r.copy(
                    wanType = tag("NewWANAccessType", b),
                    wanLink = tag("NewPhysicalLinkStatus", b),
                    upKbps = tag("NewLayer1UpstreamMaxBitRate", b)?.toLongOrNull()?.div(1000)?.takeIf { it > 0 },
                    downKbps = tag("NewLayer1DownstreamMaxBitRate", b)?.toLongOrNull()?.div(1000)?.takeIf { it > 0 },
                )
            }
        }
        return r
    }

    private fun ssdpLocation(gateway: String, network: Network?): String? {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $IGD\r\n\r\n").toByteArray()
        DatagramSocket().use { s ->
            runCatching { network?.bindSocket(s) }
            s.soTimeout = 400
            val gw = InetAddress.getByName(gateway)
            val end = System.currentTimeMillis() + 2500
            var sent = 0
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end) {
                if (sent < 2) {
                    runCatching { s.send(DatagramPacket(msg, msg.size, gw, 1900)) }
                    runCatching { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("239.255.255.250"), 1900)) }
                    sent++
                }
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                if (p.address.hostAddress != gateway) continue
                val h = ClientId.parseSsdp(String(p.data, 0, p.length, Charsets.UTF_8))
                h["location"]?.let { return it }
            }
        }
        return null
    }

    private fun open(u: URL, network: Network?) = ((network?.openConnection(u) ?: u.openConnection()) as HttpURLConnection).apply {
        connectTimeout = 2000; readTimeout = 2500; instanceFollowRedirects = false
    }

    private fun readCapped(c: HttpURLConnection): String? = runCatching {
        (if (c.responseCode >= 400) c.errorStream else c.inputStream)?.use { s ->
            val buf = ByteArray(128 * 1024); var n = 0
            while (n < buf.size) { val k = s.read(buf, n, buf.size - n); if (k < 0) break; n += k }
            String(buf, 0, n, Charsets.UTF_8)
        }
    }.getOrNull()

    private fun get(u: URL, network: Network?): String? {
        val c = open(u, network)
        return try { readCapped(c) } finally { c.disconnect() }
    }

    private fun soap(url: URL, service: String, action: String, network: Network?): String? = runCatching {
        val body = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
            """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service"/></s:Body></s:Envelope>"""
        val c = open(url, network)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            c.setRequestProperty("SOAPAction", "\"$service#$action\"")
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) null else readCapped(c)
        } finally { c.disconnect() }
    }.getOrNull()
}

/**
 * A stable identity of the modem/router without the Location permission (which Android
 * requires for the Wi-Fi BSSID): its UPnP device UUID, else a fingerprint of its web server.
 */
object RouterId {
    fun read(gateway: String, network: Network?): String? = upnpUuid(gateway, network) ?: webFingerprint(gateway)

    private fun upnpUuid(gateway: String, network: Network?): String? = runCatching {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\n" +
            "ST: upnp:rootdevice\r\n\r\n").toByteArray()
        DatagramSocket().use { s ->
            runCatching { network?.bindSocket(s) }
            s.soTimeout = 300
            val gw = InetAddress.getByName(gateway)
            val end = System.currentTimeMillis() + 1800
            var sent = 0
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < end) {
                if (sent < 2) {
                    runCatching { s.send(DatagramPacket(msg, msg.size, gw, 1900)) }
                    runCatching { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("239.255.255.250"), 1900)) }
                    sent++
                }
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                if (p.address.hostAddress != gateway) continue
                val usn = ClientId.parseSsdp(String(p.data, 0, p.length, Charsets.UTF_8))["usn"] ?: continue
                Regex("uuid:([0-9a-fA-F-]{8,})").find(usn)?.let { return@runCatching "upnp:" + it.groupValues[1].lowercase() }
            }
        }
        null
    }.getOrNull()

    private fun webFingerprint(gateway: String): String? {
        val b = Banner.http(gateway, 80) ?: Banner.http(gateway, 8080) ?: return null
        val f = listOfNotNull(b.server, b.title, b.realm).joinToString("|").ifEmpty { return null }
        val h = java.security.MessageDigest.getInstance("SHA-256").digest(f.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return "web:$h"
    }
}
