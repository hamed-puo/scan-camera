package com.scancamera.app.net

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.random.Random

/** What a host says about itself through standard LAN name protocols. */
data class ClientInfo(
    val netbiosName: String? = null,
    val workgroup: String? = null,
    /** From NetBIOS (Windows/Samba report their MAC in NBSTAT replies). */
    val mac: String? = null,
    /** mDNS/Bonjour host name, e.g. "Hameds-iPhone.local". */
    val mdnsName: String? = null,
    /** UPnP (SSDP) device description. */
    val upnpName: String? = null,
    val upnpMaker: String? = null,
    val upnpModel: String? = null,
    val upnpType: String? = null,
    val upnpServer: String? = null,
) {
    fun merge(o: ClientInfo?): ClientInfo = if (o == null) this else ClientInfo(
        netbiosName ?: o.netbiosName, workgroup ?: o.workgroup, mac ?: o.mac, mdnsName ?: o.mdnsName,
        upnpName ?: o.upnpName, upnpMaker ?: o.upnpMaker, upnpModel ?: o.upnpModel, upnpType ?: o.upnpType,
        upnpServer ?: o.upnpServer,
    )

    /** Short human name, best first. */
    val displayName: String?
        get() = upnpName ?: mdnsName?.removeSuffix(".")?.removeSuffix(".local") ?: netbiosName
}

/**
 * Asks every live host "who are you?" with NetBIOS (Windows, NAS), mDNS reverse lookup
 * (Apple, Linux, Chromecast, printers) and SSDP/UPnP (TVs, routers, NAS, printers).
 * All of these work without root; Android itself does not expose the ARP table any more.
 */
object ClientId {

    // ------------------------------------------------------------ NetBIOS NBSTAT (UDP 137)

    fun nbstatQuery(id: Int = Random.nextInt(0x10000)): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 0xff)
        out.write(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        // "*" padded to 16 bytes, first-level encoded: '*' = 0x2A -> "CK", 0x00 -> "AA".
        out.write(0x20); out.write("CK".toByteArray()); repeat(15) { out.write("AA".toByteArray()) }; out.write(0)
        out.write(byteArrayOf(0, 0x21, 0, 1)) // NBSTAT, IN
        return out.toByteArray()
    }

    fun parseNbstat(d: ByteArray, len: Int = d.size): ClientInfo? {
        // header(12) + name(34) + type/class(4) + ttl(4) + rdlength(2) = 56
        if (len < 57) return null
        val count = d[56].toInt() and 0xff
        var p = 57
        var name: String? = null
        var group: String? = null
        repeat(count) {
            if (p + 18 > len) return@repeat
            val n = String(d, p, 15, Charsets.ISO_8859_1).trimEnd(' ', '\u0000')
            val suffix = d[p + 15].toInt() and 0xff
            val isGroup = (d[p + 16].toInt() and 0x80) != 0
            if (suffix == 0x00 && !isGroup && name == null) name = n
            if (suffix == 0x00 && isGroup && group == null) group = n
            p += 18
        }
        val mac = if (p + 6 <= len) (0 until 6).joinToString(":") { "%02x".format(d[p + it]) }.takeIf { it != "00:00:00:00:00:00" } else null
        if (name == null && group == null) return null
        return ClientInfo(netbiosName = name, workgroup = group, mac = mac)
    }

    // ------------------------------------------------------------ mDNS reverse PTR (UDP 5353)

    fun mdnsReverseQuery(ip: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        (ip.split('.').reversed() + listOf("in-addr", "arpa")).forEach { l ->
            out.write(l.length); out.write(l.toByteArray())
        }
        out.write(0)
        out.write(byteArrayOf(0, 12, 0x80.toByte(), 1)) // PTR, IN with "unicast response" bit
        return out.toByteArray()
    }

    /** Reads a DNS name at [start], following compression pointers. Returns (name, next offset). */
    private fun readName(d: ByteArray, len: Int, start: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var p = start
        var next = -1
        var hops = 0
        while (p < len && hops < 32) {
            val l = d[p].toInt() and 0xff
            when {
                l == 0 -> { p++; break }
                l and 0xc0 == 0xc0 -> {
                    if (p + 1 >= len) break
                    if (next < 0) next = p + 2
                    p = ((l and 0x3f) shl 8) or (d[p + 1].toInt() and 0xff)
                    hops++
                }
                else -> {
                    if (p + 1 + l > len) break
                    labels += String(d, p + 1, l, Charsets.UTF_8); p += 1 + l
                }
            }
        }
        return labels.joinToString(".") to (if (next >= 0) next else p)
    }

    fun parseMdnsPtr(d: ByteArray, len: Int = d.size): String? {
        if (len < 12) return null
        val qd = ((d[4].toInt() and 0xff) shl 8) or (d[5].toInt() and 0xff)
        val an = ((d[6].toInt() and 0xff) shl 8) or (d[7].toInt() and 0xff)
        var p = 12
        repeat(qd) { p = readName(d, len, p).second + 4 }
        repeat(an) {
            val (_, after) = readName(d, len, p)
            if (after + 10 > len) return null
            val type = ((d[after].toInt() and 0xff) shl 8) or (d[after + 1].toInt() and 0xff)
            val rdlen = ((d[after + 8].toInt() and 0xff) shl 8) or (d[after + 9].toInt() and 0xff)
            val rd = after + 10
            if (type == 12) return readName(d, len, rd).first.ifEmpty { null }
            p = rd + rdlen
        }
        return null
    }

    // ------------------------------------------------------------ SSDP / UPnP (UDP 1900)

    val SSDP_SEARCH: ByteArray = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()

    /** Header map (lower-case keys) of an SSDP reply. */
    fun parseSsdp(text: String): Map<String, String> = text.split("\r\n", "\n").drop(1).mapNotNull { l ->
        val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
    }.toMap()

    private fun tag(xml: String, name: String) =
        Regex("<(?:\\w+:)?$name>\\s*([^<]*?)\\s*</(?:\\w+:)?$name>").find(xml)?.groupValues?.get(1)?.ifEmpty { null }

    fun parseUpnpXml(xml: String, server: String?): ClientInfo = ClientInfo(
        upnpName = tag(xml, "friendlyName"),
        upnpMaker = tag(xml, "manufacturer"),
        upnpModel = listOfNotNull(tag(xml, "modelName"), tag(xml, "modelNumber")).distinct().joinToString(" ").ifEmpty { null },
        upnpType = tag(xml, "deviceType")?.substringAfter(":device:")?.substringBefore(':'),
        upnpServer = server,
    )

    // ------------------------------------------------------------ run

    fun discover(ips: Collection<String>, timeoutMs: Long = 2500): Map<String, ClientInfo> {
        val out = ConcurrentHashMap<String, ClientInfo>()
        fun add(ip: String, c: ClientInfo) { out.merge(ip, c) { a, b -> a.merge(b) } }
        val targets = ips.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
        val wanted = ips.toHashSet()
        val end = System.currentTimeMillis() + timeoutMs

        fun loop(sock: DatagramSocket, send: () -> Unit, onPacket: (DatagramPacket) -> Unit) = thread(isDaemon = true) {
            sock.use { s ->
                s.soTimeout = 250
                val buf = ByteArray(9000)
                runCatching { send() }
                var resent = false
                while (System.currentTimeMillis() < end) {
                    if (!resent && System.currentTimeMillis() > end - timeoutMs / 2) { runCatching { send() }; resent = true }
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
                    runCatching { onPacket(p) }
                }
            }
        }

        val upnpLocations = ConcurrentHashMap<String, Pair<String, String?>>()
        val nb = DatagramSocket()
        val md = DatagramSocket()
        val ss = DatagramSocket()
        val jobs = listOf(
            loop(nb, { val q = nbstatQuery(); targets.forEach { a -> runCatching { nb.send(DatagramPacket(q, q.size, a, 137)) } } }) { p ->
                val ip = p.address.hostAddress ?: return@loop
                if (ip in wanted) parseNbstat(p.data, p.length)?.let { add(ip, it) }
            },
            loop(md, {
                targets.forEach { a ->
                    val q = mdnsReverseQuery(a.hostAddress ?: return@forEach)
                    runCatching { md.send(DatagramPacket(q, q.size, a, 5353)) }
                }
            }) { p ->
                val ip = p.address.hostAddress ?: return@loop
                if (ip in wanted) parseMdnsPtr(p.data, p.length)?.let { add(ip, ClientInfo(mdnsName = it)) }
            },
            loop(ss, { ss.send(DatagramPacket(SSDP_SEARCH, SSDP_SEARCH.size, InetAddress.getByName("239.255.255.250"), 1900)) }) { p ->
                val ip = p.address.hostAddress ?: return@loop
                if (ip !in wanted) return@loop
                val h = parseSsdp(String(p.data, 0, p.length, Charsets.UTF_8))
                h["location"]?.let { loc -> upnpLocations.putIfAbsent(ip, loc to h["server"]) }
            },
        )
        jobs.forEach { it.join(timeoutMs + 1000) }

        // Fetch each UPnP description (in parallel, short timeouts). Only from the replying host itself.
        upnpLocations.map { (ip, v) ->
            thread(isDaemon = true) {
                val (loc, server) = v
                runCatching {
                    val u = URL(loc)
                    if (u.host != ip) return@runCatching
                    val c = u.openConnection() as HttpURLConnection
                    c.connectTimeout = 1500; c.readTimeout = 1500
                    val xml = c.inputStream.use { s ->
                        val buf = ByteArray(64 * 1024); var n = 0
                        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        String(buf, 0, n, Charsets.UTF_8)
                    }
                    c.disconnect()
                    add(ip, parseUpnpXml(xml, server))
                }.onFailure { add(ip, ClientInfo(upnpServer = server)) }
            }
        }.forEach { it.join(2500) }
        return out
    }
}
