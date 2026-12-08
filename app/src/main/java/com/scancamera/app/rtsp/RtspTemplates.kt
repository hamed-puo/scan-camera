package com.scancamera.app.rtsp

import java.net.URI
import java.net.URLEncoder

/** Known RTSP paths per brand, for cameras without (or with disabled) ONVIF. */
data class RtspTemplate(val brand: String, val label: String, val path: String, val port: Int = 554)

object RtspTemplates {

    val ALL = listOf(
        RtspTemplate("Hikvision", "Main stream", "/Streaming/Channels/101"),
        RtspTemplate("Hikvision", "Sub stream", "/Streaming/Channels/102"),
        RtspTemplate("Hikvision", "Old firmware", "/h264/ch1/main/av_stream"),
        RtspTemplate("Dahua", "Main stream", "/cam/realmonitor?channel=1&subtype=0"),
        RtspTemplate("Dahua", "Sub stream", "/cam/realmonitor?channel=1&subtype=1"),
        RtspTemplate("Uniview", "Main stream", "/unicast/c1/s0/live"),
        RtspTemplate("Uniview", "Sub stream", "/unicast/c1/s1/live"),
        RtspTemplate("Axis", "Default", "/axis-media/media.amp"),
        RtspTemplate("Hanwha / Samsung", "Profile 2", "/profile2/media.smp"),
        RtspTemplate("Reolink", "Main stream", "/h264Preview_01_main"),
        RtspTemplate("Reolink", "Sub stream", "/h264Preview_01_sub"),
        RtspTemplate("TP-Link", "Stream 1 (HD)", "/stream1"),
        RtspTemplate("TP-Link", "Stream 2 (SD)", "/stream2"),
        RtspTemplate("Foscam", "Main stream", "/videoMain", 88),
        RtspTemplate("Foscam", "Sub stream", "/videoSub", 88),
        RtspTemplate("XMEye / Xiongmai", "Main stream", "/user={user}&password={pass}&channel=1&stream=0.sdp"),
        RtspTemplate("XMEye / Xiongmai", "Sub stream", "/user={user}&password={pass}&channel=1&stream=1.sdp"),
        RtspTemplate("Tiandy", "Main stream", "/1/1"),
        RtspTemplate("Vivotek", "Live 1", "/live1s1.sdp"),
        RtspTemplate("Bosch", "Stream 1", "/rtsp_tunnel"),
        RtspTemplate("Milesight", "Main stream", "/main"),
        RtspTemplate("Ezviz", "Main stream", "/h264/ch1/main/av_stream"),
        RtspTemplate("Generic", "/live", "/live"),
        RtspTemplate("Generic", "/stream1", "/stream1"),
        RtspTemplate("Generic", "/11", "/11"),
        RtspTemplate("Generic", "/ch0_0.h264", "/ch0_0.h264"),
        RtspTemplate("Generic", "/onvif1", "/onvif1"),
    )

    /** Templates ordered so the detected brand comes first. */
    fun forBrand(brand: String?): List<RtspTemplate> {
        val b = brand?.lowercase().orEmpty()
        val key = when {
            b.contains("amcrest") || b.contains("imou") || b.contains("dahua") -> "dahua"
            b.contains("ezviz") -> "ezviz"
            b.contains("annke") || b.contains("hikvision") -> "hikvision"
            else -> b.substringBefore(" (")
        }
        return ALL.sortedBy { if (key.isNotEmpty() && it.brand.lowercase().startsWith(key.substringBefore(" "))) 0 else 1 }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun build(host: String, t: RtspTemplate, user: String, pass: String, port: Int = t.port): String {
        val path = t.path.replace("{user}", enc(user)).replace("{pass}", enc(pass))
        return withCredentials("rtsp://$host:$port$path", user, pass)
    }

    /** Insert (percent-encoded) credentials into an rtsp:// URL, replacing any existing ones. */
    fun withCredentials(url: String, user: String, pass: String): String {
        if (user.isEmpty()) return url
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val rest = url.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) rest.length else it }
        val hostPort = rest.substring(0, authorityEnd).substringAfterLast('@')
        return url.substring(0, schemeEnd + 3) + enc(user) + ":" + enc(pass) + "@" + hostPort + rest.substring(authorityEnd)
    }

    /** Same URL with the password masked, for display. */
    /** Hides passwords both in the userinfo and in path/query forms such as XMEye's `password=…`. */
    fun masked(url: String): String = Regex("(rtsp://[^:/@]+:)[^@/]*@").replace(url) { it.groupValues[1] + "••••@" }
        .replace(Regex("((?:password|passwd|pwd|pass)=)[^&_?/]*", RegexOption.IGNORE_CASE)) { it.groupValues[1] + "••••" }

    fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()
}
