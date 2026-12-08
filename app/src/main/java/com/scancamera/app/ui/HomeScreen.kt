package com.scancamera.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
import com.scancamera.app.net.CheckState
import com.scancamera.app.net.CheckStep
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
    val own = d.client?.displayName ?: d.hostname?.substringBefore('.')
    // Cameras read best by brand; phones, PCs and TVs by the name they give themselves.
    return name ?: (if (d.isCameraLike) d.brand ?: own else own ?: d.brand) ?: d.onvifName ?: kindLabel(d.kind)
}

private val GENERIC_ONVIF_NAMES = setOf(
    "private", "nvt", "ipc", "ipcam", "ipcamera", "ip camera", "camera", "onvif", "device", "nvr", "dvr", "xvr",
    "network camera", "network video recorder", "unknown", "general", "default", "ipc-model",
)

private enum class HomeTab(val label: Int, val icon: ImageVector) {
    CAMERAS(R.string.nav_cameras, Icons.Default.Videocam),
    DEVICES(R.string.nav_devices, Icons.Default.Devices),
    NETWORK(R.string.nav_network, Icons.Default.Wifi),
    WAN(R.string.nav_wan, Icons.Default.Public),
}

@Composable
fun HomeScreen(
    vm: AppViewModel,
    hasLocationPermission: Boolean,
    onRequestPermission: () -> Unit,
    onOpenDevice: (String) -> Unit,
    onPlay: (String) -> Unit,
    currentLanguage: String,
    onLanguage: (String) -> Unit,
    onAbout: () -> Unit,
) {
    val net by vm.net.collectAsState()
    val scan by vm.scan.collectAsState()
    var tabIdx by rememberSaveable { mutableStateOf(0) }
    var langMenu by rememberSaveable { mutableStateOf(false) }
    var showUrl by rememberSaveable { mutableStateOf(false) }
    val tab = HomeTab.entries[tabIdx]

    // Scan on first launch and whenever the phone joins another network.
    LaunchedEffect(net?.ip, net?.gateway, net?.bssid) { vm.autoScan() }

    val byIp = compareBy<LanDevice> { runCatching { Ipv4.toLong(it.ip) }.getOrDefault(0) }
    val cameras = scan.devices.values.filter { it.isCameraLike }.sortedWith(byIp)
    val others = scan.devices.values.sortedWith(compareBy<LanDevice>({ !it.isCameraLike }, { !it.isGateway }).then(byIp))
    val scanFinished = !scan.running && scan.total > 0

    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppLogo(40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.tagline), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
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
                IconButton(onAbout) { Icon(Icons.Default.Info, stringResource(R.string.about)) }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                HomeTab.entries.forEachIndexed { i, t ->
                    val count = when (t) {
                        HomeTab.CAMERAS -> cameras.size
                        HomeTab.DEVICES -> scan.devices.size
                        HomeTab.NETWORK, HomeTab.WAN -> 0
                    }
                    NavigationBarItem(
                        selected = tabIdx == i,
                        onClick = { tabIdx = i },
                        icon = { BadgedBox(badge = { if (count > 0) Badge { Text("%d".format(count)) } }) { Icon(t.icon, null) } },
                        label = { Text(stringResource(t.label)) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            if (tab == HomeTab.WAN) {
                WanTab(vm, net)
            } else if (tab == HomeTab.NETWORK) {
                NetworkTab(vm, net, hasLocationPermission, onRequestPermission)
            } else {
                val list = if (tab == HomeTab.CAMERAS) cameras else others
                LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)) {
                    item(key = "hero") {
                        HeroCard(
                            net, cameras.size, scan.devices.size, scan.running, scan.percent,
                            phaseText(scan.phase, scan.phaseCount),
                        ) { if (scan.running) vm.stopScan() else vm.startScan() }
                        Spacer(Modifier.height(12.dp))
                    }
                    when {
                        net == null -> item { EmptyState(Icons.Default.WifiOff, stringResource(R.string.no_wifi_title), stringResource(R.string.empty_hint)) }
                        list.isEmpty() && scan.running -> item { EmptyState(Icons.Default.Radar, stringResource(R.string.scanning), null) }
                        list.isEmpty() && tab == HomeTab.CAMERAS -> item {
                            EmptyState(
                                Icons.Default.Videocam, stringResource(R.string.empty_title),
                                stringResource(if (scanFinished) R.string.empty_after_scan else R.string.empty_hint),
                            )
                        }
                        list.isEmpty() -> item { EmptyState(Icons.Default.Devices, stringResource(R.string.empty_devices), null) }
                        else -> items(list, key = { it.ip }) { d ->
                            DeviceCard(d, saved = vm.creds.get(d.ip) != null, big = tab == HomeTab.CAMERAS) { onOpenDevice(d.ip) }
                        }
                    }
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

// ---------------------------------------------------------------- hero

@Composable
private fun HeroCard(
    net: WifiNetworkInfo?, cameras: Int, devices: Int, running: Boolean, percent: Int, phase: String?,
    onScan: () -> Unit,
) {
    val white = Color.White
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brand.hero)) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(white.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(if (net == null) Icons.Default.WifiOff else Icons.Default.Wifi, null, tint = white)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        net?.ssid ?: stringResource(if (net == null) R.string.no_wifi_title else R.string.wifi_network),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = white,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    net?.let {
                        Text(
                            listOfNotNull(it.ip, it.gateway?.let { g -> "GW $g" }).joinToString("  ·  "),
                            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                            color = white.copy(alpha = 0.75f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat(cameras, stringResource(R.string.nav_cameras), Modifier.weight(1f))
                Stat(devices, stringResource(R.string.nav_devices), Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onScan, enabled = net != null,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = white, contentColor = Brand.Navy),
            ) {
                if (running) PulsingDot(Brand.Live) else Icon(Icons.Default.Radar, null)
                Spacer(Modifier.width(10.dp))
                Text(
                    if (running) stringResource(R.string.stop_percent, percent) else stringResource(R.string.scan_network),
                    fontWeight = FontWeight.SemiBold,
                )
                if (running) { Spacer(Modifier.width(8.dp)); Icon(Icons.Default.Stop, null, Modifier.size(18.dp)) }
            }
            AnimatedVisibility(running) {
                Column(Modifier.padding(top = 14.dp)) {
                    val shown by androidx.compose.animation.core.animateFloatAsState(percent / 100f, label = "scan")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(
                            progress = { shown },
                            modifier = Modifier.weight(1f).height(8.dp).clip(CircleShape),
                            color = Brand.Cyan, trackColor = white.copy(alpha = 0.18f),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "%d٪".format(percent).let { if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) it else "$percent%" },
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = white,
                        )
                    }
                    phase?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = white.copy(alpha = 0.85f)) }
                }
            }
        }
    }
}

@Composable
private fun Stat(value: Int, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text("%d".format(value), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f))
    }
}

@Composable
private fun PulsingDot(color: Color) {
    val a by rememberInfiniteTransition(label = "pulse").animateFloat(
        0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a",
    )
    Box(Modifier.size(12.dp).alpha(a).clip(CircleShape).background(color))
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, hint: String?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        hint?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

// ---------------------------------------------------------------- device card

@Composable
private fun DeviceCard(d: LanDevice, saved: Boolean, big: Boolean, onClick: () -> Unit) {
    val cam = d.isCameraLike
    Surface(
        shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(if (big) 14.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val tile = if (big) 52.dp else 44.dp
            Box(
                Modifier.size(tile).clip(RoundedCornerShape(16.dp))
                    .background(if (cam) Brand.accent else SolidColor(MaterialTheme.colorScheme.surfaceVariant)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(kindIcon(d.kind), null, Modifier.size(if (big) 26.dp else 22.dp), tint = if (cam) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    deviceTitle(d), style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        d.ip,
                        if (big) d.vendor?.model ?: d.onvifHardware
                        else listOfNotNull(kindLabel(d.kind), d.client?.upnpMaker ?: d.brand.takeIf { !d.isCameraLike }).distinct().joinToString(" "),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
                val tags = buildList {
                    if (isOtherRange(d.ip, LocalNet.current)) add(stringResource(R.string.badge_other_range) to MaterialTheme.colorScheme.tertiary)
                    if (saved) add(stringResource(R.string.badge_saved) to Brand.Ok)
                    d.vendor?.let { add(it.protocol to MaterialTheme.colorScheme.secondary) }
                    if (d.onvif.isNotEmpty()) add("ONVIF" to MaterialTheme.colorScheme.primary)
                    if (d.rtsp != null || d.openPorts.any { it == 554 || it == 8554 }) add("RTSP" to MaterialTheme.colorScheme.primary)
                    if (d.isSelf) add(stringResource(R.string.you) to MaterialTheme.colorScheme.secondary)
                    if (d.isGateway) add(stringResource(R.string.gateway_badge) to MaterialTheme.colorScheme.secondary)
                }
                if (tags.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.forEach { (t, c) -> Pill(t, c) }
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Pill(text: String, color: Color) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = color,
    )
}

// ---------------------------------------------------------------- network tab

@Composable
private fun NetworkTab(vm: AppViewModel, n: WifiNetworkInfo?, hasPerm: Boolean, onRequestPermission: () -> Unit) {
    val test by vm.netTest.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        InternetCard(test, enabled = n != null, onRun = vm::runInternetTest)
        SectionCard(stringResource(R.string.wifi_network), icon = Icons.Default.Wifi) {
            if (n == null) {
                Text(stringResource(R.string.not_connected))
                TextButton(vm::refreshNetwork) { Text(stringResource(R.string.refresh)) }
                return@SectionCard
            }
            KV(stringResource(R.string.k_ssid), n.ssid ?: stringResource(if (hasPerm) R.string.ssid_need_location else R.string.ssid_need_permission))
            KV(stringResource(R.string.k_bssid), n.bssid, mono = true)
            KV(stringResource(R.string.k_signal), n.rssi?.let { "$it dBm  ${signalBars(it)}" }, mono = true)
            KV(stringResource(R.string.k_band), listOfNotNull(n.band, n.channel?.let { "ch $it" }, n.frequencyMhz?.let { "$it MHz" }).joinToString(" · "), mono = true)
            KV(stringResource(R.string.k_standard), n.wifiStandard)
            KV(stringResource(R.string.k_link_speed), n.linkSpeedMbps?.let { "$it Mbps" }, mono = true)
            if (n.txMbps != null || n.rxMbps != null) KV(stringResource(R.string.k_link_txrx), "${n.txMbps ?: "?"} / ${n.rxMbps ?: "?"} Mbps", mono = true)
            KV(stringResource(R.string.k_max_link), n.maxMbps?.let { "$it Mbps" }, mono = true)
            KV(stringResource(R.string.k_security), n.security)
            if (!hasPerm) TextButton(onRequestPermission) { Text(stringResource(R.string.grant_location)) }
        }
        if (n != null && n.gateway != null) RouterCard(vm, n)
        if (n != null) SectionCard(stringResource(R.string.ip_settings), icon = Icons.Default.Settings) {
            KV(stringResource(R.string.k_phone_ip), n.ip, mono = true)
            KV(stringResource(R.string.k_subnet), n.networkAddress, mono = true)
            KV(stringResource(R.string.k_mask), n.subnetMask, mono = true)
            KV(stringResource(R.string.k_broadcast), n.broadcast, mono = true)
            KV(stringResource(R.string.k_gateway), n.gateway, mono = true)
            KV(stringResource(R.string.k_dns), n.dns.joinToString(", "), mono = true)
            KV(stringResource(R.string.k_dhcp_server), n.dhcpServer, mono = true)
            KV(stringResource(R.string.k_domain), n.domain, mono = true)
            KV(stringResource(R.string.k_lease), n.leaseSec?.let { if (it >= 3600) "${it / 3600} h" else "${it / 60} min" }, mono = true)
            KV(stringResource(R.string.k_private_dns), n.privateDns, mono = true)
            KV(stringResource(R.string.k_mtu), n.mtu?.toString(), mono = true)
            if (n.vpnActive) KV(stringResource(R.string.k_vpn), stringResource(R.string.vpn_on))
            KV(stringResource(R.string.k_interface), n.interfaceName, mono = true)
            TextButton(vm::refreshNetwork) { Text(stringResource(R.string.refresh)) }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun signalBars(rssi: Int) = when {
    rssi >= -55 -> "▂▄▆█"
    rssi >= -67 -> "▂▄▆_"
    rssi >= -75 -> "▂▄__"
    else -> "▂___"
}

@Composable
private fun InternetCard(test: AppViewModel.NetTestUi, enabled: Boolean, onRun: () -> Unit) {
    val r = test.report
    val (color, title) = when {
        test.running && r?.http == null -> MaterialTheme.colorScheme.primary to stringResource(R.string.net_testing)
        r == null -> MaterialTheme.colorScheme.onSurfaceVariant to stringResource(R.string.net_not_tested)
        r.online -> Brand.Ok to stringResource(R.string.net_online)
        r.captivePortal -> Brand.Warn to stringResource(R.string.net_portal)
        else -> MaterialTheme.colorScheme.error to stringResource(R.string.net_offline)
    }
    SectionCard(stringResource(R.string.net_test_title), icon = Icons.Default.Public) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
            FilledTonalButton(onRun, enabled = enabled && !test.running) {
                if (test.running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Speed, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (r == null) R.string.net_test_run else R.string.net_test_again))
            }
        }
        if (r != null || test.running) {
            Spacer(Modifier.height(4.dp))
            StepRow(Icons.Default.Router, stringResource(R.string.step_gateway), r?.gateway, test.running)
            StepRow(Icons.Default.Dns, stringResource(R.string.step_dns), r?.dns, test.running && r?.gateway != null)
            StepRow(Icons.Default.Public, stringResource(R.string.step_http), r?.http, test.running && r?.dns != null)
        }
        Text(stringResource(R.string.net_test_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StepRow(icon: ImageVector, label: String, step: CheckStep?, active: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            step?.detail?.let {
                Text(
                    it, style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        step?.ms?.let { Text("$it ms", style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.width(8.dp))
        when {
            step == null && active -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            step == null -> Box(Modifier.size(20.dp))
            step.state == CheckState.OK -> Icon(Icons.Default.CheckCircle, null, tint = Brand.Ok)
            step.state == CheckState.WARN -> Icon(Icons.Default.Warning, null, tint = Brand.Warn)
            else -> Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.error)
        }
    }
}
