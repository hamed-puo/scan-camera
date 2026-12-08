package com.scancamera.app.onvif

data class DeviceInfo(
    val manufacturer: String?, val model: String?, val firmware: String?,
    val serial: String?, val hardwareId: String?,
)

data class DateTimeInfo(
    val type: String?, val daylightSavings: Boolean, val timeZone: String?,
    /** Device UTC time in epoch millis, if reported. */
    val utcMillis: Long?,
)

data class ServiceUrls(
    val device: String, val media: String?, val imaging: String?, val ptz: String?, val events: String?,
)

data class NetInterface(
    val token: String, val name: String?, val mac: String?, val enabled: Boolean,
    val dhcp: Boolean, val address: String?, val prefix: Int?, val mtu: Int?,
)

data class DnsInfo(val fromDhcp: Boolean, val servers: List<String>)
data class NtpInfo(val fromDhcp: Boolean, val servers: List<String>)
data class HostnameInfo(val fromDhcp: Boolean, val name: String?)
data class NetProtocol(val name: String, val enabled: Boolean, val ports: List<Int>)
data class OnvifUser(val name: String, val level: String)

data class MediaProfile(
    val token: String,
    val name: String,
    val videoSourceToken: String?,
    val encoderToken: String?,
    val encoding: String?,
    val width: Int?, val height: Int?,
    val fps: Int?, val bitrate: Int?, val quality: Float?, val govLength: Int?,
    val hasPtz: Boolean,
) {
    val summary: String
        get() = listOfNotNull(
            encoding,
            if (width != null && height != null) "${width}x$height" else null,
            fps?.let { "$it fps" },
            bitrate?.let { "$it kbps" },
        ).joinToString(" · ")
}

data class IntRange2(val min: Int, val max: Int)
data class FloatRange2(val min: Float, val max: Float)

data class EncoderOptions(
    val resolutions: List<Pair<Int, Int>>,
    val fps: IntRange2?, val quality: FloatRange2?, val gov: IntRange2?, val bitrate: IntRange2?,
)

data class ImagingSettings(
    val brightness: Float?, val saturation: Float?, val contrast: Float?, val sharpness: Float?,
    val irCut: String?,
)

data class ImagingOptions(
    val brightness: FloatRange2?, val saturation: FloatRange2?, val contrast: FloatRange2?, val sharpness: FloatRange2?,
    val irCutModes: List<String>,
)

/** Result of a WS-Discovery ProbeMatch. */
data class ProbeMatch(
    val endpoint: String?,
    val types: List<String>,
    val scopes: List<String>,
    val xaddrs: List<String>,
    val sourceIp: String?,
) {
    private fun scope(kind: String): String? = scopes.firstOrNull { it.contains("onvif.org/$kind/", true) }
        ?.substringAfter("/$kind/")?.let { decode(it) }

    val name get() = scope("name")
    val hardware get() = scope("hardware")
    val location get() = scope("location")
    val manufacturer get() = scope("mfr") ?: scope("manufacturer")

    private fun decode(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
}
