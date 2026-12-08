package com.scancamera.app.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** What a vendor discovery protocol says about a device (its own view, even on another subnet). */
data class VendorInfo(
    val protocol: String,
    val brand: String,
    val ip: String,
    val mask: String? = null,
    val gateway: String? = null,
    val mac: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val firmware: String? = null,
    val httpPort: Int? = null,
    val sdkPort: Int? = null,
    val dhcp: Boolean? = null,
    /** Hikvision: false = brand-new device that still needs a password (SADP "activation"). */
    val activated: Boolean? = null,
)

/**
 * Brand discovery protocols. Unlike ONVIF/TCP they answer by broadcast or multicast, so a device
 * shows up even when its IP is in a different range than the phone (same switch / Wi-Fi LAN).
 *
 * - Hikvision SADP (and OEMs: HiLook, HiWatch, LTS, Annke…): XML over multicast 239.255.255.250:37020
 * - Dahua DHIP (and OEMs: Imou, Amcrest, Lorex…): JSON in a DHIP header, broadcast UDP 37810
 * - Xiongmai / XMEye / NETsurveillance (most generic DVRs and IPCs): binary header + JSON, broadcast UDP 34569
 */
object VendorDiscovery {
    const val SADP_PORT = 37020
    const val DHIP_PORT = 37810
    const val XM_PORT = 34569
    private const val SADP_GROUP = "239.255.255.250"
    private const val DHIP_GROUP = "239.255.255.251"

    // ---------------------------------------------------------------- packets

    fun sadpProbe(uuid: String = UUID.randomUUID().toString().uppercase()): ByteArray =
        """<?xml version="1.0" encoding="utf-8"?><Probe><Uuid>$uuid</Uuid><Types>inquiry</Types></Probe>"""
            .toByteArray(Charsets.UTF_8)

    /** 32-byte DHIP header (" DHIP", session 0, id 0, length twice, little endian) + JSON. */
    fun dhipProbe(): ByteArray {
        val json = """{"method":"DHDiscover.search","params":{"mac":"","uni":1}}""".toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(32 + json.size).apply {
            order(ByteOrder.BIG_ENDIAN); putInt(0x20000000); putInt(0x44484950) // " \0\0\0DHIP"
            order(ByteOrder.LITTLE_ENDIAN); putLong(0); putInt(json.size); putInt(0); putInt(json.size); putInt(0)
            put(json)
        }.array()
    }

    /** 20-byte NETsurveillance header, message 1530 (IP search), empty body. */
    fun xmProbe(): ByteArray = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(0xff.toByte()); put(0); put(0); put(0)
        putInt(0); putInt(0) // session, sequence
        put(0); put(0)       // total / current packet
        putShort(1530); putInt(0)
    }.array()

    // ---------------------------------------------------------------- parsers

    private fun tag(xml: String, name: String): String? =
        Regex("<(?:\\w+:)?$name>([^<]*)</(?:\\w+:)?$name>").find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null }

    fun parseSadp(xml: String): VendorInfo? {
        if (!xml.contains("<ProbeMatch")) return null
        val ip = tag(xml, "IPv4Address")?.takeIf { isIpv4(it) } ?: return null
        return VendorInfo(
            protocol = "SADP", brand = "Hikvision (or OEM)", ip = ip,
            mask = tag(xml, "IPv4SubnetMask"), gateway = tag(xml, "IPv4Gateway"),
            mac = tag(xml, "MAC")?.let(::normMac),
            model = tag(xml, "DeviceDescription") ?: tag(xml, "DeviceType"),
            serial = tag(xml, "DeviceSN"),
            firmware = listOfNotNull(tag(xml, "SoftwareVersion"), tag(xml, "DSPVersion")).joinToString(" ").ifEmpty { null },
            httpPort = tag(xml, "HttpPort")?.toIntOrNull(),
            sdkPort = tag(xml, "CommandPort")?.toIntOrNull(),
            dhcp = tag(xml, "DHCP")?.toBooleanStrictOrNull(),
            activated = tag(xml, "Activated")?.toBooleanStrictOrNull(),
        )
    }

    private fun jsonStr(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*(?:\"([^\"]*)\"|(-?\\d+|true|false))").find(json)
            ?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }?.trim()?.ifEmpty { null }

    fun parseDhip(data: ByteArray, len: Int = data.size): VendorInfo? {
        val text = String(data, 0, len, Charsets.UTF_8)
        val json = text.substring(text.indexOf('{').takeIf { it >= 0 } ?: return null)
        if (!json.contains("deviceInfo", true) && !json.contains("IPv4Address")) return null
        // The address block sits inside "IPv4Address": { "IPAddress": ..., "SubnetMask": ..., "DefaultGateway": ... }
        val v4 = Regex("\"IPv4Address\"\\s*:\\s*\\{([^}]*)\\}").find(json)?.groupValues?.get(1) ?: json
        val ip = jsonStr(v4, "IPAddress")?.takeIf { isIpv4(it) } ?: return null
        return VendorInfo(
            protocol = "DHIP", brand = "Dahua (or OEM)", ip = ip,
            mask = jsonStr(v4, "SubnetMask"), gateway = jsonStr(v4, "DefaultGateway"),
            mac = (jsonStr(json, "Mac") ?: jsonStr(json, "mac"))?.let(::normMac),
            model = jsonStr(json, "DeviceType") ?: jsonStr(json, "DeviceClass"),
            serial = jsonStr(json, "SerialNo")?.takeUnless { it.all { c -> c == '0' } },
            firmware = jsonStr(json, "Version"),
            httpPort = jsonStr(json, "HttpPort")?.toIntOrNull(),
            sdkPort = jsonStr(json, "Port")?.toIntOrNull(),
            dhcp = jsonStr(v4, "DhcpEnable")?.toBooleanStrictOrNull(),
        )
    }

    /** XM encodes IPv4 as a little-endian hex int, e.g. "0x6401A8C0" = 192.168.1.100. */
    fun xmIp(hex: String?): String? {
        val v = hex?.removePrefix("0x")?.removePrefix("0X")?.toLongOrNull(16) ?: return null
        return "${v and 0xff}.${(v shr 8) and 0xff}.${(v shr 16) and 0xff}.${(v shr 24) and 0xff}"
    }

    fun parseXm(data: ByteArray, len: Int = data.size): VendorInfo? {
        if (len < 20 || data[0] != 0xff.toByte()) return null
        val msg = (data[14].toInt() and 0xff) or ((data[15].toInt() and 0xff) shl 8)
        if (msg != 1531) return null
        val json = String(data, 20, len - 20, Charsets.UTF_8)
        val ip = xmIp(jsonStr(json, "HostIP"))?.takeIf { isIpv4(it) && it != "0.0.0.0" } ?: return null
        return VendorInfo(
            protocol = "XM", brand = "XMEye / Xiongmai", ip = ip,
            mask = xmIp(jsonStr(json, "Submask")), gateway = xmIp(jsonStr(json, "GateWay")),
            mac = jsonStr(json, "MAC")?.let(::normMac),
            model = jsonStr(json, "DeviceType")?.takeUnless { it.all(Char::isDigit) } ?: jsonStr(json, "HostName"),
            serial = jsonStr(json, "SN"),
            firmware = jsonStr(json, "SoftWareVersion") ?: jsonStr(json, "Version"),
            httpPort = jsonStr(json, "HttpPort")?.toIntOrNull(),
            sdkPort = jsonStr(json, "TCPPort")?.toIntOrNull(),
        )
    }

    /** Diagnostic sink (logcat in the app). */
    @Volatile var log: (String) -> Unit = {}

    private fun isIpv4(s: String) = runCatching { Ipv4.toLong(s); s.count { it == '.' } == 3 }.getOrDefault(false)

    private fun normMac(m: String): String? =
        m.replace('-', ':').lowercase().takeIf { Regex("([0-9a-f]{2}:){5}[0-9a-f]{2}").matches(it) && it != "00:00:00:00:00:00" }

    // ---------------------------------------------------------------- network

    /**
     * Runs the three searches in parallel for [timeoutMs], probing twice.
     * [broadcasts]: extra directed broadcast addresses (e.g. 192.168.1.255) besides 255.255.255.255.
     */
    fun discover(broadcasts: List<String>, timeoutMs: Long = 3000): Map<String, VendorInfo> {
        val out = ConcurrentHashMap<String, VendorInfo>()
        val targets = (listOf("255.255.255.255") + broadcasts).distinct().mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
        val end = System.currentTimeMillis() + timeoutMs

        fun listen(sock: DatagramSocket, send: () -> Unit, parse: (ByteArray, Int) -> VendorInfo?) = thread(isDaemon = true) {
            sock.use { s ->
                s.soTimeout = 250
                val buf = ByteArray(16384)
                var resent = false
                runCatching { send() }
                while (System.currentTimeMillis() < end) {
                    if (!resent && System.currentTimeMillis() > end - timeoutMs / 2) { runCatching { send() }; resent = true }
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
                    val v = parse(p.data, p.length)
                    log("rx ${s.localPort} from ${p.address.hostAddress}:${p.port} len=${p.length} parsed=${v != null} " +
                        p.data.copyOf(minOf(p.length, 48)).joinToString("") { "%02x".format(it) })
                    v?.let { out.putIfAbsent(it.ip, it) }
                }
            }
        }

        /** Bound to the protocol port when possible: these devices often reply by broadcast to that port. */
        fun udp(port: Int): DatagramSocket = runCatching {
            DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(port)) }
        }.getOrElse { e -> log("bind $port failed: $e"); DatagramSocket().apply { broadcast = true } }

        val threads = buildList {
            runCatching {
                val group = InetAddress.getByName(SADP_GROUP)
                val ms = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(SADP_PORT)) }
                @Suppress("DEPRECATION") ms.joinGroup(group)
                add(listen(ms, { sadpProbe().let { ms.send(DatagramPacket(it, it.size, group, SADP_PORT)) } }) { d, l ->
                    parseSadp(String(d, 0, l, Charsets.UTF_8))
                })
            }
            runCatching {
                // Dahua answers on its multicast group, not to plain broadcasts.
                val group = InetAddress.getByName(DHIP_GROUP)
                val ms = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(DHIP_PORT)) }
                @Suppress("DEPRECATION") ms.joinGroup(group)
                add(listen(ms, {
                    val p = dhipProbe()
                    (listOf(group) + targets).forEach { a -> runCatching { ms.send(DatagramPacket(p, p.size, a, DHIP_PORT)) } }
                }, ::parseDhip))
            }
            runCatching {
                val s = udp(XM_PORT)
                add(listen(s, { val p = xmProbe(); targets.forEach { a -> s.send(DatagramPacket(p, p.size, a, XM_PORT)) } }, ::parseXm))
            }
        }
        threads.forEach { it.join(timeoutMs + 1000) }
        return out
    }
}
