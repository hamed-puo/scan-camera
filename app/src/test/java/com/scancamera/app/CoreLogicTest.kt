package com.scancamera.app

import com.scancamera.app.net.Banner
import com.scancamera.app.net.BrandGuess
import com.scancamera.app.net.DeviceKind
import com.scancamera.app.net.Ipv4
import com.scancamera.app.net.LanDevice
import com.scancamera.app.onvif.HttpAuth
import com.scancamera.app.onvif.OnvifFault
import com.scancamera.app.onvif.OnvifParsers
import com.scancamera.app.onvif.Soap
import com.scancamera.app.onvif.WsAuth
import com.scancamera.app.onvif.WsDiscovery
import com.scancamera.app.onvif.Xml
import com.scancamera.app.rtsp.RtspTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Ipv4Test {
    @Test fun subnet24() {
        val h = Ipv4.hostsToScan("192.168.1.37", 24)
        assertEquals(254, h.size)
        assertEquals("192.168.1.1", h.first())
        assertEquals("192.168.1.254", h.last())
    }

    @Test fun bigSubnetIsClamped() {
        val h = Ipv4.hostsToScan("10.0.77.5", 16)
        assertEquals(1022, h.size)
        assertEquals("10.0.76.1", h.first())
        assertEquals("10.0.79.254", h.last())
    }

    @Test fun maskAndNetwork() {
        assertEquals("255.255.255.0", Ipv4.prefixToMask(24))
        assertEquals("255.255.252.0", Ipv4.prefixToMask(22))
        assertEquals("172.16.4.0", Ipv4.networkAddress("172.16.5.9", 22))
        assertTrue(Ipv4.sameSubnet("192.168.1.2", "192.168.1.250", 24))
        assertFalse(Ipv4.sameSubnet("192.168.1.2", "192.168.2.2", 24))
    }
}

class AuthTest {
    @Test fun wsSecurityDigest() {
        val d = Soap.passwordDigest(ByteArray(16) { it.toByte() }, "2024-01-01T00:00:00Z", "pass")
        assertEquals("UCgrMZorxDhtb8oAEuRWM2IVeFo=", d)
    }

    @Test fun envelopeEscapesUser() {
        val env = Soap.envelope("<tds:GetDeviceInformation/>", WsAuth("a<b", "p", "2024-01-01T00:00:00Z", ByteArray(16)))
        assertTrue(env.contains("<wsse:Username>a&lt;b</wsse:Username>"))
        Xml.parse(env) // must be well-formed
    }

    /** RFC 2617 section 3.5 example. */
    @Test fun httpDigestRfc2617() {
        val ch = HttpAuth.parseChallenge(
            """Digest realm="testrealm@host.com", qop="auth,auth-int", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41"""",
        )!!
        assertTrue(ch.isDigest)
        assertEquals("testrealm@host.com", ch.params["realm"])
        val h = HttpAuth.digest(ch, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", 1, "0a4f113b")
        assertTrue(h, h.contains("""response="6629fae49393a05397450978507c4ef1""""))
        assertTrue(h.contains("nc=00000001"))
        assertTrue(h.contains("""opaque="5ccc069c403ebaf9f0171e9517f40e41""""))
    }

    @Test fun prefersDigestOverBasic() {
        val chs = HttpAuth.parseChallenges(listOf("Basic realm=\"x\"", "Digest realm=\"y\", nonce=\"n\""))
        assertTrue(chs.first().isDigest)
    }
}

class OnvifParseTest {
    private val probeMatch = """<?xml version="1.0" encoding="UTF-8"?>
<env:Envelope xmlns:env="http://www.w3.org/2003/05/soap-envelope" xmlns:wsadis="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<env:Header><wsadis:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/ProbeMatches</wsadis:Action></env:Header>
<env:Body><d:ProbeMatches><d:ProbeMatch>
<wsadis:EndpointReference><wsadis:Address>urn:uuid:3fa1fe68-b915-4053-a3e1-c0563ba7cd2b</wsadis:Address></wsadis:EndpointReference>
<d:Types>dn:NetworkVideoTransmitter tds:Device</d:Types>
<d:Scopes>onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/Profile/Streaming onvif://www.onvif.org/hardware/DS-2CD2143G2-I onvif://www.onvif.org/name/HIKVISION%20DS-2CD2143G2-I onvif://www.onvif.org/location/city/hangzhou</d:Scopes>
<d:XAddrs>http://169.254.10.20/onvif/device_service http://192.168.1.64/onvif/device_service</d:XAddrs>
<d:MetadataVersion>10</d:MetadataVersion>
</d:ProbeMatch></d:ProbeMatches></env:Body></env:Envelope>"""

    @Test fun probeMatches() {
        val m = OnvifParsers.probeMatches(probeMatch, "192.168.1.64").single()
        assertEquals("DS-2CD2143G2-I", m.hardware)
        assertEquals("HIKVISION DS-2CD2143G2-I", m.name)
        assertEquals("city/hangzhou", m.location)
        assertEquals("http://192.168.1.64/onvif/device_service", WsDiscovery.bestXAddr(m))
        assertEquals("Hikvision", BrandGuess.brand(listOf(m), emptyList(), null, setOf(80, 554), null))
        assertEquals(DeviceKind.CAMERA, BrandGuess.kind(false, false, listOf(m), emptyList(), null, setOf(80), "Hikvision"))
    }

    @Test fun probeXmlIsWellFormed() {
        Xml.parse(WsDiscovery.probeXml("dn:NetworkVideoTransmitter"))
        Xml.parse(WsDiscovery.probeXml(null))
    }

    @Test fun soap12FaultNotAuthorized() {
        val xml = """<?xml version="1.0"?><SOAP-ENV:Envelope xmlns:SOAP-ENV="http://www.w3.org/2003/05/soap-envelope" xmlns:ter="http://www.onvif.org/ver10/error"><SOAP-ENV:Body><SOAP-ENV:Fault>
<SOAP-ENV:Code><SOAP-ENV:Value>SOAP-ENV:Sender</SOAP-ENV:Value><SOAP-ENV:Subcode><SOAP-ENV:Value>ter:NotAuthorized</SOAP-ENV:Value></SOAP-ENV:Subcode></SOAP-ENV:Code>
<SOAP-ENV:Reason><SOAP-ENV:Text xml:lang="en">Sender not Authorized</SOAP-ENV:Text></SOAP-ENV:Reason></SOAP-ENV:Fault></SOAP-ENV:Body></SOAP-ENV:Envelope>"""
        try {
            Soap.parseResponse(xml); fail()
        } catch (f: OnvifFault) {
            assertEquals("ter:NotAuthorized", f.code)
            assertTrue(f.isAuth)
        }
    }

    private fun body(inner: String) = Soap.parseResponse(
        """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema"><s:Body>$inner</s:Body></s:Envelope>""",
    )

    @Test fun deviceInfoAndTime() {
        val i = OnvifParsers.deviceInfo(body("<tds:GetDeviceInformationResponse><tds:Manufacturer>Dahua</tds:Manufacturer><tds:Model>IPC-HFW2431S</tds:Model><tds:FirmwareVersion>2.800</tds:FirmwareVersion><tds:SerialNumber>ABC</tds:SerialNumber><tds:HardwareId>1.00</tds:HardwareId></tds:GetDeviceInformationResponse>"))
        assertEquals("Dahua", i.manufacturer); assertEquals("IPC-HFW2431S", i.model)
        val t = OnvifParsers.dateTime(body("<tds:GetSystemDateAndTimeResponse><tds:SystemDateAndTime><tt:DateTimeType>NTP</tt:DateTimeType><tt:DaylightSavings>false</tt:DaylightSavings><tt:TimeZone><tt:TZ>CST-8</tt:TZ></tt:TimeZone><tt:UTCDateTime><tt:Time><tt:Hour>1</tt:Hour><tt:Minute>2</tt:Minute><tt:Second>3</tt:Second></tt:Time><tt:Date><tt:Year>2024</tt:Year><tt:Month>1</tt:Month><tt:Day>1</tt:Day></tt:Date></tt:UTCDateTime></tds:SystemDateAndTime></tds:GetSystemDateAndTimeResponse>"))
        assertEquals(1704070923000L, t.utcMillis); assertEquals("CST-8", t.timeZone)
    }

    @Test fun profilesAndCaps() {
        val ps = OnvifParsers.profiles(body("""<trt:GetProfilesResponse><trt:Profiles token="Profile_1" fixed="true"><tt:Name>mainStream</tt:Name>
<tt:VideoSourceConfiguration token="VSC1"><tt:Name>v</tt:Name><tt:SourceToken>VideoSource_1</tt:SourceToken></tt:VideoSourceConfiguration>
<tt:VideoEncoderConfiguration token="VEC1"><tt:Name>e</tt:Name><tt:Encoding>H264</tt:Encoding><tt:Resolution><tt:Width>2560</tt:Width><tt:Height>1440</tt:Height></tt:Resolution><tt:Quality>4.000000</tt:Quality>
<tt:RateControl><tt:FrameRateLimit>25</tt:FrameRateLimit><tt:EncodingInterval>1</tt:EncodingInterval><tt:BitrateLimit>4096</tt:BitrateLimit></tt:RateControl><tt:H264><tt:GovLength>50</tt:GovLength><tt:H264Profile>Main</tt:H264Profile></tt:H264></tt:VideoEncoderConfiguration>
<tt:PTZConfiguration token="PTZ1"/></trt:Profiles></trt:GetProfilesResponse>"""))
        val p = ps.single()
        assertEquals("Profile_1", p.token); assertEquals("VideoSource_1", p.videoSourceToken)
        assertEquals(2560, p.width); assertEquals(25, p.fps); assertEquals(4096, p.bitrate); assertEquals(50, p.govLength)
        assertTrue(p.hasPtz)
        val caps = OnvifParsers.capabilities(body("<tds:GetCapabilitiesResponse><tds:Capabilities><tt:Device><tt:XAddr>http://x/onvif/device_service</tt:XAddr></tt:Device><tt:Media><tt:XAddr>http://10.0.0.9/onvif/Media</tt:XAddr></tt:Media><tt:Imaging><tt:XAddr>http://10.0.0.9/onvif/Imaging</tt:XAddr></tt:Imaging></tds:Capabilities></tds:GetCapabilitiesResponse>"), "http://d")
        assertEquals("http://10.0.0.9/onvif/Media", caps.media); assertNull(caps.ptz)
    }

    @Test fun encoderConfigRoundTrip() {
        val b = body("""<trt:GetVideoEncoderConfigurationResponse><trt:Configuration token="VEC1"><tt:Name>e</tt:Name><tt:UseCount>1</tt:UseCount><tt:Encoding>H264</tt:Encoding><tt:Resolution><tt:Width>1920</tt:Width><tt:Height>1080</tt:Height></tt:Resolution><tt:Quality>4</tt:Quality><tt:RateControl><tt:FrameRateLimit>25</tt:FrameRateLimit><tt:EncodingInterval>1</tt:EncodingInterval><tt:BitrateLimit>4096</tt:BitrateLimit></tt:RateControl><tt:SessionTimeout>PT60S</tt:SessionTimeout></trt:Configuration></trt:GetVideoEncoderConfigurationResponse>""")
        var cfg = b.find("Configuration")!!
        cfg = Xml.withText(cfg, listOf("Resolution", "Width"), "1280")
        cfg = Xml.withText(cfg, listOf("RateControl", "BitrateLimit"), "2048")
        val out = Xml.serialize(cfg, "trt:Configuration")
        // Re-embed in an envelope declaring trt and parse back.
        val env = Soap.envelope("<trt:SetVideoEncoderConfiguration>$out<trt:ForcePersistence>true</trt:ForcePersistence></trt:SetVideoEncoderConfiguration>", null)
        val back = Xml.parse(env).find("Configuration")!!
        assertEquals("VEC1", back.attr("token"))
        assertEquals("1280", back.textAt("Resolution", "Width"))
        assertEquals("1080", back.textAt("Resolution", "Height"))
        assertEquals("2048", back.textAt("RateControl", "BitrateLimit"))
        assertEquals("PT60S", back.textAt("SessionTimeout"))
        assertEquals("http://www.onvif.org/ver10/schema", back.child("Resolution")!!.ns)
    }
}

class RtspAndBannerTest {
    @Test fun credentialsAreEncoded() {
        val u = RtspTemplates.withCredentials("rtsp://192.168.1.64:554/Streaming/Channels/101", "admin", "p@ss:w/rd")
        assertEquals("rtsp://admin:p%40ss%3Aw%2Frd@192.168.1.64:554/Streaming/Channels/101", u)
        // Existing credentials are replaced.
        assertEquals("rtsp://a:b@h/x", RtspTemplates.withCredentials("rtsp://old:old@h/x", "a", "b"))
        assertEquals("rtsp://admin:••••@h/x", RtspTemplates.masked("rtsp://admin:secret@h/x"))
        assertEquals(
            "rtsp://h:554/user=admin_password=••••_channel=1&stream=0.sdp?pwd=••••",
            RtspTemplates.masked("rtsp://h:554/user=admin_password=s3cret_channel=1&stream=0.sdp?pwd=x"),
        )
    }

    @Test fun brandTemplatesFirst() {
        assertEquals("Dahua", RtspTemplates.forBrand("Amcrest").first().brand)
        assertEquals("Hikvision", RtspTemplates.forBrand("Hikvision (or OEM)").first().brand)
        val x = RtspTemplates.build("10.0.0.5", RtspTemplates.ALL.first { it.brand.startsWith("XMEye") }, "admin", "")
        assertEquals("rtsp://admin:@10.0.0.5:554/user=admin&password=&channel=1&stream=0.sdp", x)
    }

    @Test fun httpBanner() {
        val b = Banner.parseHttp(80, "HTTP/1.1 401 Unauthorized\r\nServer: App-webs/\r\nWWW-Authenticate: Digest realm=\"IP Camera(C1234)\", nonce=\"x\"\r\n\r\n<html><title> Login </title></html>")!!
        assertEquals(401, b.status); assertEquals("App-webs/", b.server); assertEquals("IP Camera(C1234)", b.realm); assertEquals("Login", b.title)
        assertEquals("Hikvision", BrandGuess.brand(emptyList(), listOf(b), null, setOf(80), null))
    }

    @Test fun portSignatures() {
        assertEquals("Dahua (or OEM)", BrandGuess.brand(emptyList(), emptyList(), null, setOf(80, 554, 37777), null))
        assertEquals(DeviceKind.CAMERA, BrandGuess.kind(false, false, emptyList(), emptyList(), null, setOf(34567), null))
        assertEquals(DeviceKind.COMPUTER, BrandGuess.kind(false, false, emptyList(), emptyList(), null, setOf(445), null))
        assertEquals(DeviceKind.ROUTER, BrandGuess.kind(false, true, emptyList(), emptyList(), null, setOf(80, 53), null))
        // A TP-Link router shouldn't become a camera just from its brand.
        assertEquals(DeviceKind.UNKNOWN, BrandGuess.kind(false, false, emptyList(), emptyList(), null, setOf(80), "TP-Link"))
    }

    @Test
    fun digestMatchesRfc2617Example() {
        val ch = HttpAuth.parseChallenge(
            "Digest realm=\"testrealm@host.com\", qop=\"auth,auth-int\", nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\", opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"",
        )!!
        val h = HttpAuth.digest(ch, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", 1, "0a4f113b")
        assertTrue(h, h.contains("response=\"6629fae49393a05397450978507c4ef1\""))
        assertTrue(h, h.contains("qop=auth, nc=00000001"))
        assertTrue(h, !h.contains("algorithm="))
    }

    @Test
    fun broadcastAddress() {
        assertEquals("192.168.1.255", Ipv4.broadcastAddress("192.168.1.7", 24))
        assertEquals("10.0.3.255", Ipv4.broadcastAddress("10.0.1.9", 22))
    }

    @Test
    fun rescanMergeKeepsEarlierFacts() {
        val old = LanDevice("192.168.1.108", openPorts = setOf(554, 37777)).reclassify()
        val partial = LanDevice("192.168.1.108", openPorts = setOf(80)).reclassify()
        val m = partial.mergedWith(old)
        assertEquals(setOf(80, 554, 37777), m.openPorts)
        assertEquals("Dahua (or OEM)", m.brand)
        assertTrue(m.isCameraLike)
    }
}
