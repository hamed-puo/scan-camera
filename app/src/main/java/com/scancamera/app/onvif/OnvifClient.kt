package com.scancamera.app.onvif

import java.net.URI
import java.time.Instant
import java.time.ZoneOffset

/** [httpRejected]: the device's own HTTP Digest/Basic check refused the username/password. */
class OnvifAuthException(msg: String, val httpRejected: Boolean = false) : Exception(msg)

/**
 * Blocking ONVIF client (call from Dispatchers.IO).
 *
 * Auth: WS-Security UsernameToken (clock-corrected using GetSystemDateAndTime) on every
 * request; a 401 challenge is answered with HTTP Digest/Basic. If HTTP auth refuses the
 * password we stop at once (Dahua & co. lock the account after a few failures); only a
 * SOAP-level auth fault makes us toggle WS-Security, once per session.
 */
class OnvifClient(
    /** The IP (or host) we actually reached the device on. */
    val host: String,
    deviceServiceUrl: String,
    val user: String,
    private val password: String,
    timeoutMs: Int = 8000,
) {
    val deviceUrl: String = rewriteHost(deviceServiceUrl)
    var timeOffsetMs = 0L
        private set
    var urls = ServiceUrls(deviceUrl, null, null, null, null)
        private set

    private val http = AuthHttpClient(user, password, timeoutMs).also { it.log = { m -> log("$host $m") } }
    private var useWsSecurity = true
    private var wsToggled = false

    /** Devices often report XAddrs with a stale/other-interface IP: force the host we reached. */
    fun rewriteHost(url: String): String = runCatching {
        val u = URI(url)
        if (u.host == null || u.host == host) url
        else URI(u.scheme, u.userInfo, host, u.port, u.path, u.query, u.fragment).toString()
    }.getOrDefault(url)

    fun call(url: String, body: String, auth: Boolean = true): XNode {
        val withWs = auth && user.isNotEmpty() && useWsSecurity
        try {
            return post(url, body, withWs)
        } catch (e: OnvifAuthException) {
            // HTTP Digest/Basic already refused the password: another try would only count towards a lockout.
            if (!auth || user.isEmpty() || e.httpRejected || wsToggled) throw e
            // Toggle WS-Security once (some devices want only HTTP Digest, some only WS).
            wsToggled = true
            useWsSecurity = !withWs
            log("$host auth fault, retrying with WS-Security=$useWsSecurity")
            return post(url, body, useWsSecurity)
        }
    }

    private fun post(url: String, body: String, withWs: Boolean): XNode {
        val env = Soap.envelope(body, if (withWs) WsAuth.create(user, password, timeOffsetMs) else null)
        val res = http.request(
            url, "POST", env.toByteArray(Charsets.UTF_8),
            "application/soap+xml; charset=utf-8",
        )
        if (res.code == 401 || res.code == 403) throw OnvifAuthException("Authentication failed (HTTP ${res.code})", http.lastRejected)
        val text = res.text
        if (text.isBlank()) throw OnvifFault(null, "Empty response (HTTP ${res.code})")
        try {
            return Soap.parseResponse(text)
        } catch (f: OnvifFault) {
            log("$host SOAP fault: ${f.code} ${f.reason}")
            if (f.isAuth) throw OnvifAuthException("Authentication failed: ${f.reason}")
            throw f
        } catch (e: Exception) {
            if (res.code >= 400) throw OnvifFault(null, "HTTP ${res.code}")
            throw OnvifFault(null, "Invalid response: ${e.message}")
        }
    }

    private fun media() = urls.media ?: throw OnvifFault(null, "Device has no Media service")
    private fun imaging() = urls.imaging ?: throw OnvifFault(null, "Device has no Imaging service")
    private fun ptz() = urls.ptz ?: throw OnvifFault(null, "Device has no PTZ service")
    private fun e(s: String) = Xml.esc(s)

    // ---------------- Device service ----------------

    fun getSystemDateAndTime(): DateTimeInfo {
        val body = runCatching { call(deviceUrl, "<tds:GetSystemDateAndTime/>", auth = false) }
            .getOrElse { if (it is OnvifAuthException) call(deviceUrl, "<tds:GetSystemDateAndTime/>") else throw it }
        val dt = OnvifParsers.dateTime(body)
        dt.utcMillis?.let { timeOffsetMs = it - System.currentTimeMillis() }
        return dt
    }

    fun getDeviceInformation() = OnvifParsers.deviceInfo(call(deviceUrl, "<tds:GetDeviceInformation/>"))

    fun loadServiceUrls(): ServiceUrls {
        val fromCaps = runCatching {
            OnvifParsers.capabilities(call(deviceUrl, "<tds:GetCapabilities><tds:Category>All</tds:Category></tds:GetCapabilities>"), deviceUrl)
        }.getOrNull()
        var u = fromCaps
        if (u == null || u.media == null) {
            runCatching {
                OnvifParsers.services(call(deviceUrl, "<tds:GetServices><tds:IncludeCapability>false</tds:IncludeCapability></tds:GetServices>"), deviceUrl)
            }.getOrNull()?.let { s ->
                u = ServiceUrls(deviceUrl, u?.media ?: s.media, u?.imaging ?: s.imaging, u?.ptz ?: s.ptz, u?.events ?: s.events)
            }
        }
        val r = u ?: ServiceUrls(deviceUrl, null, null, null, null)
        urls = ServiceUrls(
            deviceUrl,
            r.media?.let(::rewriteHost), r.imaging?.let(::rewriteHost),
            r.ptz?.let(::rewriteHost), r.events?.let(::rewriteHost),
        )
        return urls
    }

    fun getNetworkInterfaces() = OnvifParsers.networkInterfaces(call(deviceUrl, "<tds:GetNetworkInterfaces/>"))
    fun getDns() = OnvifParsers.dns(call(deviceUrl, "<tds:GetDNS/>"))
    fun getNtp() = OnvifParsers.ntp(call(deviceUrl, "<tds:GetNTP/>"))
    fun getHostname() = OnvifParsers.hostname(call(deviceUrl, "<tds:GetHostname/>"))
    fun getGateway() = OnvifParsers.gateway(call(deviceUrl, "<tds:GetNetworkDefaultGateway/>"))
    fun getProtocols() = OnvifParsers.protocols(call(deviceUrl, "<tds:GetNetworkProtocols/>"))
    fun getUsers() = OnvifParsers.users(call(deviceUrl, "<tds:GetUsers/>"))

    fun setHostname(name: String) {
        call(deviceUrl, "<tds:SetHostname><tds:Name>${e(name)}</tds:Name></tds:SetHostname>")
    }

    /** Set a manual NTP server (IP or DNS name). */
    fun setNtp(server: String) {
        val isIp = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(server)
        val entry = if (isIp) "<tt:Type>IPv4</tt:Type><tt:IPv4Address>${e(server)}</tt:IPv4Address>"
        else "<tt:Type>DNS</tt:Type><tt:DNSname>${e(server)}</tt:DNSname>"
        call(deviceUrl, "<tds:SetNTP><tds:FromDHCP>false</tds:FromDHCP><tds:NTPManual>$entry</tds:NTPManual></tds:SetNTP>")
    }

    /** Set the device clock to the phone's current UTC time, keeping its time zone. */
    fun syncTimeWithPhone(tz: String?) {
        val now = Instant.now().atOffset(ZoneOffset.UTC)
        val tzXml = tz?.takeIf { it.isNotBlank() }?.let { "<tds:TimeZone><tt:TZ>${e(it)}</tt:TZ></tds:TimeZone>" } ?: ""
        call(
            deviceUrl,
            "<tds:SetSystemDateAndTime><tds:DateTimeType>Manual</tds:DateTimeType>" +
                "<tds:DaylightSavings>false</tds:DaylightSavings>$tzXml<tds:UTCDateTime>" +
                "<tt:Time><tt:Hour>${now.hour}</tt:Hour><tt:Minute>${now.minute}</tt:Minute><tt:Second>${now.second}</tt:Second></tt:Time>" +
                "<tt:Date><tt:Year>${now.year}</tt:Year><tt:Month>${now.monthValue}</tt:Month><tt:Day>${now.dayOfMonth}</tt:Day></tt:Date>" +
                "</tds:UTCDateTime></tds:SetSystemDateAndTime>",
        )
        timeOffsetMs = 0
    }

    fun setUserPassword(username: String, newPassword: String, level: String) {
        call(
            deviceUrl,
            "<tds:SetUser><tds:User><tt:Username>${e(username)}</tt:Username>" +
                "<tt:Password>${e(newPassword)}</tt:Password><tt:UserLevel>${e(level)}</tt:UserLevel></tds:User></tds:SetUser>",
        )
    }

    fun createUser(username: String, password: String, level: String) {
        call(
            deviceUrl,
            "<tds:CreateUsers><tds:User><tt:Username>${e(username)}</tt:Username>" +
                "<tt:Password>${e(password)}</tt:Password><tt:UserLevel>${e(level)}</tt:UserLevel></tds:User></tds:CreateUsers>",
        )
    }

    fun deleteUser(username: String) {
        call(deviceUrl, "<tds:DeleteUsers><tds:Username>${e(username)}</tds:Username></tds:DeleteUsers>")
    }

    fun reboot(): String? = call(deviceUrl, "<tds:SystemReboot/>").find("Message")?.text

    // ---------------- Media service ----------------

    fun getProfiles() = OnvifParsers.profiles(call(media(), "<trt:GetProfiles/>"))

    fun getStreamUri(profileToken: String): String? {
        val body = call(
            media(),
            "<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream>" +
                "<tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup>" +
                "<trt:ProfileToken>${e(profileToken)}</trt:ProfileToken></trt:GetStreamUri>",
        )
        return OnvifParsers.mediaUri(body)?.let(::rewriteHost)
    }

    fun getSnapshotUri(profileToken: String): String? =
        OnvifParsers.mediaUri(
            call(media(), "<trt:GetSnapshotUri><trt:ProfileToken>${e(profileToken)}</trt:ProfileToken></trt:GetSnapshotUri>"),
        )?.let(::rewriteHost)

    /** Fetch a JPEG snapshot using HTTP Digest/Basic with the same credentials. */
    fun fetchSnapshot(uri: String): ByteArray {
        val res = AuthHttpClient(user, password, 10000).request(uri)
        if (res.code != 200) throw OnvifFault(null, "Snapshot failed (HTTP ${res.code})")
        return res.body
    }

    fun getEncoderOptions(encoderToken: String, profileToken: String?, encoding: String?): EncoderOptions {
        val p = profileToken?.let { "<trt:ProfileToken>${e(it)}</trt:ProfileToken>" } ?: ""
        return OnvifParsers.encoderOptions(
            call(media(), "<trt:GetVideoEncoderConfigurationOptions><trt:ConfigurationToken>${e(encoderToken)}</trt:ConfigurationToken>$p</trt:GetVideoEncoderConfigurationOptions>"),
            encoding,
        )
    }

    /**
     * Read-modify-write the full encoder configuration, so fields we don't
     * expose (multicast, session timeout, vendor extensions) are preserved.
     */
    fun setEncoder(encoderToken: String, width: Int?, height: Int?, fps: Int?, bitrate: Int?, quality: Float?, gov: Int?) {
        val body = call(
            media(),
            "<trt:GetVideoEncoderConfiguration><trt:ConfigurationToken>${e(encoderToken)}</trt:ConfigurationToken></trt:GetVideoEncoderConfiguration>",
        )
        var cfg = body.find("Configuration") ?: throw OnvifFault(null, "No encoder configuration in response")
        fun set(path: List<String>, v: Any?) {
            if (v == null) return
            var n: XNode? = cfg
            for (p in path) n = n?.child(p)
            if (n != null) cfg = Xml.withText(cfg, path, v.toString())
        }
        set(listOf("Resolution", "Width"), width)
        set(listOf("Resolution", "Height"), height)
        set(listOf("RateControl", "FrameRateLimit"), fps)
        set(listOf("RateControl", "BitrateLimit"), bitrate)
        set(listOf("Quality"), quality?.let { if (it % 1f == 0f) it.toInt() else it })
        set(listOf("H264", "GovLength"), gov)
        call(
            media(),
            "<trt:SetVideoEncoderConfiguration>${Xml.serialize(cfg, "trt:Configuration")}" +
                "<trt:ForcePersistence>true</trt:ForcePersistence></trt:SetVideoEncoderConfiguration>",
        )
    }

    // ---------------- Imaging service ----------------

    fun getImaging(videoSourceToken: String) = OnvifParsers.imagingSettings(
        call(imaging(), "<timg:GetImagingSettings><timg:VideoSourceToken>${e(videoSourceToken)}</timg:VideoSourceToken></timg:GetImagingSettings>"),
    )

    fun getImagingOptions(videoSourceToken: String) = OnvifParsers.imagingOptions(
        call(imaging(), "<timg:GetOptions><timg:VideoSourceToken>${e(videoSourceToken)}</timg:VideoSourceToken></timg:GetOptions>"),
    )

    fun setImaging(videoSourceToken: String, s: ImagingSettings) {
        val sb = StringBuilder()
        // Schema order matters: BacklightCompensation, Brightness, ColorSaturation, Contrast, Exposure, Focus, IrCutFilter, Sharpness
        s.brightness?.let { sb.append("<tt:Brightness>$it</tt:Brightness>") }
        s.saturation?.let { sb.append("<tt:ColorSaturation>$it</tt:ColorSaturation>") }
        s.contrast?.let { sb.append("<tt:Contrast>$it</tt:Contrast>") }
        s.irCut?.let { sb.append("<tt:IrCutFilter>${e(it)}</tt:IrCutFilter>") }
        s.sharpness?.let { sb.append("<tt:Sharpness>$it</tt:Sharpness>") }
        call(
            imaging(),
            "<timg:SetImagingSettings><timg:VideoSourceToken>${e(videoSourceToken)}</timg:VideoSourceToken>" +
                "<timg:ImagingSettings>$sb</timg:ImagingSettings><timg:ForcePersistence>true</timg:ForcePersistence></timg:SetImagingSettings>",
        )
    }

    // ---------------- PTZ ----------------

    fun ptzMove(profileToken: String, pan: Float, tilt: Float, zoom: Float) {
        call(
            ptz(),
            "<tptz:ContinuousMove><tptz:ProfileToken>${e(profileToken)}</tptz:ProfileToken><tptz:Velocity>" +
                "<tt:PanTilt x=\"$pan\" y=\"$tilt\"/><tt:Zoom x=\"$zoom\"/></tptz:Velocity></tptz:ContinuousMove>",
        )
    }

    fun ptzStop(profileToken: String) {
        call(
            ptz(),
            "<tptz:Stop><tptz:ProfileToken>${e(profileToken)}</tptz:ProfileToken>" +
                "<tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>true</tptz:Zoom></tptz:Stop>",
        )
    }

    companion object {
        /** Diagnostic sink (set to logcat by the app). Never receives passwords. */
        @Volatile var log: (String) -> Unit = {}
    }
}
