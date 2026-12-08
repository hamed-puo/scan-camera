package com.scancamera.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.Ports
import com.scancamera.app.rtsp.RtspTemplates

/**
 * One page per device. Cameras: a simple login first; once logged in, a live
 * preview and a list of settings pages. Other devices: their details.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceScreen(
    vm: AppViewModel,
    ip: String,
    onBack: () -> Unit,
    onOpenSection: (CameraSection) -> Unit,
    onPlay: (url: String, ptzProfile: String?) -> Unit,
) {
    val scan by vm.scan.collectAsState()
    val net by vm.net.collectAsState()
    val d = scan.devices[ip] ?: LanDevice(ip)
    val otherRange = isOtherRange(ip, net)
    val onvifState by vm.onvif.collectAsState()
    val ui = onvifState?.takeIf { it.ip == ip }
    val connected = ui?.connected == true

    Scaffold(topBar = {
        TopAppBar(
            title = {
                Column {
                    Text(
                        if (connected) listOfNotNull(ui?.info?.manufacturer, ui?.info?.model).joinToString(" ").ifEmpty { deviceTitle(d) }
                        else deviceTitle(d),
                        maxLines = 1,
                    )
                    Text(ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                if (connected) IconButton({ vm.disconnectOnvif() }) { Icon(Icons.AutoMirrored.Filled.Logout, stringResource(R.string.logout)) }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            if (connected && ui != null) ConnectedCamera(vm, ui, onOpenSection, onPlay)
            else {
                DeviceHeader(d)
                if (otherRange) {
                    OtherRangeCard(d, net)
                    Expandable(stringResource(R.string.tech_details), initiallyOpen = true) { TechDetails(d) }
                } else if (d.isCameraLike) {
                    LoginCard(vm, ip, ui)
                    Expandable(stringResource(R.string.watch_rtsp)) { RtspSection(ip, d.brand, vm, onPlay) }
                    Expandable(stringResource(R.string.tech_details)) { TechDetails(d) }
                } else {
                    Text(
                        stringResource(R.string.not_camera_hint),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Expandable(stringResource(R.string.tech_details), initiallyOpen = true) { TechDetails(d) }
                    Expandable(stringResource(R.string.try_onvif)) { LoginCard(vm, ip, ui, inCard = false) }
                }
            }
            Gap(32)
        }
    }
}

@Composable
private fun DeviceHeader(d: LanDevice) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(kindIcon(d.kind), null, Modifier.padding(12.dp).size(32.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(kindLabel(d.kind), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                listOfNotNull(d.brand, d.vendor?.model, d.onvifHardware, d.hostname).distinct().forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!isOtherRange(d.ip, LocalNet.current)) d.webPort?.let { p ->
                IconButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://${d.ip}" + if (p == 80) "" else ":$p"))) }) {
                    Icon(Icons.Default.OpenInBrowser, stringResource(R.string.open_web, p))
                }
            }
        }
    }
}

@Composable
private fun LoginCard(vm: AppViewModel, ip: String, ui: OnvifUi?, inCard: Boolean = true) {
    val saved = remember(ip) { vm.creds.get(ip) }
    var user by rememberSaveable(ip) { mutableStateOf(saved?.user ?: "admin") }
    var pass by rememberSaveable(ip) { mutableStateOf(saved?.password ?: "") }
    var url by rememberSaveable(ip) { mutableStateOf(vm.defaultOnvifUrl(ip)) }
    var remember by rememberSaveable(ip) { mutableStateOf(true) }
    var showAdvanced by rememberSaveable(ip) { mutableStateOf(false) }
    val busy = ui?.connecting == true

    // Saved login: connect straight away instead of making the user tap again.
    var autoTried by rememberSaveable(ip) { mutableStateOf(false) }
    LaunchedEffect(ip) {
        if (saved != null && !autoTried && ui == null) {
            autoTried = true
            vm.connectOnvif(ip, saved.user, saved.password, saved.onvifUrl ?: url, true)
        }
    }

    val body: @Composable () -> Unit = {
        Text(stringResource(R.string.login_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LtrField(user, { user = it }, stringResource(R.string.username))
        PasswordField(pass, { pass = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.remember), Modifier.weight(1f))
            Switch(remember, { remember = it })
        }
        ui?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Button(
            { vm.connectOnvif(ip, user, pass, url, remember) },
            Modifier.fillMaxWidth().height(52.dp),
            enabled = !busy && user.isNotBlank(),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            else Text(stringResource(R.string.login), style = MaterialTheme.typography.titleMedium)
        }
        TextButton({ showAdvanced = !showAdvanced }) {
            Text(stringResource(R.string.advanced))
            Icon(if (showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        AnimatedVisibility(showAdvanced) { LtrField(url, { url = it }, stringResource(R.string.onvif_service_url)) }
    }
    if (inCard) SectionCard(stringResource(R.string.login_title)) { body() }
    else Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { body() }
}

@Composable
private fun ConnectedCamera(
    vm: AppViewModel, ui: OnvifUi,
    onOpenSection: (CameraSection) -> Unit,
    onPlay: (url: String, ptzProfile: String?) -> Unit,
) {
    // Live preview on the light sub stream; tapping opens the main stream full screen (with PTZ).
    val preview = remember(ui.profiles) { ui.profiles.minByOrNull { (it.width ?: Int.MAX_VALUE).toLong() * (it.height ?: 1) } }
    val main = remember(ui.profiles) { ui.profiles.maxByOrNull { (it.width ?: 0).toLong() * (it.height ?: 0) } }
    var previewUrl by remember(preview?.token) { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<LiveStatus>(LiveStatus.Connecting) }
    LaunchedEffect(preview?.token) { preview?.let { vm.streamUrl(it, quiet = true) { u -> previewUrl = u } } }
    val openFull = {
        main?.let { p -> vm.streamUrl(p) { u -> onPlay(u, if (p.hasPtz && ui.urls?.ptz != null) p.token else null) } }
        Unit
    }

    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Box(Modifier.clickable(onClick = openFull)) {
            previewUrl?.let { RtspLiveView(it, tcp = true, onStatus = { s -> status = s }) }
                ?: Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    liveStatusText(status), style = MaterialTheme.typography.bodyMedium,
                    color = if (status is LiveStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Text(stringResource(R.string.tap_to_watch), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(openFull) { Icon(Icons.Default.Fullscreen, stringResource(R.string.fullscreen)) }
        }
    }

    Text(
        stringResource(R.string.settings),
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    )
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val icons = mapOf(
            CameraSection.IMAGE to Icons.Default.Tune,
            CameraSection.VIDEO to Icons.Default.Videocam,
            CameraSection.STREAMS to Icons.Default.ViewList,
            CameraSection.NETWORK to Icons.Default.Lan,
            CameraSection.USERS to Icons.Default.People,
            CameraSection.SYSTEM to Icons.Default.AccessTime,
            CameraSection.INFO to Icons.Default.Info,
        )
        CameraSection.entries.forEachIndexed { i, sec ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
            SectionRow(icons.getValue(sec), stringResource(sec.title), stringResource(sec.desc)) { onOpenSection(sec) }
        }
    }
    vm.login?.let {
        Text(
            stringResource(R.string.connected_as, it.user),
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionRow(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title) },
        supportingContent = { Text(desc) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
    )
}

@Composable
private fun Expandable(title: String, initiallyOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TechDetails(d: LanDevice) {
    KV(stringResource(R.string.k_ip), d.ip, mono = true)
    if (d.openPorts.isEmpty() && d.client == null && d.vendor == null && d.onvif.isEmpty() && d.hostname == null && !d.isSelf) {
        Text(stringResource(R.string.silent_device_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    KV(stringResource(R.string.k_hostname), d.hostname, mono = true)
    KV(stringResource(R.string.k_brand), d.brand)
    d.client?.let { c ->
        KV(stringResource(R.string.k_netbios), listOfNotNull(c.netbiosName, c.workgroup?.let { "($it)" }).joinToString(" "), mono = true)
        KV(stringResource(R.string.k_mdns), c.mdnsName, mono = true)
        KV(stringResource(R.string.k_router_name), c.dnsName, mono = true)
        KV(stringResource(R.string.k_bonjour_name), c.serviceName)
        if (d.vendor?.model == null) KV(stringResource(R.string.k_model), c.model, mono = true)
        KV(stringResource(R.string.k_services), c.services.sorted().joinToString(", ").ifEmpty { null }, mono = true)
        KV(stringResource(R.string.k_upnp_name), c.upnpName)
        KV(stringResource(R.string.k_upnp_maker), listOfNotNull(c.upnpMaker, c.upnpModel).joinToString(" · "))
        KV(stringResource(R.string.k_upnp_type), c.upnpType, mono = true)
        KV("Server", c.upnpServer, mono = true)
        if (d.vendor?.mac == null) KV(stringResource(R.string.k_mac), c.mac, mono = true)
    }
    d.vendor?.let { v ->
        KV(stringResource(R.string.k_model), v.model, mono = true)
        KV(stringResource(R.string.k_mac), v.mac, mono = true)
        KV(stringResource(R.string.k_serial), v.serial, mono = true)
        KV(stringResource(R.string.k_firmware), v.firmware, mono = true)
        KV(stringResource(R.string.k_dev_mask), v.mask, mono = true)
        KV(stringResource(R.string.k_dev_gateway), v.gateway, mono = true)
        KV(stringResource(R.string.k_ports), listOfNotNull(v.httpPort?.let { "HTTP $it" }, v.sdkPort?.let { "SDK $it" }).joinToString(" · "), mono = true)
        v.dhcp?.let { KV("DHCP", stringResource(if (it) R.string.yes else R.string.no)) }
        if (v.activated == false) KV(stringResource(R.string.k_activation), stringResource(R.string.not_activated))
        KV(stringResource(R.string.k_found_by), v.protocol, mono = true)
    }
    KV(stringResource(R.string.k_onvif_name), d.onvifName)
    KV(stringResource(R.string.k_hardware), d.onvifHardware, mono = true)
    KV(stringResource(R.string.k_location), d.onvif.firstNotNullOfOrNull { it.location })
    KV(stringResource(R.string.k_onvif_url), d.onvifXAddr, mono = true)
    d.http.forEach { h ->
        KV("HTTP :${h.port}", listOfNotNull(h.status?.toString(), h.server, h.title, h.realm?.let { "realm=$it" }).joinToString(" · "), mono = true)
    }
    d.rtsp?.let { r ->
        val st = stringResource(if (r.needsAuth) R.string.rtsp_auth_required else R.string.rtsp_open)
        KV("RTSP :${r.port}", listOfNotNull(r.server, st, r.realm?.let { "realm=$it" }).joinToString(" · "))
    }
    if (d.openPorts.isNotEmpty()) {
        Text(stringResource(R.string.open_ports), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            d.openPorts.sorted().forEach { p -> AssistChip({}, label = { Text("$p ${Ports.NAMES[p] ?: ""}") }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RtspSection(ip: String, brand: String?, vm: AppViewModel, onPlay: (String, String?) -> Unit) {
    val saved = remember(ip) { vm.creds.get(ip) }
    var user by rememberSaveable(ip, "rtsp") { mutableStateOf(saved?.user ?: "admin") }
    var pass by rememberSaveable(ip, "rtsp") { mutableStateOf(saved?.password ?: "") }
    val templates = remember(brand) { RtspTemplates.forBrand(brand) }
    var idx by rememberSaveable(ip) { mutableStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    val t = templates[idx]
    var custom by rememberSaveable(ip, idx, user, pass) { mutableStateOf(RtspTemplates.build(ip, t, user, pass)) }

    Text(stringResource(R.string.rtsp_card_hint), style = MaterialTheme.typography.bodySmall)
    ExposedDropdownMenuBox(expanded, { expanded = it }) {
        OutlinedTextField(
            "${t.brand} — ${t.label}", {}, readOnly = true, label = { Text(stringResource(R.string.template)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded, { expanded = false }) {
            templates.forEachIndexed { i, tt ->
                DropdownMenuItem(text = { Text("${tt.brand} — ${tt.label}") }, onClick = { idx = i; expanded = false })
            }
        }
    }
    LtrField(user, { user = it }, stringResource(R.string.username))
    PasswordField(pass, { pass = it })
    LtrField(custom, { custom = it }, stringResource(R.string.rtsp_url), singleLine = false)
    OutlinedButton({ onPlay(custom.trim(), null) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.play)) }
}

/** The phone's network, for screens deep in the tree. */
val LocalNet = androidx.compose.runtime.staticCompositionLocalOf<com.scancamera.app.net.WifiNetworkInfo?> { null }

/** True when [ip] is outside the phone's own subnet (found by broadcast discovery only). */
fun isOtherRange(ip: String, net: com.scancamera.app.net.WifiNetworkInfo?): Boolean {
    val me = net?.ip ?: return false
    val prefix = net.prefix ?: return false
    return !com.scancamera.app.net.Ipv4.sameSubnet(ip, me, prefix)
}

@Composable
private fun OtherRangeCard(d: LanDevice, net: com.scancamera.app.net.WifiNetworkInfo?) {
    androidx.compose.material3.ElevatedCard(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        colors = androidx.compose.material3.CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.other_range_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.other_range_body, d.ip, net?.networkAddress ?: "?"))
            val suggestion = net?.ip?.let { me -> d.vendor?.mask?.let { m -> phoneIpSuggestion(d.ip, m, me) } }
            Text(
                stringResource(R.string.other_range_fix, suggestion ?: "—", d.vendor?.mask ?: "255.255.255.0"),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** A free-looking address in the device's own range for a temporary static IP on the phone. */
private fun phoneIpSuggestion(deviceIp: String, mask: String, phoneIp: String): String? = runCatching {
    val m = com.scancamera.app.net.Ipv4.toLong(mask)
    val net = com.scancamera.app.net.Ipv4.toLong(deviceIp) and m
    val host = com.scancamera.app.net.Ipv4.toLong(phoneIp) and m.inv() and 0xFFFFFFFFL
    val dev = com.scancamera.app.net.Ipv4.toLong(deviceIp)
    var cand = net or (if (host in 2..253) host else 200)
    if (cand == dev) cand = net or 201
    com.scancamera.app.net.Ipv4.toString(cand)
}.getOrNull()
