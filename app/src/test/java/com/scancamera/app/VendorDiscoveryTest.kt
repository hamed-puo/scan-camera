package com.scancamera.app

import com.scancamera.app.net.DeviceKind
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.VendorDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VendorDiscoveryTest {
    @Test
    fun dhipHeader() {
        val p = VendorDiscovery.dhipProbe()
        assertEquals(" \u0000\u0000\u0000DHIP", String(p, 0, 8, Charsets.ISO_8859_1))
        val bb = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(p.size - 32, bb.getInt(16))
        assertEquals(p.size - 32, bb.getInt(24))
        assertTrue(String(p, 32, p.size - 32).contains("DHDiscover.search"))
    }

    @Test
    fun xmHeader() {
        val p = VendorDiscovery.xmProbe()
        assertEquals(20, p.size)
        assertEquals(0xff.toByte(), p[0])
        assertEquals(1530, ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN).getShort(14).toInt())
    }

    @Test
    fun parsesSadp() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><ProbeMatch><Uuid>X</Uuid><Types>inquiry</Types>
            <DeviceType>139</DeviceType><DeviceDescription>DS-2CD1023G0E-I</DeviceDescription><DeviceSN>DS-2CD1023G0E-I20200101AAWRE12345678</DeviceSN>
            <CommandPort>8000</CommandPort><HttpPort>80</HttpPort><MAC>44-19-b6-aa-bb-cc</MAC><IPv4Address>192.168.0.64</IPv4Address>
            <IPv4SubnetMask>255.255.255.0</IPv4SubnetMask><IPv4Gateway>192.168.0.1</IPv4Gateway><DHCP>false</DHCP>
            <SoftwareVersion>V5.5.82build 190909</SoftwareVersion><Activated>false</Activated></ProbeMatch>"""
        val v = VendorDiscovery.parseSadp(xml)!!
        assertEquals("192.168.0.64", v.ip)
        assertEquals("44:19:b6:aa:bb:cc", v.mac)
        assertEquals("DS-2CD1023G0E-I", v.model)
        assertEquals(8000, v.sdkPort)
        assertEquals(false, v.activated)
        assertNull(VendorDiscovery.parseSadp(String(VendorDiscovery.sadpProbe()))) // our own echoed probe
    }

    @Test
    fun parsesDhip() {
        val json = """{"mac":"","method":"client.notifyDevInfo","params":{"deviceInfo":{"AlarmInputChannels":4,"DeviceClass":"XVR",
            "DeviceType":"XVR5104HS-X","HttpPort":80,"IPv4Address":{"DefaultGateway":"192.168.1.1","DhcpEnable":false,
            "IPAddress":"192.168.1.108","SubnetMask":"255.255.255.0"},"Mac":"3c:ef:8c:11:22:33","Port":37777,
            "SerialNo":"5J0ABCD","Version":"4.0.0"}}}"""
        val v = VendorDiscovery.parseDhip((ByteArray(32) + json.toByteArray()))!!
        assertEquals("192.168.1.108", v.ip)
        assertEquals("XVR5104HS-X", v.model)
        assertEquals("3c:ef:8c:11:22:33", v.mac)
        assertEquals(37777, v.sdkPort)
        assertEquals(false, v.dhcp)
        assertNull(VendorDiscovery.parseDhip(VendorDiscovery.dhipProbe()))
    }

    @Test
    fun parsesXm() {
        val json = """{ "NetWork.NetCommon" : { "GateWay" : "0x0101A8C0", "HostIP" : "0x6401A8C0", "HostName" : "LocalHost",
            "HttpPort" : 80, "MAC" : "00:12:41:aa:bb:cc", "SN" : "abc123", "Submask" : "0x00FFFFFF", "TCPPort" : 34567 }, "Ret" : 100 }"""
        val body = json.toByteArray()
        val hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0xff.toByte()); put(1); put(0); put(0); putInt(0); putInt(0); put(0); put(0); putShort(1531); putInt(body.size)
        }.array()
        val v = VendorDiscovery.parseXm(hdr + body)!!
        assertEquals("192.168.1.100", v.ip)
        assertEquals("192.168.1.1", v.gateway)
        assertEquals("255.255.255.0", v.mask)
        assertEquals(34567, v.sdkPort)
        assertNull(VendorDiscovery.parseXm(VendorDiscovery.xmProbe()))
    }

    @Test
    fun vendorMakesCameraWithBrand() {
        val v = VendorDiscovery.parseSadp("<ProbeMatch><IPv4Address>10.0.0.64</IPv4Address><DeviceDescription>DS-7608NI-K2</DeviceDescription></ProbeMatch>")!!
        val d = LanDevice("10.0.0.64", vendor = v).reclassify()
        assertEquals("Hikvision (or OEM)", d.brand)
        assertEquals(DeviceKind.NVR, d.kind)
    }
}
