package com.scancamera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.scancamera.app.R
import androidx.compose.ui.unit.dp
import com.scancamera.app.net.DeviceKind
import com.scancamera.app.net.Ipv4
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.WifiNetworkInfo

fun kindIcon(k: DeviceKind): ImageVector = when (k) {
    DeviceKind.CAMERA -> Icons.Default.Videocam
    DeviceKind.NVR -> Icons.Default.VideoLibrary
    DeviceKind.ROUTER -> Icons.Default.Router
    DeviceKind.COMPUTER -> Icons.Default.Computer
    DeviceKind.PHONE, DeviceKind.THIS_PHONE -> Icons.Default.Smartphone
    DeviceKind.MEDIA -> Icons.Default.Tv
    DeviceKind.PRINTER -> Icons.Default.Print
    DeviceKind.UNKNOWN -> Icons.Default.Devices
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: AppViewModel,
    hasLocationPermission: Boolean,
    onRequestPermission: () -> Unit,
    onOpenDevice: (String) -> Unit,
    onPlay: (String) -> Unit,
    currentLanguage: String,
    onLanguage: (String) -> Unit,
) {
    var langMenu by rememberSaveable { mutableStateOf(false) }
    val net by vm.net.collectAsState()
    val scan by vm.scan.collectAsState()
    var camerasOnly by rememberSaveable { mutableStateOf(false) }
    var showUrl by rememberSaveable { mutableStateOf(false) }

    val list = scan.devices.values
        .filter { !camerasOnly || it.isCameraLike }
        .sortedWith(compareBy<LanDevice>({ !it.isCameraLike }, { runCatching { Ipv4.toLong(it.ip) }.getOrDefault(0) }))
    val cams = scan.devices.values.count { it.isCameraLike }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            actions = {
                IconButton({ showUrl = true }) { Icon(Icons.Default.Link, stringResource(R.string.open_rtsp_url)) }
                IconButton({ vm.refreshNetwork() }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh_network)) }
                IconButton({ langMenu = true }) { Icon(Icons.Default.Language, stringResource(R.string.language)) }
                DropdownMenu(langMenu, { langMenu = false }) {
                    listOf("" to R.string.lang_system, "fa" to R.string.lang_fa, "en" to R.string.lang_en).forEach { (tag, label) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            leadingIcon = { RadioButton(currentLanguage == tag, null) },
                            onClick = { langMenu = false; onLanguage(tag) },
                        )
                    }
                }
            },
        )
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item { NetworkCard(net, hasLocationPermission, onRequestPermission) }
            item {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (scan.running) OutlinedButton({ vm.stopScan() }) { Text(stringResource(R.string.stop)) }
                        else Button({ vm.startScan() }, enabled = net?.ip != null) {
                            Text(stringResource(if (scan.devices.isEmpty()) R.string.scan_network else R.string.scan_again))
                        }
                        FilterChip(camerasOnly, { camerasOnly = !camerasOnly }, label = { Text(stringResource(R.string.cameras_only, cams)) })
                    }
                    val phase = phaseText(scan.phase, scan.phaseCount)
                    if (scan.running || phase != null) {
                        Gap(6)
                        Text(
                            listOfNotNull(phase, if (scan.running && scan.total > 0) "${scan.done}/${scan.total}" else null).joinToString("  "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (scan.running) LinearProgressIndicator(
                            progress = { if (scan.total > 0) scan.done.toFloat() / scan.total else 0f },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                    if (scan.devices.isNotEmpty()) {
                        Gap(4)
                        Text(stringResource(R.string.devices_summary, scan.devices.size, cams), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            items(list, key = { it.ip }) { d -> DeviceRow(d) { onOpenDevice(d.ip) } }
        }
    }

    if (showUrl) {
        var url by rememberSaveable { mutableStateOf("rtsp://") }
        AlertDialog(
            onDismissRequest = { showUrl = false },
            title = { Text(stringResource(R.string.open_rtsp_url)) },
            text = { LtrField(url, { url = it }, "rtsp://user:pass@ip:554/path") },
            confirmButton = { TextButton({ showUrl = false; onPlay(url.trim()) }, enabled = url.length > 10) { Text(stringResource(R.string.play)) } },
            dismissButton = { TextButton({ showUrl = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun NetworkCard(n: WifiNetworkInfo?, hasPerm: Boolean, onRequestPermission: () -> Unit) {
    SectionCard(stringResource(R.string.wifi_network)) {
        if (n == null) {
            Text(stringResource(R.string.not_connected))
            return@SectionCard
        }
        KV(stringResource(R.string.k_ssid), n.ssid ?: stringResource(if (hasPerm) R.string.ssid_need_location else R.string.ssid_need_permission))
        KV(stringResource(R.string.k_bssid), n.bssid, mono = true)
        KV(stringResource(R.string.k_signal), n.rssi?.let { "$it dBm" }, mono = true)
        KV(stringResource(R.string.k_band), listOfNotNull(n.band, n.channel?.let { "ch $it" }, n.frequencyMhz?.let { "$it MHz" }).joinToString(" · "), mono = true)
        KV(stringResource(R.string.k_standard), n.wifiStandard)
        KV(stringResource(R.string.k_link_speed), n.linkSpeedMbps?.let { "$it Mbps" }, mono = true)
        KV(stringResource(R.string.k_phone_ip), n.ip, mono = true)
        KV(stringResource(R.string.k_subnet), listOfNotNull(n.networkAddress, n.subnetMask).joinToString("  "), mono = true)
        KV(stringResource(R.string.k_gateway), n.gateway, mono = true)
        KV(stringResource(R.string.k_dns), n.dns.joinToString(", "), mono = true)
        KV(stringResource(R.string.k_dhcp_server), n.dhcpServer, mono = true)
        KV(stringResource(R.string.k_domain), n.domain, mono = true)
        KV(stringResource(R.string.k_interface), n.interfaceName, mono = true)
        KV(stringResource(R.string.k_internet), stringResource(if (n.hasInternet) R.string.yes else R.string.internet_no))
        if (!hasPerm) TextButton(onRequestPermission) { Text(stringResource(R.string.grant_location)) }
    }
}

@Composable
private fun DeviceRow(d: LanDevice, onClick: () -> Unit) {
    val title = d.onvifName ?: d.brand ?: d.hostname ?: kindLabel(d.kind)
    val portsLabel = stringResource(R.string.ports_list, d.openPorts.sorted().joinToString(","))
    val sub = buildList {
        add(d.ip)
        if (d.hostname != null && d.hostname != title) add(d.hostname)
        d.onvifHardware?.let { add(it) }
        if (d.openPorts.isNotEmpty()) add(portsLabel)
    }.joinToString(" · ")
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Icon(
                kindIcon(d.kind), null, Modifier.size(32.dp),
                tint = if (d.isCameraLike) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(sub, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) },
        trailingContent = {
            when {
                d.onvif.isNotEmpty() -> AssistChip({ onClick() }, label = { Text("ONVIF") })
                d.isSelf -> Text(stringResource(R.string.you))
                d.isGateway -> Text(stringResource(R.string.gateway_badge))
            }
        },
    )
}
