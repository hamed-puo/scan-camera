package com.scancamera.app.onvif

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

object Ns {
    const val SOAP = "http://www.w3.org/2003/05/soap-envelope"
    const val TDS = "http://www.onvif.org/ver10/device/wsdl"
    const val TRT = "http://www.onvif.org/ver10/media/wsdl"
    const val TT = "http://www.onvif.org/ver10/schema"
    const val TIMG = "http://www.onvif.org/ver20/imaging/wsdl"
    const val TPTZ = "http://www.onvif.org/ver20/ptz/wsdl"
    const val WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd"
    const val WSU = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd"
    const val PW_DIGEST = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest"
    const val B64 = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary"
}

/** WS-Security UsernameToken material. [created] must be in device time (UTC). */
class WsAuth(val user: String, val password: String, val created: String, val nonce: ByteArray) {
    companion object {
        private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
        private val rnd = SecureRandom()

        fun create(user: String, password: String, deviceTimeOffsetMs: Long): WsAuth {
            val nonce = ByteArray(16).also(rnd::nextBytes)
            val created = fmt.format(Instant.ofEpochMilli(System.currentTimeMillis() + deviceTimeOffsetMs))
            return WsAuth(user, password, created, nonce)
        }
    }
}

class OnvifFault(val code: String?, val reason: String) : Exception(reason) {
    val isAuth: Boolean
        get() = listOf(code, reason).any {
            it != null && (it.contains("NotAuthorized", true) || it.contains("FailedAuthentication", true) ||
                it.contains("not authorized", true) || it.contains("Unauthorized", true) ||
                it.contains("authority", true) || it.contains("authenticat", true))
        }
}

object Soap {

    /** Base64(SHA1(nonce + created + password)) as required by WS-UsernameToken. */
    fun passwordDigest(nonce: ByteArray, created: String, password: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update(nonce)
        md.update(created.toByteArray(Charsets.UTF_8))
        md.update(password.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(md.digest())
    }

    fun envelope(body: String, auth: WsAuth?): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<s:Envelope xmlns:s="${Ns.SOAP}" xmlns:tds="${Ns.TDS}" xmlns:trt="${Ns.TRT}" """)
        append("""xmlns:tt="${Ns.TT}" xmlns:timg="${Ns.TIMG}" xmlns:tptz="${Ns.TPTZ}">""")
        if (auth != null) {
            val digest = passwordDigest(auth.nonce, auth.created, auth.password)
            val nonce = Base64.getEncoder().encodeToString(auth.nonce)
            append("<s:Header>")
            append("""<wsse:Security s:mustUnderstand="1" xmlns:wsse="${Ns.WSSE}" xmlns:wsu="${Ns.WSU}">""")
            append("<wsse:UsernameToken>")
            append("<wsse:Username>").append(Xml.esc(auth.user)).append("</wsse:Username>")
            append("""<wsse:Password Type="${Ns.PW_DIGEST}">$digest</wsse:Password>""")
            append("""<wsse:Nonce EncodingType="${Ns.B64}">$nonce</wsse:Nonce>""")
            append("<wsu:Created>").append(auth.created).append("</wsu:Created>")
            append("</wsse:UsernameToken></wsse:Security></s:Header>")
        }
        append("<s:Body>").append(body).append("</s:Body></s:Envelope>")
    }

    /** Returns the SOAP Body, or throws [OnvifFault]. */
    fun parseResponse(xml: String): XNode {
        val root = Xml.parse(xml)
        val body = root.find("Body") ?: throw OnvifFault(null, "Response has no SOAP Body")
        body.child("Fault")?.let { throw faultOf(it) }
        return body
    }

    fun faultOf(f: XNode): OnvifFault {
        // SOAP 1.2: Code/Value + Code/Subcode/Value ; Reason/Text. SOAP 1.1: faultcode/faultstring.
        val codes = f.findAll("Value").map { it.text }.filter { it.isNotEmpty() }
        val code = codes.lastOrNull() ?: f.textAt("faultcode")
        val reason = f.path("Reason", "Text")?.text?.takeIf { it.isNotEmpty() }
            ?: f.textAt("faultstring") ?: f.find("Text")?.text ?: code ?: "SOAP fault"
        return OnvifFault(code, if (code != null && !reason.contains(code.substringAfter(':'))) "$reason ($code)" else reason)
    }
}
