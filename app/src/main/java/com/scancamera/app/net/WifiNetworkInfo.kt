package com.scancamera.app.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address

data class WifiNetworkInfo(
    val network: Network?,
    val ssid: String?,
    val bssid: String?,
    val rssi: Int?,
    val linkSpeedMbps: Int?,
    val frequencyMhz: Int?,
    val wifiStandard: String?,
    val interfaceName: String?,
    val ip: String?,
    val prefix: Int?,
    val gateway: String?,
    val dns: List<String>,
    val dhcpServer: String?,
    val domain: String?,
    val hasInternet: Boolean,
    val security: String? = null,
    val txMbps: Int? = null,
    val rxMbps: Int? = null,
    val maxMbps: Int? = null,
    val mtu: Int? = null,
    /** Android "Private DNS" (DNS-over-TLS) host, or "auto" when opportunistic. */
    val privateDns: String? = null,
    val vpnActive: Boolean = false,
    val leaseSec: Int? = null,
    /** The router's IPv6 link-local address; usually derived from its MAC, so it identifies the router. */
    val gateway6: String? = null,
) {
    val subnetMask get() = prefix?.let { Ipv4.prefixToMask(it) }
    val broadcast get() = if (ip != null && prefix != null) Ipv4.broadcastAddress(ip, prefix) else null
    val networkAddress get() = if (ip != null && prefix != null) "${Ipv4.networkAddress(ip, prefix)}/$prefix" else null
    val band get() = frequencyMhz?.let { if (it >= 5925) "6 GHz" else if (it >= 4900) "5 GHz" else "2.4 GHz" }
    val channel: Int?
        get() = frequencyMhz?.let {
            when {
                it == 2484 -> 14
                it in 2412..2472 -> (it - 2407) / 5
                it in 5160..5885 -> (it - 5000) / 5
                it >= 5955 -> (it - 5950) / 5
                else -> null
            }
        }
}

object WifiInfoReader {

    @Suppress("DEPRECATION")
    fun wifiNetwork(cm: ConnectivityManager): Network? =
        cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun read(ctx: Context): WifiNetworkInfo? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val net = wifiNetwork(cm) ?: return null
        val lp = cm.getLinkProperties(net)
        val caps = cm.getNetworkCapabilities(net)
        val v4 = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val wi = runCatching { wm.connectionInfo }.getOrNull()
        val ssid = wi?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        val bssid = wi?.bssid?.takeIf { it != "02:00:00:00:00:00" }
        val dhcpServer = runCatching { wm.dhcpInfo?.serverAddress?.takeIf { it != 0 }?.let(::intToIp) }.getOrNull()
        val standard = if (Build.VERSION.SDK_INT >= 30 && wi != null) when (wi.wifiStandard) {
            4 -> "Wi-Fi 4 (802.11n)"; 5 -> "Wi-Fi 5 (802.11ac)"; 6 -> "Wi-Fi 6 (802.11ax)"
            7 -> "802.11ad"; 8 -> "Wi-Fi 7 (802.11be)"; 1 -> "Legacy (a/b/g)"; else -> null
        } else null
        return WifiNetworkInfo(
            network = net,
            ssid = ssid,
            bssid = bssid,
            rssi = wi?.rssi?.takeIf { it > -127 && it < 0 },
            linkSpeedMbps = wi?.linkSpeed?.takeIf { it > 0 },
            frequencyMhz = wi?.frequency?.takeIf { it > 0 },
            wifiStandard = standard,
            interfaceName = lp?.interfaceName,
            ip = v4?.address?.hostAddress,
            prefix = v4?.prefixLength,
            gateway = gw,
            dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
            dhcpServer = dhcpServer,
            domain = lp?.domains,
            hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            security = if (Build.VERSION.SDK_INT >= 31 && wi != null) when (wi.currentSecurityType) {
                0 -> "Open"; 1 -> "WEP"; 2 -> "WPA/WPA2-Personal"; 3 -> "WPA/WPA2-Enterprise"; 4 -> "WPA3-Personal (SAE)"
                5, 9 -> "WPA3-Enterprise"; 6 -> "Enhanced Open (OWE)"; 7, 8 -> "WAPI"; 11, 12 -> "Passpoint"; 13 -> "DPP"
                else -> null
            } else null,
            txMbps = if (Build.VERSION.SDK_INT >= 29) wi?.txLinkSpeedMbps?.takeIf { it > 0 } else null,
            rxMbps = if (Build.VERSION.SDK_INT >= 29) wi?.rxLinkSpeedMbps?.takeIf { it > 0 } else null,
            maxMbps = if (Build.VERSION.SDK_INT >= 30) wi?.maxSupportedTxLinkSpeedMbps?.takeIf { it > 0 } else null,
            mtu = if (Build.VERSION.SDK_INT >= 29) lp?.mtu?.takeIf { it > 0 } else null,
            privateDns = if (lp?.isPrivateDnsActive == true) lp.privateDnsServerName ?: "auto" else null,
            vpnActive = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true },
            gateway6 = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet6Address }
                ?.gateway?.hostAddress?.substringBefore('%'),
            leaseSec = runCatching { wm.dhcpInfo?.leaseDuration?.takeIf { it > 0 } }.getOrNull(),
        )
    }

    /** DhcpInfo ints are little-endian. */
    private fun intToIp(i: Int) = "${i and 255}.${(i shr 8) and 255}.${(i shr 16) and 255}.${(i shr 24) and 255}"
}
