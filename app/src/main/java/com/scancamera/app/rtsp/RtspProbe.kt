package com.scancamera.app.rtsp

import com.scancamera.app.onvif.HttpAuth
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64

/** What a single RTSP DESCRIBE told us about a stream before handing it to a player. */
sealed interface RtspProbeResult {
    data class Sdp(val sdp: String) : RtspProbeResult
    /** The camera refused the username/password (one attempt only, to avoid lockouts). */
    data object Unauthorized : RtspProbeResult
    /** Could not ask (timeout, odd server…): let the player try on its own. */
    data class Failed(val reason: String) : RtspProbeResult
}

/**
 * Media3's RTSP client parses the SDP on an internal thread, and some cameras (Uniview H.265,
 * Tiandy without fmtp…) make it throw there, which kills the whole app. So the SDP is fetched
 * first and checked with the very same parser; problem streams go straight to libVLC.
 */
object RtspProbe {

    fun describe(url: String, timeoutMs: Int = 4000): RtspProbeResult = try {
        val u = URI(url)
        val host = u.host ?: return RtspProbeResult.Failed("no host")
        val port = if (u.port > 0) u.port else 554
        val info = u.rawUserInfo
        val user = info?.substringBefore(':')?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val pass = info?.takeIf { ':' in it }?.substringAfter(':')?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val clean = "${u.scheme}://$host${if (u.port > 0) ":${u.port}" else ""}${u.rawPath ?: ""}" +
            (u.rawQuery?.let { "?$it" } ?: "")
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            fun send(cseq: Int, auth: String?) {
                val req = buildString {
                    append("DESCRIBE ").append(clean).append(" RTSP/1.0\r\n")
                    append("CSeq: ").append(cseq).append("\r\n")
                    append("Accept: application/sdp\r\nUser-Agent: ScanCamera\r\n")
                    auth?.let { append("Authorization: ").append(it).append("\r\n") }
                    append("\r\n")
                }
                out.write(req.toByteArray(Charsets.UTF_8)); out.flush()
            }
            send(1, null)
            var r = readResponse(inp)
            if (r.code == 401) {
                if (user.isEmpty()) return RtspProbeResult.Unauthorized
                val ch = HttpAuth.parseChallenges(r.headers.filter { it.first == "www-authenticate" }.map { it.second })
                    .firstOrNull() ?: return RtspProbeResult.Failed("401 without challenge")
                val auth = if (ch.isDigest) {
                    val cnonce = ByteArray(8).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
                    HttpAuth.digest(ch, user, pass, "DESCRIBE", clean, 1, cnonce)
                } else HttpAuth.basic(user, pass)
                send(2, auth)
                r = readResponse(inp)
                if (r.code == 401) return RtspProbeResult.Unauthorized
            }
            if (r.code != 200) RtspProbeResult.Failed("RTSP ${r.code}") else RtspProbeResult.Sdp(r.body)
        }
    } catch (e: Exception) {
        RtspProbeResult.Failed(e.javaClass.simpleName)
    }

    private class Resp(val code: Int, val headers: List<Pair<String, String>>, val body: String)

    private fun readResponse(inp: InputStream): Resp {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = inp.read()
            if (b < 0) break
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a || head.size() > 32 * 1024) break
        }
        val lines = head.toString("UTF-8").split("\r\n")
        val code = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }
        val len = (headers.firstOrNull { it.first == "content-length" }?.second?.toIntOrNull() ?: 0).coerceIn(0, 256 * 1024)
        val body = ByteArray(len)
        var n = 0
        while (n < len) { val k = inp.read(body, n, len - n); if (k < 0) break; n += k }
        return Resp(code, headers, String(body, 0, n, Charsets.UTF_8))
    }

    // ------------------------------------------------------------ SDP check

    /**
     * Returns why Media3 would fail (or crash) on this SDP, or null if it should play.
     * [spsCheck] runs Media3's own SPS parser (codec, nal bytes with start code); it throws on bad data.
     */
    fun media3Problem(sdp: String, spsCheck: (codec: String, nal: ByteArray) -> Unit): String? {
        val sections = sdp.split(Regex("\r?\n(?=m=)"))
        for (sec in sections.drop(1)) {
            val lines = sec.lines().map { it.trim() }
            val kind = lines.first().removePrefix("m=").substringBefore(' ')
            if (kind != "video" && kind != "audio") continue
            val pt = lines.first().split(' ').getOrNull(3) ?: continue
            val enc = lines.firstOrNull { it.startsWith("a=rtpmap:$pt ") }?.substringAfter(' ')?.substringBefore('/')?.uppercase()
                ?: continue
            val fmtp = lines.firstOrNull { it.startsWith("a=fmtp:$pt ") }?.substringAfter(' ')?.let(::fmtpParams)
            when (enc) {
                "H264" -> {
                    val sets = fmtp?.get("sprop-parameter-sets") ?: return "H.264 without sprop-parameter-sets"
                    val sps = sets.split(',').firstOrNull() ?: return "H.264 without SPS"
                    runCatching { spsCheck("h264", nal(sps)) }.onFailure { return "H.264 SPS: ${it.javaClass.simpleName}" }
                }
                "H265" -> {
                    if (fmtp == null) return "H.265 without fmtp"
                    for (k in listOf("sprop-vps", "sprop-sps", "sprop-pps")) if (fmtp[k] == null) return "H.265 without $k"
                    fmtp["sprop-max-don-diff"]?.let { if (it.trim() != "0") return "H.265 sprop-max-don-diff" }
                    runCatching { spsCheck("h265", nal(fmtp.getValue("sprop-sps"))) }
                        .onFailure { return "H.265 SPS: ${it.javaClass.simpleName}" }
                }
                "MP4A-LATM" -> if (fmtp == null) return "AAC-LATM without fmtp"
            }
        }
        return null
    }

    private fun fmtpParams(s: String): Map<String, String> = s.split(';').mapNotNull { p ->
        val i = p.indexOf('='); if (i <= 0) null else p.substring(0, i).trim().lowercase() to p.substring(i + 1).trim()
    }.toMap()

    /** Same layout Media3 builds: 00 00 00 01 + decoded NAL unit. */
    private fun nal(b64: String): ByteArray {
        val raw = Base64.getMimeDecoder().decode(b64.trim())
        return byteArrayOf(0, 0, 0, 1) + raw
    }
}
