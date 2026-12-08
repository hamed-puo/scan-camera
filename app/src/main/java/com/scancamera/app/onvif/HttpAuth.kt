package com.scancamera.app.onvif

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** A parsed `WWW-Authenticate` challenge. */
data class AuthChallenge(val scheme: String, val params: Map<String, String>) {
    val isDigest get() = scheme.equals("Digest", true)
    val isBasic get() = scheme.equals("Basic", true)
}

object HttpAuth {

    /** Parse one or more WWW-Authenticate header values. Prefers Digest over Basic. */
    fun parseChallenges(headers: List<String>): List<AuthChallenge> =
        headers.mapNotNull { parseChallenge(it) }.sortedBy { if (it.isDigest) 0 else 1 }

    fun parseChallenge(header: String): AuthChallenge? {
        val h = header.trim()
        val sp = h.indexOf(' ')
        if (sp <= 0) return if (h.isNotEmpty()) AuthChallenge(h, emptyMap()) else null
        val scheme = h.substring(0, sp)
        val params = LinkedHashMap<String, String>()
        var i = sp + 1
        while (i < h.length) {
            while (i < h.length && (h[i] == ' ' || h[i] == ',')) i++
            val eq = h.indexOf('=', i)
            if (eq < 0) break
            val key = h.substring(i, eq).trim().lowercase()
            i = eq + 1
            val value: String
            if (i < h.length && h[i] == '"') {
                val sb = StringBuilder()
                i++
                while (i < h.length && h[i] != '"') {
                    if (h[i] == '\\' && i + 1 < h.length) i++
                    sb.append(h[i]); i++
                }
                i++ // closing quote
                value = sb.toString()
            } else {
                val end = h.indexOf(',', i).let { if (it < 0) h.length else it }
                value = h.substring(i, end).trim()
                i = end
            }
            params[key] = value
        }
        return AuthChallenge(scheme, params)
    }

    fun basic(user: String, pass: String): String =
        "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray(Charsets.UTF_8))

    private fun hash(alg: String, s: String): String {
        val name = if (alg.startsWith("SHA-256", true)) "SHA-256" else "MD5"
        return MessageDigest.getInstance(name).digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** RFC 7616 Digest response (MD5 / SHA-256, qop=auth or none). */
    fun digest(
        ch: AuthChallenge, user: String, pass: String, method: String, uri: String,
        nc: Int, cnonce: String,
    ): String {
        val realm = ch.params["realm"] ?: ""
        val nonce = ch.params["nonce"] ?: ""
        val alg = ch.params["algorithm"] ?: "MD5"
        val qop = ch.params["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        var ha1 = hash(alg, "$user:$realm:$pass")
        if (alg.endsWith("-sess", true)) ha1 = hash(alg, "$ha1:$nonce:$cnonce")
        val ha2 = hash(alg, "$method:$uri")
        val ncs = "%08x".format(nc)
        val response = if (qop != null) hash(alg, "$ha1:$nonce:$ncs:$cnonce:$qop:$ha2") else hash(alg, "$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"").append(user.replace("\"", "\\\"")).append("\", realm=\"").append(realm)
            append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri)
            append('"')
            // Mirror the challenge: some older firmwares reject an algorithm they did not announce.
            ch.params["algorithm"]?.let { append(", algorithm=").append(it) }
            append(", response=\"").append(response).append('"')
            if (qop != null) append(", qop=").append(qop).append(", nc=").append(ncs).append(", cnonce=\"").append(cnonce).append('"')
            ch.params["opaque"]?.let { append(", opaque=\"").append(it).append('"') }
        }
    }
}

class HttpResult(val code: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
    val text get() = body.toString(Charsets.UTF_8)
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
}

/**
 * HttpURLConnection wrapper that answers 401 challenges with Digest or Basic
 * auth and reuses the last Digest challenge for subsequent requests.
 */
class AuthHttpClient(
    private val user: String,
    private val pass: String,
    private val timeoutMs: Int = 8000,
) {
    private var challenge: AuthChallenge? = null
    private var nc = 0
    private val rnd = SecureRandom()

    private fun authHeader(method: String, url: URL): String? {
        val ch = challenge ?: return null
        if (user.isEmpty()) return null
        return if (ch.isDigest) {
            val uri = url.file.ifEmpty { "/" }
            val cnonce = ByteArray(8).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
            HttpAuth.digest(ch, user, pass, method, uri, ++nc, cnonce)
        } else HttpAuth.basic(user, pass)
    }

    /** True when the last request sent HTTP credentials and the device still answered 401. */
    var lastRejected = false
        private set

    /**
     * Sends credentials at most once per request with a fresh challenge: devices such as Dahua
     * lock the account after a few failures, so a rejected password is never retried. A cached
     * challenge (whose nonce may have expired) gets one retry with the new challenge.
     */
    fun request(
        url: String, method: String = "GET", body: ByteArray? = null,
        contentType: String? = null, extraHeaders: Map<String, String> = emptyMap(),
    ): HttpResult {
        val u = URL(url)
        val cached = authHeader(method, u)
        var res = once(u, method, body, contentType, extraHeaders, cached)
        var sent = cached != null
        if (res.code == 401 && user.isNotEmpty()) {
            val chs = HttpAuth.parseChallenges(res.headers.entries.filter { it.key.equals("WWW-Authenticate", true) }.flatMap { it.value })
            val ch = chs.firstOrNull()
            if (ch != null) {
                challenge = ch
                nc = 0
                if (cached == null || ch.params["stale"].equals("true", true) || ch.params["nonce"] != lastNonce) {
                    res = once(u, method, body, contentType, extraHeaders, authHeader(method, u))
                    sent = true
                }
            }
        }
        lastNonce = challenge?.params?.get("nonce")
        lastRejected = res.code == 401 && sent
        log("HTTP $method ${u.path} -> ${res.code}" + (challenge?.let { " (${it.scheme} auth)" } ?: ""))
        return res
    }

    private var lastNonce: String? = null
    var log: (String) -> Unit = {}

    private fun once(
        u: URL, method: String, body: ByteArray?, contentType: String?,
        extra: Map<String, String>, auth: String?,
    ): HttpResult {
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.requestMethod = method
            c.instanceFollowRedirects = true
            c.useCaches = false
            c.setRequestProperty("Connection", "close")
            contentType?.let { c.setRequestProperty("Content-Type", it) }
            auth?.let { c.setRequestProperty("Authorization", it) }
            extra.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = c.headerFields.filterKeys { it != null }
            return HttpResult(code, headers, bytes)
        } finally {
            c.disconnect()
        }
    }
}
