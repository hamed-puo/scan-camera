package com.scancamera.app.net

import com.scancamera.app.onvif.ProbeMatch
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket

data class HttpBanner(val port: Int, val status: Int?, val server: String?, val title: String?, val realm: String?)
data class RtspBanner(val port: Int, val server: String?, val needsAuth: Boolean, val realm: String?)

enum class DeviceKind(val label: String) {
    CAMERA("Camera"), NVR("NVR / DVR"), ROUTER("Router / Gateway"), COMPUTER("Computer"),
    PHONE("Phone / Tablet"), MEDIA("TV / Media"), PRINTER("Printer"), THIS_PHONE("This phone"), UNKNOWN("Device")
}

object Ports {
    const val RTSP = 554
    val CAMERA_SIGNATURE = mapOf(
        8000 to "Hikvision SDK", 37777 to "Dahua SDK", 34567 to "XMEye / Xiongmai", 9000 to "Reolink",
        2020 to "TP-Link ONVIF", 8899 to "ONVIF (generic)", 8554 to "RTSP alt", 6036 to "Tiandy", 5544 to "RTSP alt",
    )
    val NAMES = mapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 53 to "DNS", 80 to "HTTP", 81 to "HTTP", 88 to "HTTP",
        139 to "NetBIOS", 443 to "HTTPS", 445 to "SMB", 554 to "RTSP", 631 to "IPP", 1935 to "RTMP",
        2020 to "ONVIF", 3389 to "RDP", 5000 to "HTTP/UPnP", 5544 to "RTSP", 6036 to "Tiandy", 7000 to "AirPlay",
        8000 to "Hik SDK", 8008 to "Cast", 8009 to "Cast", 8080 to "HTTP", 8081 to "HTTP", 8443 to "HTTPS",
        8554 to "RTSP", 8899 to "ONVIF", 9000 to "Reolink", 9100 to "Printer", 34567 to "XMEye",
        37777 to "Dahua", 49152 to "UPnP", 62078 to "iOS sync",
    )
    val SCAN = NAMES.keys.sorted()
    /** Probed on every address to decide whether a host is alive. */
    val QUICK = listOf(80, 443, 554, 22, 445, 8000, 8080, 62078, 53)
    val HTTP = listOf(80, 8080, 81, 88, 8081, 5000, 2020, 8899)
    val RTSP_PORTS = listOf(554, 8554, 5544)
}

/** Lightweight banner grabbing over raw sockets (Wi-Fi-bound via process binding). */
object Banner {

    private fun exchange(ip: String, port: Int, request: String, timeoutMs: Int, max: Int = 16384): String? = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            s.soTimeout = timeoutMs
            s.getOutputStream().apply { write(request.toByteArray(Charsets.ISO_8859_1)); flush() }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            val ins = s.getInputStream()
            while (out.size() < max) {
                val n = try { ins.read(buf) } catch (_: Exception) { -1 }
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toString("ISO-8859-1").takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    fun http(ip: String, port: Int, timeoutMs: Int = 1500): HttpBanner? {
        val raw = exchange(
            ip, port,
            "GET / HTTP/1.0\r\nHost: $ip\r\nUser-Agent: Mozilla/5.0\r\nAccept: */*\r\nConnection: close\r\n\r\n",
            timeoutMs,
        ) ?: return null
        return parseHttp(port, raw)
    }

    fun rtsp(ip: String, port: Int, timeoutMs: Int = 1500): RtspBanner? {
        val raw = exchange(
            ip, port,
            "DESCRIBE rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: ScanCamera\r\nAccept: application/sdp\r\n\r\n",
            timeoutMs, 4096,
        ) ?: return null
        return parseRtsp(port, raw)
    }

    private fun headers(raw: String): Map<String, String> = raw.substringBefore("\r\n\r\n").lines().drop(1)
        .mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }
        .toMap()

    private fun realmOf(h: String?) = h?.let { Regex("realm=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }

    fun parseHttp(port: Int, raw: String): HttpBanner? {
        if (!raw.startsWith("HTTP/")) return null
        val status = raw.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull()
        val h = headers(raw)
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(raw)?.groupValues?.get(1)?.trim()?.replace(Regex("\\s+"), " ")?.take(80)?.takeIf { it.isNotEmpty() }
        return HttpBanner(port, status, h["server"], title, realmOf(h["www-authenticate"]))
    }

    fun parseRtsp(port: Int, raw: String): RtspBanner? {
        if (!raw.startsWith("RTSP/")) return null
        val status = raw.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull()
        val h = headers(raw)
        return RtspBanner(port, h["server"], status == 401, realmOf(h["www-authenticate"]))
    }
}

/** Heuristic brand + device-kind detection from everything we learned. Pure. */
object BrandGuess {
    /** Brands set by a vendor discovery protocol: only cameras, DVRs and NVRs speak those. */
    private val VENDOR_BRANDS = setOf("Hikvision (or OEM)", "Dahua (or OEM)")


    private val brands = listOf(
        "Hikvision" to listOf("hikvision", "hik-connect", "app-webs", "dnvrs-webs", "hikvision-webs", "ds-2c", "ds-7", "ds-9", "ivms"),
        "Ezviz" to listOf("ezviz"),
        "Dahua" to listOf("dahua", "dh-ipc", "dh-nvr", "dhi-", "ipc-hfw", "ipc-hdw", "ipc-hdbw"),
        "Amcrest" to listOf("amcrest"),
        "Imou" to listOf("imou"),
        "Uniview" to listOf("uniview", "ipc32"),
        "Axis" to listOf("axis"),
        "Hanwha / Samsung" to listOf("hanwha", "wisenet", "samsung techwin"),
        "Bosch" to listOf("bosch"),
        "Vivotek" to listOf("vivotek"),
        "Reolink" to listOf("reolink"),
        "TP-Link" to listOf("tp-link", "tapo", "vigi"),
        "Foscam" to listOf("foscam"),
        "XMEye / Xiongmai" to listOf("xiongmai", "xmeye", "uc-httpd", "netsurveillance", "h264dvr"),
        "Tiandy" to listOf("tiandy"),
        "Milesight" to listOf("milesight"),
        "Panasonic / i-PRO" to listOf("panasonic", "i-pro"),
        "Sony" to listOf("sony"),
        "Honeywell" to listOf("honeywell"),
        "Mobotix" to listOf("mobotix"),
        "Grandstream" to listOf("grandstream"),
        "Ubiquiti" to listOf("ubiquiti", "unifi"),
        "Annke" to listOf("annke"),
        "Swann" to listOf("swann"),
        "Lorex" to listOf("lorex"),
        "Xiaomi" to listOf("xiaomi", "mijia"),
        "Brighton (QR Cloud)" to listOf("brighton", "qrcloud", "qr cloud", "qr-cloud"),
        "TSI" to listOf("tsi-", "tsi ipc", "tsi nvr", "tsi dvr"),
    )

    /** Brands that only make cameras/recorders, so a match alone is camera evidence. */
    private val cameraOnly = setOf(
        "Hikvision", "Ezviz", "Dahua", "Amcrest", "Imou", "Uniview", "Axis", "Hanwha / Samsung", "Vivotek",
        "Reolink", "Foscam", "XMEye / Xiongmai", "Tiandy", "Milesight", "Mobotix", "Annke", "Swann", "Lorex",
    )

    fun brand(
        onvif: List<ProbeMatch>, http: List<HttpBanner>, rtsp: RtspBanner?, ports: Set<Int>, hostname: String?,
    ): String? {
        val text = buildList {
            onvif.forEach { m -> add(m.name); add(m.hardware); add(m.manufacturer); addAll(m.scopes) }
            http.forEach { add(it.server); add(it.title); add(it.realm) }
            add(rtsp?.server); add(rtsp?.realm); add(hostname)
        }.filterNotNull().joinToString(" ").lowercase()
        brands.firstOrNull { (_, keys) -> keys.any { k -> text.contains(k) } }?.let { return it.first }
        if (Regex("\\bunv\\b").containsMatchIn(text)) return "Uniview"
        return when {
            37777 in ports -> "Dahua (or OEM)"
            34567 in ports -> "XMEye / Xiongmai"
            8000 in ports && 554 in ports -> "Hikvision (or OEM)"
            9000 in ports && 554 in ports -> "Reolink"
            2020 in ports -> "TP-Link"
            else -> null
        }
    }

    fun kind(
        isSelf: Boolean, isGateway: Boolean, onvif: List<ProbeMatch>, http: List<HttpBanner>,
        rtsp: RtspBanner?, ports: Set<Int>, brand: String?, vendorModel: String? = null,
        client: ClientInfo? = null, names: String = "",
    ): DeviceKind {
        if (isSelf) return DeviceKind.THIS_PHONE
        if (isGateway) return DeviceKind.ROUTER
        val text = (onvif.flatMap { it.scopes + listOfNotNull(it.hardware, it.name) } +
            http.flatMap { listOfNotNull(it.title, it.server, it.realm) } + listOfNotNull(vendorModel)).joinToString(" ").lowercase()
        val cameraEvidence = vendorModel != null || brand?.let { b -> VENDOR_BRANDS.any { b == it } } == true || onvif.isNotEmpty() || rtsp != null || ports.any { it in Ports.RTSP_PORTS } ||
            ports.any { it in setOf(8000, 37777, 34567, 6036, 8899, 2020) } || (brand != null && cameraOnly.any { brand.startsWith(it) })
        if (cameraEvidence) {
            val nvr = listOf("nvr", "dvr", "xvr", "hvr", "networkvideorecorder", "recorder", "ds-7", "ds-9").any { text.contains(it) }
            return if (nvr) DeviceKind.NVR else DeviceKind.CAMERA
        }
        kindFromNames(client, names)?.let { return it }
        return when {
            9100 in ports || 631 in ports -> DeviceKind.PRINTER
            62078 in ports -> DeviceKind.PHONE
            8008 in ports || 8009 in ports || 7000 in ports -> DeviceKind.MEDIA
            3389 in ports || 445 in ports || 139 in ports || 22 in ports -> DeviceKind.COMPUTER
            else -> DeviceKind.UNKNOWN
        }
    }

    private val PHONE_WORDS = listOf("iphone", "ipad", "android", "galaxy", "pixel", "redmi", "xiaomi", "poco", "huawei",
        "honor", "oneplus", "oppo", "vivo", "realme", "nokia", "motorola", "moto-", "sm-a", "sm-s", "sm-g", "sm-n", "phone")
    private val COMPUTER_WORDS = listOf("macbook", "imac", "mac-mini", "mac mini", "macmini", "macpro", "mac studio", "windows", "ubuntu", "debian", "raspberry", "desktop-", "laptop", "-pc", "pc-", "notebook", "workstation", "thinkpad")
    private val PRINTER_WORDS = listOf("printer", "laserjet", "deskjet", "officejet", "epson", "canon", "brother", "kyocera", "ricoh", "xerox")
    private val MEDIA_WORDS = listOf("tv", "chromecast", "roku", "firetv", "shield", "kodi", "appletv", "apple-tv", "bravia", "webos", "tizen", "receiver", "speaker", "sonos")

    /** Device kind from what the host calls itself (DHCP/mDNS/NetBIOS/UPnP names). */
    fun kindFromNames(client: ClientInfo?, names: String): DeviceKind? {
        val t = names.lowercase()
        val upnp = client?.upnpType?.lowercase().orEmpty()
        val svc = client?.services.orEmpty()
        return when {
            "googlecast" in svc || "airplay" in svc && "companion-link" !in svc || "amzn-wplay" in svc || "androidtvremote2" in svc -> DeviceKind.MEDIA
            "ipp" in svc || "printer" in svc || "pdl-datastream" in svc -> DeviceKind.PRINTER
            "apple-mobdev2" in svc || "companion-link" in svc && Regex("iphone|ipad", RegexOption.IGNORE_CASE).containsMatchIn(t) -> DeviceKind.PHONE
            "internetgatewaydevice" in upnp || "wanconnection" in upnp -> DeviceKind.ROUTER
            "mediarenderer" in upnp || "mediaserver" in upnp || MEDIA_WORDS.any { Regex("\\b$it").containsMatchIn(t) } -> DeviceKind.MEDIA
            "printer" in upnp || PRINTER_WORDS.any { it in t } -> DeviceKind.PRINTER
            PHONE_WORDS.any { it in t } -> DeviceKind.PHONE
            COMPUTER_WORDS.any { it in t } || client?.netbiosName != null -> DeviceKind.COMPUTER
            else -> null
        }
    }
}
