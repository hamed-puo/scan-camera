package com.scancamera.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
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

/** Human title for a device: ONVIF name, else brand, else hostname, else its kind. */
@Composable
fun deviceTitle(d: LanDevice): String {
    // OEM firmwares often announce a meaningless ONVIF name ("Private", "NVT", "IPC"): a detected brand reads better.
    val name = d.onvifName?.takeUnless { d.brand != null && it.trim().lowercase() in GENERIC_ONVIF_NAMES }
    return name ?: d.brand ?: d.onvifName ?: d.hostname?.substringBefore('.') ?: kindLabel(d.kind)
}

private val GENERIC_ONVIF_NAMES = setOf(
    "private", "nvt", "ipc", "ipcam", "ipcamera", "ip camera", "camera", "onvif", "device", "nvr", "dvr", "xvr",
    "network camera", "network video recorder", "unknown", "general", "default", "ipc-model",
)

private enum class HomeTab(val label: Int, val icon: ImageVector) {
    CAMERAS(R.string.nav_cameras, Icons.Default.Videocam),
    DEVICES(R.string.nav_devices, Icons.Default.Devices),
    NETWORK(R.string.nav_network, Icons.Default.Wifi),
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
    val net by vm.net.collectAsState()
    val scan by vm.scan.collectAsState()
    var tabIdx by rememberSaveable { mutableStateOf(0) }
    var langMenu by rememberSaveable { mutableStateOf(false) }
    var showUrl by rememberSaveable { mutableStateOf(false) }
    val tab = HomeTab.entries[tabIdx]

    // Scan automatically the first time, so the user lands on results instead of an empty screen.
    LaunchedEffect(net?.ip) {
        if (net?.ip != null && scan.devices.isEmpty() && !scan.running) vm.startScan()
    }

    val byIp = compareBy<LanDevice> { runCatching { Ipv4.toLong(it.ip) }.getOrDefault(0) }
    val cameras = scan.devices.values.filter { it.isCameraLike }.sortedWith(byIp)
    val others = scan.devices.values.sortedWith(compareBy<LanDevice>({ !it.isCameraLike }, { !it.isGateway }).then(byIp))
    val scanFinished = !scan.running && scan.total > 0

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold)
                            Text(
                                net?.let { listOfNotNull(it.ssid, it.ip).joinToString(" · ") } ?: stringResource(R.string.no_wifi_title),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton({ showUrl = true }) { Icon(Icons.Default.Link, stringResource(R.string.open_rtsp_url)) }
                        Box {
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
                        }
                    },
                )
                if (scan.running) {
                    LinearProgressIndicator(
                        progress = { if (scan.total > 0) scan.done.toFloat() / scan.total else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    phaseText(scan.phase, scan.phaseCount)?.let {
                        Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar {
                HomeTab.entries.forEachIndexed { i, t ->
                    val count = when (t) {
                        HomeTab.CAMERAS -> cameras.size
                        HomeTab.DEVICES -> scan.devices.size
                        HomeTab.NETWORK -> 0
                    }
                    NavigationBarItem(
                        selected = tabIdx == i,
                        onClick = { tabIdx = i },
                        icon = {
                            BadgedBox(badge = { if (count > 0) Badge { Text("%d".format(count)) } }) { Icon(t.icon, null) }
                        },
                        label = { Text(stringResource(t.label)) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab != HomeTab.NETWORK) {
                ExtendedFloatingActionButton(
                    onClick = { if (scan.running) vm.stopScan() else vm.startScan() },
                    icon = { Icon(if (scan.running) Icons.Default.Stop else Icons.Default.Radar, null) },
                    text = { Text(stringResource(if (scan.running) R.string.stop else R.string.scan)) },
                    expanded = true,
                )
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                net == null && tab != HomeTab.NETWORK -> EmptyState(Icons.Default.WifiOff, stringResource(R.string.no_wifi_title), stringResource(R.string.empty_hint))
                tab == HomeTab.CAMERAS -> if (cameras.isEmpty()) {
                    if (scan.running) EmptyState(Icons.Default.Radar, stringResource(R.string.scanning), null)
                    else EmptyState(
                        Icons.Default.Videocam, stringResource(R.string.empty_title),
                        stringResource(if (scanFinished) R.string.empty_after_scan else R.string.empty_hint),
                    )
                } else DeviceList(cameras, vm, onOpenDevice, big = true)
                tab == HomeTab.DEVICES -> if (others.isEmpty()) EmptyState(Icons.Default.Devices, stringResource(R.string.empty_devices), null)
                else DeviceList(others, vm, onOpenDevice, big = false)
                else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    NetworkCard(net, hasLocationPermission, onRequestPermission, vm::refreshNetwork)
                }
            }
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
private fun EmptyState(icon: ImageVector, title: String, hint: String?) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Icon(icon, null, Modifier.padding(20.dp).size(40.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        hint?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DeviceList(list: List<LanDevice>, vm: AppViewModel, onOpen: (String) -> Unit, big: Boolean) {
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp)) {
        items(list, key = { it.ip }) { d ->
            DeviceCard(d, saved = vm.creds.get(d.ip) != null, big = big) { onOpen(d.ip) }
        }
    }
}

@Composable
private fun DeviceCard(d: LanDevice, saved: Boolean, big: Boolean, onClick: () -> Unit) {
    val cam = d.isCameraLike
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick),
        colors = if (cam) CardDefaults.cardColors() else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(if (big) 16.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = if (cam) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                Icon(
                    kindIcon(d.kind), null, Modifier.padding(10.dp).size(if (big) 28.dp else 22.dp),
                    tint = if (cam) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(deviceTitle(d), style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(d.ip, if (big) d.vendor?.model ?: d.onvifHardware else kindLabel(d.kind)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
                val chips = buildList {
                    if (isOtherRange(d.ip, LocalNet.current)) add(stringResource(R.string.badge_other_range))
                    d.vendor?.let { add(it.protocol) }
                    if (d.onvif.isNotEmpty()) add("ONVIF")
                    if (d.rtsp != null || d.openPorts.any { it == 554 || it == 8554 }) add("RTSP")
                    if (saved) add(stringResource(R.string.badge_saved))
                    if (d.isSelf) add(stringResource(R.string.you))
                    if (d.isGateway) add(stringResource(R.string.gateway_badge))
                }
                if (chips.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    chips.forEach { SuggestionChip({ onClick() }, label = { Text(it, style = MaterialTheme.typography.labelSmall) }, modifier = Modifier.height(28.dp)) }
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NetworkCard(n: WifiNetworkInfo?, hasPerm: Boolean, onRequestPermission: () -> Unit, onRefresh: () -> Unit) {
    SectionCard(stringResource(R.string.wifi_network)) {
        if (n == null) {
            Text(stringResource(R.string.not_connected))
            TextButton(onRefresh) { Text(stringResource(R.string.refresh)) }
            return@SectionCard
        }
        KV(stringResource(R.string.k_ssid), n.ssid ?: stringResource(if (hasPerm) R.string.ssid_need_location else R.string.ssid_need_permission))
        KV(stringResource(R.string.k_bssid), n.bssid, mono = true)
        KV(stringResource(R.string.k_signal), n.rssi?.let { "$it dBm" }, mono = true)
        KV(stringResource(R.string.k_band), listOfNotNull(n.band, n.channel?.let { "ch $it" }, n.frequencyMhz?.let { "$it MHz" }).joinToString(" · "), mono = true)
        KV(stringResource(R.string.k_standard), n.wifiStandard)
        KV(stringResource(R.string.k_link_speed), n.linkSpeedMbps?.let { "$it Mbps" }, mono = true)
        KV(stringResource(R.string.k_phone_ip), n.ip, mono = true)
        KV(stringResource(R.string.k_subnet), n.networkAddress, mono = true)
        KV(stringResource(R.string.k_mask), n.subnetMask, mono = true)
        KV(stringResource(R.string.k_broadcast), n.broadcast, mono = true)
        KV(stringResource(R.string.k_gateway), n.gateway, mono = true)
        KV(stringResource(R.string.k_dns), n.dns.joinToString(", "), mono = true)
        KV(stringResource(R.string.k_dhcp_server), n.dhcpServer, mono = true)
        KV(stringResource(R.string.k_domain), n.domain, mono = true)
        KV(stringResource(R.string.k_interface), n.interfaceName, mono = true)
        KV(stringResource(R.string.k_internet), stringResource(if (n.hasInternet) R.string.yes else R.string.internet_no))
        Row {
            if (!hasPerm) TextButton(onRequestPermission) { Text(stringResource(R.string.grant_location)) }
            TextButton(onRefresh) { Text(stringResource(R.string.refresh)) }
        }
    }
}
