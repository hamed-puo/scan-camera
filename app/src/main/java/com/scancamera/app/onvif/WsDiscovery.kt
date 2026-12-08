package com.scancamera.app.onvif

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.UUID

/**
 * ONVIF WS-Discovery (UDP 3702). Sends Probe to the multicast group and,
 * because many access points drop multicast, also unicast to every known host.
 * The caller must hold a Wi-Fi MulticastLock on Android.
 */
object WsDiscovery {
    const val PORT = 3702
    private const val GROUP = "239.255.255.250"

    fun probeXml(types: String?): String {
        val typesXml = if (types != null) "<d:Types>$types</d:Types>" else ""
        return """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" """ +
            """xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" """ +
            """xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" """ +
            """xmlns:dn="http://www.onvif.org/ver10/network/wsdl" xmlns:tds="http://www.onvif.org/ver10/device/wsdl">""" +
            "<e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID>" +
            """<w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>""" +
            """<w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action>""" +
            "</e:Header><e:Body><d:Probe>$typesXml</d:Probe></e:Body></e:Envelope>"
    }

    /** Pick the XAddr whose host is the responding IP, else one on the same /24, else the first. */
    fun bestXAddr(m: ProbeMatch): String? {
        val ip = m.sourceIp
        val http = m.xaddrs.filter { it.startsWith("http", true) && !it.contains("[") }
        return http.firstOrNull { ip != null && (it.contains("//$ip:") || it.contains("//$ip/")) }
            ?: http.firstOrNull { ip != null && it.contains("//" + ip.substringBeforeLast('.') + ".") }
            ?: http.firstOrNull()
    }

    /**
     * Blocking. Returns matches keyed by responder IP.
     * [unicastTargets] are additionally probed directly.
     */
    fun discover(unicastTargets: Collection<String>, timeoutMs: Int = 3500): Map<String, List<ProbeMatch>> {
        val result = LinkedHashMap<String, MutableList<ProbeMatch>>()
        DatagramSocket().use { sock ->
            sock.broadcast = true
            sock.soTimeout = 400
            val group = InetAddress.getByName(GROUP)
            val probes = listOf(probeXml("dn:NetworkVideoTransmitter"), probeXml("tds:Device"), probeXml(null))
                .map { it.toByteArray(Charsets.UTF_8) }
            fun sendAll(addr: InetAddress) = probes.forEach { p ->
                runCatching { sock.send(DatagramPacket(p, p.size, addr, PORT)) }
            }
            repeat(2) { sendAll(group) }
            unicastTargets.forEach { ip -> runCatching { sendAll(InetAddress.getByName(ip)) } }

            val seen = HashSet<String>()
            val buf = ByteArray(65535)
            val end = System.currentTimeMillis() + timeoutMs
            var resent = false
            while (System.currentTimeMillis() < end) {
                if (!resent && System.currentTimeMillis() > end - timeoutMs / 2) {
                    // UDP is lossy and some recorders answer late: probe the silent hosts once more.
                    sendAll(group); resent = true
                    unicastTargets.filter { it !in result }.forEach { ip -> runCatching { sendAll(InetAddress.getByName(ip)) } }
                }
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val ip = pkt.address.hostAddress ?: continue
                val xml = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                for (m in OnvifParsers.probeMatches(xml, ip)) {
                    val key = (m.endpoint ?: "") + "|" + ip
                    if (seen.add(key)) result.getOrPut(ip) { mutableListOf() } += m
                }
            }
        }
        return result
    }
}
