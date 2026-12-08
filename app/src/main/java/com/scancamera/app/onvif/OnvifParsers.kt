package com.scancamera.app.onvif

import java.time.LocalDateTime
import java.time.ZoneOffset

/** Pure parsers for ONVIF SOAP response bodies (unit-tested with canned XML). */
object OnvifParsers {

    private fun XNode.bool(vararg p: String) = textAt(*p)?.equals("true", true) == true
    private fun XNode.int(vararg p: String) = textAt(*p)?.toDoubleOrNull()?.toInt()
    private fun XNode.float(vararg p: String) = textAt(*p)?.toFloatOrNull()

    fun deviceInfo(body: XNode): DeviceInfo {
        val r = body.find("GetDeviceInformationResponse") ?: body
        return DeviceInfo(
            r.textAt("Manufacturer"), r.textAt("Model"), r.textAt("FirmwareVersion"),
            r.textAt("SerialNumber"), r.textAt("HardwareId"),
        )
    }

    fun dateTime(body: XNode): DateTimeInfo {
        val d = body.find("SystemDateAndTime") ?: body
        val utc = d.child("UTCDateTime")
        val millis = utc?.let {
            runCatching {
                LocalDateTime.of(
                    it.int("Date", "Year")!!, it.int("Date", "Month")!!, it.int("Date", "Day")!!,
                    it.int("Time", "Hour")!!, it.int("Time", "Minute")!!, it.int("Time", "Second")!!,
                ).toInstant(ZoneOffset.UTC).toEpochMilli()
            }.getOrNull()
        }
        return DateTimeInfo(d.textAt("DateTimeType"), d.bool("DaylightSavings"), d.textAt("TimeZone", "TZ"), millis)
    }

    /** From GetCapabilitiesResponse; falls back to null fields if missing. */
    fun capabilities(body: XNode, deviceUrl: String): ServiceUrls {
        val c = body.find("Capabilities") ?: body
        fun x(n: String) = c.child(n)?.textAt("XAddr")
        return ServiceUrls(deviceUrl, x("Media"), x("Imaging"), x("PTZ"), x("Events"))
    }

    /** From GetServicesResponse. */
    fun services(body: XNode, deviceUrl: String): ServiceUrls {
        val map = body.findAll("Service").associate { (it.textAt("Namespace") ?: "") to (it.textAt("XAddr") ?: "") }
        fun x(ns: String) = map[ns]?.takeIf { it.isNotEmpty() }
        return ServiceUrls(deviceUrl, x(Ns.TRT), x(Ns.TIMG), x(Ns.TPTZ), x("http://www.onvif.org/ver10/events/wsdl"))
    }

    fun networkInterfaces(body: XNode): List<NetInterface> = body.findAll("NetworkInterfaces").map { n ->
        val v4 = n.path("IPv4", "Config")
        val manual = v4?.child("Manual")
        val fromDhcp = v4?.child("FromDHCP")
        val dhcp = v4?.bool("DHCP") == true
        val addr = (if (dhcp) fromDhcp else manual) ?: manual ?: fromDhcp ?: v4?.child("LinkLocal")
        NetInterface(
            token = n.attr("token") ?: "",
            name = n.textAt("Info", "Name"),
            mac = n.textAt("Info", "HwAddress"),
            enabled = n.bool("Enabled"),
            dhcp = dhcp,
            address = addr?.textAt("Address"),
            prefix = addr?.int("PrefixLength"),
            mtu = n.int("Info", "MTU"),
        )
    }

    private fun addresses(nodes: List<XNode>) = nodes.mapNotNull {
        it.textAt("IPv4Address") ?: it.textAt("DNSname") ?: it.textAt("IPv6Address")
    }

    fun dns(body: XNode): DnsInfo {
        val d = body.find("DNSInformation") ?: body
        val fromDhcp = d.bool("FromDHCP")
        val servers = addresses(d.childrenNamed(if (fromDhcp) "DNSFromDHCP" else "DNSManual"))
            .ifEmpty { addresses(d.childrenNamed("DNSManual") + d.childrenNamed("DNSFromDHCP")) }
        return DnsInfo(fromDhcp, servers)
    }

    fun ntp(body: XNode): NtpInfo {
        val d = body.find("NTPInformation") ?: body
        val fromDhcp = d.bool("FromDHCP")
        val servers = addresses(d.childrenNamed(if (fromDhcp) "NTPFromDHCP" else "NTPManual"))
            .ifEmpty { addresses(d.childrenNamed("NTPManual") + d.childrenNamed("NTPFromDHCP")) }
        return NtpInfo(fromDhcp, servers)
    }

    fun hostname(body: XNode): HostnameInfo {
        val h = body.find("HostnameInformation") ?: body
        return HostnameInfo(h.bool("FromDHCP"), h.textAt("Name"))
    }

    fun gateway(body: XNode): List<String> =
        body.find("NetworkGateway")?.childrenNamed("IPv4Address")?.map { it.text }.orEmpty()

    fun protocols(body: XNode): List<NetProtocol> = body.findAll("NetworkProtocols").map {
        NetProtocol(it.textAt("Name") ?: "?", it.bool("Enabled"), it.childrenNamed("Port").mapNotNull { p -> p.text.toIntOrNull() })
    }

    fun users(body: XNode): List<OnvifUser> = body.findAll("User").map {
        OnvifUser(it.textAt("Username") ?: "?", it.textAt("UserLevel") ?: "?")
    }

    fun profiles(body: XNode): List<MediaProfile> = body.findAll("Profiles").map { p ->
        val vec = p.child("VideoEncoderConfiguration")
        MediaProfile(
            token = p.attr("token") ?: "",
            name = p.textAt("Name") ?: p.attr("token") ?: "Profile",
            videoSourceToken = p.child("VideoSourceConfiguration")?.textAt("SourceToken"),
            encoderToken = vec?.attr("token"),
            encoding = vec?.textAt("Encoding"),
            width = vec?.int("Resolution", "Width"),
            height = vec?.int("Resolution", "Height"),
            fps = vec?.int("RateControl", "FrameRateLimit"),
            bitrate = vec?.int("RateControl", "BitrateLimit"),
            quality = vec?.float("Quality"),
            govLength = vec?.int("H264", "GovLength"),
            hasPtz = p.child("PTZConfiguration") != null,
        )
    }

    fun mediaUri(body: XNode): String? = body.find("MediaUri")?.textAt("Uri") ?: body.find("Uri")?.text

    private fun XNode.intRange() = int("Min")?.let { mn -> int("Max")?.let { mx -> IntRange2(mn, mx) } }
    private fun XNode.floatRange() = float("Min")?.let { mn -> float("Max")?.let { mx -> FloatRange2(mn, mx) } }

    fun encoderOptions(body: XNode, encoding: String?): EncoderOptions {
        val o = body.find("Options") ?: body
        val codec = when {
            encoding.equals("JPEG", true) -> o.child("JPEG")
            encoding.equals("MPEG4", true) -> o.child("MPEG4")
            else -> o.child("H264")
        } ?: o.child("H264") ?: o.child("JPEG")
        val res = codec?.childrenNamed("ResolutionsAvailable")?.mapNotNull {
            val w = it.int("Width"); val h = it.int("Height")
            if (w != null && h != null) w to h else null
        }.orEmpty()
        val ext = o.child("Extension")?.let { e ->
            when {
                encoding.equals("JPEG", true) -> e.child("JPEG")
                else -> e.child("H264")
            }
        }
        return EncoderOptions(
            resolutions = res.distinct().sortedByDescending { it.first * it.second },
            fps = codec?.child("FrameRateRange")?.intRange(),
            quality = o.child("QualityRange")?.floatRange(),
            gov = codec?.child("GovLengthRange")?.intRange(),
            bitrate = ext?.child("BitrateRange")?.intRange(),
        )
    }

    fun imagingSettings(body: XNode): ImagingSettings {
        val s = body.find("ImagingSettings") ?: body
        return ImagingSettings(
            s.float("Brightness"), s.float("ColorSaturation"), s.float("Contrast"), s.float("Sharpness"),
            s.textAt("IrCutFilter"),
        )
    }

    fun imagingOptions(body: XNode): ImagingOptions {
        val o = body.find("ImagingOptions") ?: body
        return ImagingOptions(
            o.child("Brightness")?.floatRange(), o.child("ColorSaturation")?.floatRange(),
            o.child("Contrast")?.floatRange(), o.child("Sharpness")?.floatRange(),
            o.childrenNamed("IrCutFilterModes").map { it.text },
        )
    }

    /** Parse a WS-Discovery ProbeMatches envelope. */
    fun probeMatches(xml: String, sourceIp: String?): List<ProbeMatch> {
        val root = runCatching { Xml.parse(xml) }.getOrNull() ?: return emptyList()
        return root.findAll("ProbeMatch").map { m ->
            ProbeMatch(
                endpoint = m.find("EndpointReference")?.textAt("Address"),
                types = m.textAt("Types")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty(),
                scopes = m.textAt("Scopes")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty(),
                xaddrs = m.textAt("XAddrs")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty(),
                sourceIp = sourceIp,
            )
        }
    }
}
