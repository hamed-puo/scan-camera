package com.scancamera.app

import com.scancamera.app.data.CredentialStore
import com.scancamera.app.net.BrandGuess
import com.scancamera.app.net.ClientId
import com.scancamera.app.net.ClientInfo
import com.scancamera.app.net.DeviceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class ClientIdTest {
    @Test
    fun nbstatQueryEncodesStarName() {
        val q = ClientId.nbstatQuery(0x1234)
        assertEquals(50, q.size)
        assertEquals(0x20, q[12].toInt())
        assertEquals("CKAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", String(q, 13, 32))
        assertEquals(0x21, q[47].toInt()) // NBSTAT
    }

    private fun nbName(n: String, suffix: Int, group: Boolean) =
        n.padEnd(15, ' ').toByteArray() + byteArrayOf(suffix.toByte(), (if (group) 0x84 else 0x04).toByte(), 0)

    @Test
    fun parsesNbstatReply() {
        val o = ByteArrayOutputStream()
        o.write(ByteArray(12)); o.write(ByteArray(34)); o.write(byteArrayOf(0, 0x21, 0, 1)); o.write(ByteArray(4)); o.write(byteArrayOf(0, 65))
        o.write(3)
        o.write(nbName("OFFICE-PC", 0x00, false)); o.write(nbName("WORKGROUP", 0x00, true)); o.write(nbName("OFFICE-PC", 0x20, false))
        o.write(byteArrayOf(0x00, 0x1a, 0x2b, 0x3c, 0x4d, 0x5e))
        val c = ClientId.parseNbstat(o.toByteArray())!!
        assertEquals("OFFICE-PC", c.netbiosName)
        assertEquals("WORKGROUP", c.workgroup)
        assertEquals("00:1a:2b:3c:4d:5e", c.mac)
    }

    @Test
    fun parsesMdnsPtrWithCompression() {
        val q = ClientId.mdnsReverseQuery("192.168.1.20")
        // Reply: header with 1 question + 1 answer; question copied from query; answer name = pointer to 12.
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0))
        o.write(q, 12, q.size - 12)
        val target = byteArrayOf(13) + "Hameds-iPhone".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)
        o.write(byteArrayOf(0xc0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 120, 0, target.size.toByte()))
        o.write(target)
        assertEquals("Hameds-iPhone.local", ClientId.parseMdnsPtr(o.toByteArray()))
        assertNull(ClientId.parseMdnsPtr(q))
    }

    @Test
    fun parsesSsdpAndUpnp() {
        val h = ClientId.parseSsdp("HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.30:49152/desc.xml\r\nSERVER: Linux UPnP/1.0 Samsung\r\n\r\n")
        assertEquals("http://192.168.1.30:49152/desc.xml", h["location"])
        val c = ClientId.parseUpnpXml(
            "<root><device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>" +
                "<friendlyName>[TV] Living Room</friendlyName><manufacturer>Samsung Electronics</manufacturer>" +
                "<modelName>UE55</modelName></device></root>", h["server"],
        )
        assertEquals("[TV] Living Room", c.upnpName)
        assertEquals("MediaRenderer", c.upnpType)
        assertEquals(DeviceKind.MEDIA, BrandGuess.kindFromNames(c, "[TV] Living Room"))
    }

    @Test
    fun kindsFromNames() {
        assertEquals(DeviceKind.PHONE, BrandGuess.kindFromNames(null, "Galaxy-A52"))
        assertEquals(DeviceKind.PHONE, BrandGuess.kindFromNames(ClientInfo(mdnsName = "Hameds-iPhone.local"), "Hameds-iPhone.local"))
        assertEquals(DeviceKind.COMPUTER, BrandGuess.kindFromNames(ClientInfo(netbiosName = "ACCOUNTING"), "ACCOUNTING"))
        assertEquals(DeviceKind.PRINTER, BrandGuess.kindFromNames(null, "HP LaserJet M404"))
        assertNull(BrandGuess.kindFromNames(null, "esp-1a2b"))
    }

    @Test
    fun loginsAreKeyedByNetwork() {
        assertEquals(listOf("ap:aa:bb:cc:dd:ee:ff", "net:Office|192.168.1.1", "gw:192.168.1.1/24|"),
            CredentialStore.keysFor("AA:BB:CC:DD:EE:FF", "Office", "192.168.1.1", 24))
        // Location off: no SSID/BSSID, still saved by gateway (+ router IPv6 link-local).
        assertEquals(listOf("gw:192.168.1.1/24|fe80::723a:cbff:fe0a:e77a"),
            CredentialStore.keysFor(null, null, "192.168.1.1", 24, "FE80::723A:CBFF:FE0A:E77A"))
        assertEquals(emptyList<String>(), CredentialStore.keysFor(null, null, null))
        // No Location permission: the modem's own UPnP UUID separates two "192.168.1.1" sites.
        assertEquals(listOf("rt:upnp:1234-abcd", "gw:192.168.1.1/24|"),
            CredentialStore.keysFor(null, null, "192.168.1.1", 24, null, "upnp:1234-abcd"))
    }
}
