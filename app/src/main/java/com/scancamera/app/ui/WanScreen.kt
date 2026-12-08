package com.scancamera.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
import com.scancamera.app.net.NatVerdict
import com.scancamera.app.net.RouterInfo
import com.scancamera.app.net.WifiNetworkInfo

private val DOMESTIC = setOf("www.aparat.com", "www.digikala.com")

@Composable
fun WanTab(vm: AppViewModel, n: WifiNetworkInfo?) {
    val ui by vm.wan.collectAsState()
    LaunchedEffect(n?.gateway, n?.bssid) { vm.loadWan(force = true) }
    val w = ui.info
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        SectionCard(stringResource(R.string.wan_title), icon = Icons.Default.Public) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    w?.publicIp ?: if (ui.loading) stringResource(R.string.wan_loading) else "—",
                    Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                )
                RefreshButton(ui.loading) { vm.loadWan(force = true) }
            }
            if (w?.viaVpn == true) Note(stringResource(R.string.via_vpn), Brand.Warn)
            if (w != null && w.publicIp == null && !ui.loading) Note(stringResource(R.string.wan_failed), MaterialTheme.colorScheme.error)
            KV(stringResource(R.string.k_isp), w?.isp)
            KV(stringResource(R.string.k_org), w?.org?.takeIf { it != w.isp })
            KV(stringResource(R.string.k_asn), w?.asn, mono = true)
            KV(stringResource(R.string.k_ipv6), w?.let { it.ipv6 ?: stringResource(R.string.ipv6_none) }, mono = true)
            KV(stringResource(R.string.k_ptr), w?.ptr, mono = true)
            KV(stringResource(R.string.k_country), w?.country)
            KV(stringResource(R.string.k_city), w?.city)
            KV(stringResource(R.string.k_timezone), w?.timezone, mono = true)
            KV(stringResource(R.string.k_wan_ip), w?.routerWanIp, mono = true)
            KV(stringResource(R.string.k_sim), ui.simOperator)
        }
        if (w != null) SectionCard(stringResource(R.string.nat_title), icon = Icons.Default.SwapHoriz) {
            val (color, text) = when (w.nat) {
                NatVerdict.PUBLIC -> Brand.Ok to stringResource(R.string.nat_public)
                NatVerdict.CGNAT -> MaterialTheme.colorScheme.error to stringResource(R.string.nat_cgnat, w.routerWanIp ?: "")
                NatVerdict.DOUBLE_NAT -> Brand.Warn to stringResource(R.string.nat_double, w.routerWanIp ?: "")
                NatVerdict.BEHIND_NAT -> Brand.Warn to stringResource(R.string.nat_behind, w.routerWanIp ?: "")
                NatVerdict.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant to stringResource(R.string.nat_unknown)
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 5.dp).size(12.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (w != null && w.latencies.isNotEmpty()) SectionCard(stringResource(R.string.latency_title), icon = Icons.Default.Speed) {
            val (dom, intl) = w.latencies.partition { it.host in DOMESTIC }
            Text(stringResource(R.string.latency_intl), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            intl.forEach { KV(it.label, it.ms?.let { ms -> "$ms ms" } ?: stringResource(R.string.unreachable), mono = true) }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.latency_domestic), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            dom.forEach { KV(it.label, it.ms?.let { ms -> "$ms ms" } ?: stringResource(R.string.unreachable), mono = true) }
            Text(stringResource(R.string.latency_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun RouterCard(vm: AppViewModel, n: WifiNetworkInfo) {
    val ui by vm.router.collectAsState()
    LaunchedEffect(n.gateway) { vm.loadRouter() }
    val r: RouterInfo? = ui.info
    val ctx = LocalContext.current
    SectionCard(stringResource(R.string.router_title), icon = Icons.Default.Router) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                r?.name ?: r?.webTitle ?: n.gateway ?: "",
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            )
            RefreshButton(ui.loading) { vm.loadRouter(force = true) }
        }
        if (r == null) {
            if (ui.loading) Text(stringResource(R.string.router_loading), style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        KV(stringResource(R.string.k_gateway), n.gateway, mono = true)
        KV(stringResource(R.string.k_bssid), n.bssid, mono = true)
        KV(stringResource(R.string.k_maker), r.maker)
        KV(stringResource(R.string.k_model), r.model)
        KV(stringResource(R.string.k_serial), r.serial, mono = true)
        KV(stringResource(R.string.k_web_title), listOfNotNull(r.webTitle, r.webServer, r.webRealm).distinct().joinToString(" · ").ifEmpty { null })
        KV(stringResource(R.string.k_ping), r.pingMs?.let { "$it ms" }, mono = true)
        KV(stringResource(R.string.k_wan_ip), r.wanIp, mono = true)
        KV(stringResource(R.string.k_wan_status), r.wanStatus)
        KV(stringResource(R.string.k_uptime), r.uptimeSec?.let(::duration), mono = true)
        KV(stringResource(R.string.k_wan_type), listOfNotNull(r.wanType, r.wanLink).joinToString(" · ").ifEmpty { null })
        if (r.downKbps != null || r.upKbps != null) {
            KV(stringResource(R.string.k_line_speed), "↓ ${r.downKbps?.let(::kbps) ?: "?"}   ↑ ${r.upKbps?.let(::kbps) ?: "?"}", mono = true)
        }
        KV(stringResource(R.string.k_open_services), r.openPorts.joinToString(", ") { "${it.first} ${it.second}" }.ifEmpty { null }, mono = true)
        if (r.openPorts.any { it.first == 23 }) Note(stringResource(R.string.telnet_warning), MaterialTheme.colorScheme.error)
        if (!r.upnp) Note(stringResource(R.string.router_no_upnp), MaterialTheme.colorScheme.onSurfaceVariant)
        r.adminUrl?.let { url ->
            TextButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) {
                Text(stringResource(R.string.open_admin))
            }
        }
    }
}

@Composable
private fun RefreshButton(loading: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick, enabled = !loading) {
        if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
    }
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = color)
}

private fun duration(sec: Long): String {
    val d = sec / 86400; val h = (sec % 86400) / 3600; val m = (sec % 3600) / 60
    return if (d > 0) "${d}d ${h}h ${m}m" else "${h}h ${m}m"
}

private fun kbps(k: Long) = if (k >= 1000) "%.1f Mbps".format(k / 1000.0) else "$k kbps"
