package com.scancamera.app

import com.scancamera.app.net.ClientId
import com.scancamera.app.net.NatVerdict
import com.scancamera.app.net.WanInfoReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class NamesWanTest {
    private fun name(out: ByteArrayOutputStream, n: String) {
        n.split('.').forEach { out.write(it.toByteArray().size); out.write(it.toByteArray()) }; out.write(0)
    }
    private fun u16(out: ByteArrayOutputStream, v: Int) { out.write(v shr 8); out.write(v and 0xff) }

    @Test fun routerPtrReplyGivesDhcpName() {
        val q = ClientId.dnsPtrQuery("192.168.1.68", 7)
        val out = ByteArrayOutputStream()
        out.write(q, 0, 2); out.write(0x81); out.write(0x80) // response, NOERROR
        out.write(byteArrayOf(0, 1, 0, 1, 0, 0, 0, 0))
        out.write(q, 12, q.size - 12)
        out.write(0xc0); out.write(12) // pointer to question name
        u16(out, 12); u16(out, 1); out.write(byteArrayOf(0, 0, 0, 60))
        val rd = ByteArrayOutputStream().also { name(it, "Galaxy-A52.lan") }.toByteArray()
        u16(out, rd.size); out.write(rd)
        assertEquals("192.168.1.68" to "Galaxy-A52", ClientId.parseDnsPtr(out.toByteArray()))
    }

    @Test fun cleanHostNameDropsFillers() {
        assertNull(ClientId.cleanHostName("192-168-1-5.lan"))
        assertNull(ClientId.cleanHostName("unknown-device"))
        assertEquals("iPhone", ClientId.cleanHostName("iPhone.home"))
    }

    @Test fun bonjourReplyGivesNameModelAndService() {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 2, 0, 0, 0, 0))
        // PTR _device-info._tcp.local -> "Hamed's MacBook._device-info._tcp.local"
        name(out, "_device-info._tcp.local"); u16(out, 12); u16(out, 1); out.write(byteArrayOf(0, 0, 0, 60))
        val target = ByteArrayOutputStream().also { name(it, "Hamed MacBook._device-info._tcp.local") }.toByteArray()
        u16(out, target.size); out.write(target)
        // TXT model=MacBookPro18,3
        name(out, "Hamed MacBook._device-info._tcp.local"); u16(out, 16); u16(out, 1); out.write(byteArrayOf(0, 0, 0, 60))
        val txt = "model=MacBookPro18,3".toByteArray()
        u16(out, txt.size + 1); out.write(txt.size); out.write(txt)
        val c = ClientId.parseMdnsServices(out.toByteArray())!!
        assertEquals("Hamed MacBook", c.serviceName)
        assertEquals("MacBookPro18,3", c.model)
        assertTrue("device-info" in c.services)
        assertEquals("Hamed MacBook", c.displayName)
    }

    @Test fun natVerdicts() {
        assertEquals(NatVerdict.CGNAT, WanInfoReader.verdict("100.72.1.9", "5.6.7.8"))
        assertEquals(NatVerdict.DOUBLE_NAT, WanInfoReader.verdict("192.168.0.10", "5.6.7.8"))
        assertEquals(NatVerdict.BEHIND_NAT, WanInfoReader.verdict("37.1.2.3", "5.6.7.8"))
        assertEquals(NatVerdict.PUBLIC, WanInfoReader.verdict("5.6.7.8", "5.6.7.8"))
        assertEquals(NatVerdict.UNKNOWN, WanInfoReader.verdict(null, "5.6.7.8"))
    }
}
