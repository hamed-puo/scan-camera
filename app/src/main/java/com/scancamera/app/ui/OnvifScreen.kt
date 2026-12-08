package com.scancamera.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.scancamera.app.onvif.FloatRange2
import com.scancamera.app.onvif.ImagingSettings
import com.scancamera.app.onvif.OnvifUser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TABS = listOf("Info", "Live", "Video", "Image", "Network", "System")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnvifScreen(vm: AppViewModel, onBack: () -> Unit, onPlay: (url: String, ptzProfile: String?) -> Unit) {
    val s by vm.onvif.collectAsState()
    val ui = s ?: return
    var tab by rememberSaveable { mutableStateOf(0) }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) {
        ui.message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }
    LaunchedEffect(tab) {
        when (TABS[tab]) {
            "Network" -> if (ui.interfaces == null) vm.loadNetwork()
            "System" -> if (ui.users == null) vm.loadUsers()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(listOfNotNull(ui.info?.manufacturer, ui.info?.model).joinToString(" ").ifEmpty { ui.ip }) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                TABS.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
            }
            if (ui.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when (TABS[tab]) {
                    "Info" -> InfoTab(ui)
                    "Live" -> LiveTab(vm, ui, onPlay)
                    "Video" -> VideoTab(vm, ui)
                    "Image" -> ImageTab(vm, ui)
                    "Network" -> NetworkTab(vm, ui)
                    "System" -> SystemTab(vm, ui)
                }
                Gap(32)
            }
        }
    }
}

private val dtFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

@Composable
private fun InfoTab(ui: OnvifUi) {
    SectionCard("Device information") {
        KV("IP", ui.ip, mono = true)
        KV("Manufacturer", ui.info?.manufacturer)
        KV("Model", ui.info?.model)
        KV("Firmware", ui.info?.firmware)
        KV("Serial", ui.info?.serial, mono = true)
        KV("Hardware ID", ui.info?.hardwareId)
    }
    SectionCard("Clock") {
        val dt = ui.dateTime
        KV("Device (UTC)", dt?.utcMillis?.let { dtFmt.format(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC"))) })
        KV("Phone (UTC)", dtFmt.format(Instant.now().atZone(ZoneId.of("UTC"))))
        KV("Time zone", dt?.timeZone)
        KV("Mode", dt?.type)
    }
    SectionCard("Services") {
        KV("Device", ui.urls?.device, mono = true)
        KV("Media", ui.urls?.media, mono = true)
        KV("Imaging", ui.urls?.imaging, mono = true)
        KV("PTZ", ui.urls?.ptz, mono = true)
        KV("Events", ui.urls?.events, mono = true)
    }
}

@Composable
private fun LiveTab(vm: AppViewModel, ui: OnvifUi, onPlay: (String, String?) -> Unit) {
    if (ui.profiles.isEmpty()) {
        SectionCard("Profiles") {
            Text("No media profiles returned.")
            OutlinedButton({ vm.reloadProfiles() }) { Text("Reload") }
        }
        return
    }
    ui.profiles.forEach { p ->
        SectionCard(p.name) {
            Text(p.summary, style = MaterialTheme.typography.bodySmall)
            KV("Token", p.token, mono = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.streamUrl(p) { url -> onPlay(url, if (p.hasPtz && ui.urls?.ptz != null) p.token else null) } }) { Text("Play") }
                OutlinedButton({ vm.loadSnapshot(p) }) { Text("Snapshot") }
            }
        }
    }
    ui.snapshot?.let { bmp ->
        SectionCard("Snapshot") {
            Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Dropdown(label: String, options: List<T>, selected: T?, text: (T) -> String, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }) {
        OutlinedTextField(
            selected?.let(text) ?: "", {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded, { expanded = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { onSelect(o); expanded = false }) }
        }
    }
}

@Composable
private fun NumField(label: String, value: String, hint: String?, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.filter { c -> c.isDigit() || c == '.' }) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true,
        supportingText = hint?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun VideoTab(vm: AppViewModel, ui: OnvifUi) {
    val withEnc = ui.profiles.filter { it.encoderToken != null }
    if (withEnc.isEmpty()) { SectionCard("Video encoder") { Text("No encoder configurations found.") }; return }
    var sel by remember { mutableStateOf(withEnc.first().token) }
    val p = withEnc.firstOrNull { it.token == sel } ?: withEnc.first()
    LaunchedEffect(p.encoderToken) { if (ui.encoderOptions[p.encoderToken] == null) vm.loadEncoderOptions(p) }
    val opt = ui.encoderOptions[p.encoderToken]

    key(p.token, p.width, p.height, p.fps, p.bitrate, p.quality, p.govLength) {
        var res by remember { mutableStateOf(if (p.width != null && p.height != null) p.width to p.height else null) }
        var fps by remember { mutableStateOf(p.fps?.toString() ?: "") }
        var br by remember { mutableStateOf(p.bitrate?.toString() ?: "") }
        var q by remember { mutableStateOf(p.quality?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() } ?: "") }
        var gov by remember { mutableStateOf(p.govLength?.toString() ?: "") }
        SectionCard("Video encoder") {
            Dropdown("Profile", withEnc, p, { "${it.name} (${it.summary})" }) { sel = it.token }
            KV("Encoding", p.encoding)
            val resOptions = (opt?.resolutions.orEmpty() + listOfNotNull(res)).distinct()
            Dropdown("Resolution", resOptions, res, { "${it.first} x ${it.second}" }) { res = it }
            NumField("Frame rate (fps)", fps, opt?.fps?.let { "${it.min} – ${it.max}" }) { fps = it }
            NumField("Bitrate limit (kbps)", br, opt?.bitrate?.let { "${it.min} – ${it.max}" }) { br = it }
            NumField("Quality", q, opt?.quality?.let { "${it.min} – ${it.max}" }) { q = it }
            if (p.govLength != null) NumField("GOP length (I-frame interval)", gov, opt?.gov?.let { "${it.min} – ${it.max}" }) { gov = it }
            Button({
                vm.saveEncoder(p, res?.first, res?.second, fps.toIntOrNull(), br.toIntOrNull(), q.toFloatOrNull(), gov.toIntOrNull())
            }, enabled = ui.busy == null) { Text("Save") }
            Text("H.265 settings on some devices are only editable via Media2 / the web page.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ImageTab(vm: AppViewModel, ui: OnvifUi) {
    val sources = ui.profiles.mapNotNull { it.videoSourceToken }.distinct()
    if (sources.isEmpty() || ui.urls?.imaging == null) {
        SectionCard("Image") { Text("This device has no ONVIF Imaging service.") }; return
    }
    var src by remember { mutableStateOf(sources.first()) }
    LaunchedEffect(src) { if (ui.imaging[src] == null) vm.loadImaging(src) }
    val cur = ui.imaging[src]
    val opt = ui.imagingOptions[src]
    SectionCard("Image settings") {
        if (sources.size > 1) Dropdown("Video source", sources, src, { it }) { src = it }
        if (cur == null) { Text("Loading…"); return@SectionCard }
        key(src, cur) {
            var b by remember { mutableFloatStateOf(cur.brightness ?: 0f) }
            var sat by remember { mutableFloatStateOf(cur.saturation ?: 0f) }
            var c by remember { mutableFloatStateOf(cur.contrast ?: 0f) }
            var sh by remember { mutableFloatStateOf(cur.sharpness ?: 0f) }
            var ir by remember { mutableStateOf(cur.irCut) }
            if (cur.brightness != null) Sl("Brightness", b, opt?.brightness) { b = it }
            if (cur.saturation != null) Sl("Saturation", sat, opt?.saturation) { sat = it }
            if (cur.contrast != null) Sl("Contrast", c, opt?.contrast) { c = it }
            if (cur.sharpness != null) Sl("Sharpness", sh, opt?.sharpness) { sh = it }
            val irModes = opt?.irCutModes?.ifEmpty { null } ?: listOf("AUTO", "ON", "OFF")
            if (cur.irCut != null) {
                Text("IR cut filter (Day/Night)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    irModes.forEach { m -> FilterChip(ir == m, { ir = m }, label = { Text(m) }) }
                }
            }
            Button({
                vm.saveImaging(
                    src,
                    ImagingSettings(
                        cur.brightness?.let { b }, cur.saturation?.let { sat }, cur.contrast?.let { c },
                        cur.sharpness?.let { sh }, cur.irCut?.let { ir },
                    ),
                )
            }, enabled = ui.busy == null) { Text("Save") }
        }
    }
}

@Composable
private fun Sl(label: String, v: Float, range: FloatRange2?, onChange: (Float) -> Unit) {
    val r = range ?: FloatRange2(0f, 100f)
    Text("$label: ${"%.0f".format(v)}", style = MaterialTheme.typography.labelLarge)
    Slider(v.coerceIn(r.min, r.max), { onChange(Math.round(it).toFloat()) }, valueRange = r.min..r.max.coerceAtLeast(r.min + 1))
}

@Composable
private fun NetworkTab(vm: AppViewModel, ui: OnvifUi) {
    if (ui.interfaces == null && ui.busy != null) { SectionCard("Network") { Text("Loading…") }; return }
    ui.interfaces.orEmpty().forEach { n ->
        SectionCard("Interface ${n.name ?: n.token}") {
            KV("MAC", n.mac, mono = true)
            KV("Address", n.address?.let { a -> n.prefix?.let { "$a/$it" } ?: a }, mono = true)
            KV("DHCP", if (n.dhcp) "On" else "Off (static)")
            KV("MTU", n.mtu?.toString())
            KV("Enabled", n.enabled.toString())
        }
    }
    SectionCard("Gateway & DNS") {
        KV("Gateway", ui.gateway?.joinToString(", "), mono = true)
        KV("DNS", ui.dns?.let { (if (it.fromDhcp) "DHCP: " else "") + it.servers.joinToString(", ") }, mono = true)
    }
    SectionCard("Hostname") {
        var h by remember(ui.hostname) { mutableStateOf(ui.hostname?.name ?: "") }
        OutlinedTextField(h, { h = it }, Modifier.fillMaxWidth(), label = { Text("Hostname") }, singleLine = true)
        Button({ vm.setHostname(h.trim()) }, enabled = h.isNotBlank() && ui.busy == null) { Text("Save hostname") }
    }
    SectionCard("NTP") {
        KV("Current", ui.ntp?.let { (if (it.fromDhcp) "DHCP: " else "") + it.servers.joinToString(", ").ifEmpty { "—" } })
        var ntp by remember(ui.ntp) { mutableStateOf(ui.ntp?.servers?.firstOrNull() ?: "pool.ntp.org") }
        OutlinedTextField(ntp, { ntp = it }, Modifier.fillMaxWidth(), label = { Text("NTP server") }, singleLine = true)
        Button({ vm.setNtp(ntp.trim()) }, enabled = ntp.isNotBlank() && ui.busy == null) { Text("Save NTP") }
    }
    ui.protocols?.takeIf { it.isNotEmpty() }?.let { ps ->
        SectionCard("Protocols") { ps.forEach { KV(it.name, (if (it.enabled) "on" else "off") + " · ports " + it.ports.joinToString(",")) } }
    }
    TextButton({ vm.loadNetwork() }, Modifier.padding(horizontal = 12.dp)) { Text("Reload") }
}

@Composable
private fun SystemTab(vm: AppViewModel, ui: OnvifUi) {
    var confirmReboot by remember { mutableStateOf(false) }
    var pwUser by remember { mutableStateOf<OnvifUser?>(null) }
    var delUser by remember { mutableStateOf<String?>(null) }
    var addUser by remember { mutableStateOf(false) }

    SectionCard("Date & time") {
        KV("Device (UTC)", ui.dateTime?.utcMillis?.let { dtFmt.format(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC"))) })
        KV("Phone (UTC)", dtFmt.format(Instant.now().atZone(ZoneId.of("UTC"))))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.syncTime() }, enabled = ui.busy == null) { Text("Sync with phone") }
            OutlinedButton({ vm.refreshTime() }) { Text("Refresh") }
        }
    }
    SectionCard("Users") {
        ui.users?.forEach { u ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(u.name); Text(u.level, style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ pwUser = u }) { Text("Password") }
                TextButton({ delUser = u.name }) { Text("Delete") }
            }
            HorizontalDivider()
        } ?: Text("Loading…")
        OutlinedButton({ addUser = true }) { Text("Add user") }
    }
    SectionCard("Maintenance") {
        Button({ confirmReboot = true }, enabled = ui.busy == null) { Text("Reboot device") }
    }

    if (confirmReboot) AlertDialog(
        onDismissRequest = { confirmReboot = false },
        title = { Text("Reboot ${ui.ip}?") },
        text = { Text("The camera will be offline for about a minute.") },
        confirmButton = { TextButton({ confirmReboot = false; vm.reboot() }) { Text("Reboot") } },
        dismissButton = { TextButton({ confirmReboot = false }) { Text("Cancel") } },
    )
    delUser?.let { name ->
        AlertDialog(
            onDismissRequest = { delUser = null },
            title = { Text("Delete user $name?") },
            text = { Text("This cannot be undone. Don't delete the user you are logged in with.") },
            confirmButton = { TextButton({ delUser = null; vm.deleteUser(name) }) { Text("Delete") } },
            dismissButton = { TextButton({ delUser = null }) { Text("Cancel") } },
        )
    }
    pwUser?.let { u ->
        var p1 by remember { mutableStateOf("") }
        var p2 by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pwUser = null },
            title = { Text("New password for ${u.name}") },
            text = {
                Column {
                    PasswordField(p1, { p1 = it }, "New password")
                    PasswordField(p2, { p2 = it }, "Repeat")
                    if (p2.isNotEmpty() && p1 != p2) Text("Passwords differ", color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton({ pwUser = null; vm.setUserPassword(u, p1) }, enabled = p1.isNotEmpty() && p1 == p2) { Text("Save") } },
            dismissButton = { TextButton({ pwUser = null }) { Text("Cancel") } },
        )
    }
    if (addUser) {
        var n by remember { mutableStateOf("") }
        var p by remember { mutableStateOf("") }
        var level by remember { mutableStateOf("User") }
        AlertDialog(
            onDismissRequest = { addUser = false },
            title = { Text("Add ONVIF user") },
            text = {
                Column {
                    OutlinedTextField(n, { n = it }, label = { Text("Username") }, singleLine = true)
                    PasswordField(p, { p = it })
                    Row { listOf("Administrator", "Operator", "User").forEach { l -> FilterChip(level == l, { level = l }, label = { Text(l) }) } }
                }
            },
            confirmButton = { TextButton({ addUser = false; vm.createUser(n.trim(), p, level) }, enabled = n.isNotBlank() && p.isNotEmpty()) { Text("Create") } },
            dismissButton = { TextButton({ addUser = false }) { Text("Cancel") } },
        )
    }
}
