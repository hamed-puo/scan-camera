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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
import com.scancamera.app.onvif.FloatRange2
import com.scancamera.app.onvif.ImagingSettings
import com.scancamera.app.onvif.MediaProfile
import com.scancamera.app.onvif.OnvifUser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One settings page of a logged-in camera. */
enum class CameraSection(val title: Int, val desc: Int) {
    IMAGE(R.string.tab_image, R.string.sec_image_desc),
    VIDEO(R.string.tab_video, R.string.sec_video_desc),
    STREAMS(R.string.sec_streams, R.string.sec_streams_desc),
    NETWORK(R.string.tab_network, R.string.sec_network_desc),
    USERS(R.string.users, R.string.sec_users_desc),
    SYSTEM(R.string.sec_system, R.string.sec_system_desc),
    INFO(R.string.device_information, R.string.sec_info_desc),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionScreen(vm: AppViewModel, section: CameraSection, onBack: () -> Unit, onPlay: (url: String, ptzProfile: String?) -> Unit) {
    val s by vm.onvif.collectAsState()
    val ui = s ?: return
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) {
        ui.message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }
    LaunchedEffect(section) {
        when (section) {
            CameraSection.NETWORK -> if (ui.interfaces == null) vm.loadNetwork()
            CameraSection.USERS -> if (ui.users == null) vm.loadUsers()
            else -> {}
        }
    }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(section.title))
                            Text(
                                listOfNotNull(ui.info?.manufacturer, ui.info?.model, ui.ip).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                )
                if (ui.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            when (section) {
                CameraSection.INFO -> InfoTab(ui)
                CameraSection.STREAMS -> LiveTab(vm, ui, onPlay)
                CameraSection.VIDEO -> VideoTab(vm, ui)
                CameraSection.IMAGE -> ImageTab(vm, ui)
                CameraSection.NETWORK -> NetworkTab(vm, ui)
                CameraSection.USERS -> SystemTab(vm, ui, users = true)
                CameraSection.SYSTEM -> SystemTab(vm, ui, users = false)
            }
            Gap(32)
        }
    }
}

private val dtFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private fun fmtUtc(ms: Long) = dtFmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")))

@Composable
private fun InfoTab(ui: OnvifUi) {
    SectionCard(stringResource(R.string.device_information)) {
        KV(stringResource(R.string.k_ip), ui.ip, mono = true)
        KV(stringResource(R.string.k_manufacturer), ui.info?.manufacturer)
        KV(stringResource(R.string.k_model), ui.info?.model, mono = true)
        KV(stringResource(R.string.k_firmware), ui.info?.firmware, mono = true)
        KV(stringResource(R.string.k_serial), ui.info?.serial, mono = true)
        KV(stringResource(R.string.k_hardware_id), ui.info?.hardwareId, mono = true)
    }
    SectionCard(stringResource(R.string.clock)) {
        val dt = ui.dateTime
        KV(stringResource(R.string.k_device_utc), dt?.utcMillis?.let(::fmtUtc), mono = true)
        KV(stringResource(R.string.k_phone_utc), fmtUtc(System.currentTimeMillis()), mono = true)
        KV(stringResource(R.string.k_timezone), dt?.timeZone, mono = true)
        KV(stringResource(R.string.k_mode), dt?.type)
    }
    SectionCard(stringResource(R.string.services)) {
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
        SectionCard(stringResource(R.string.profiles)) {
            Text(stringResource(R.string.no_profiles))
            OutlinedButton({ vm.reloadProfiles() }) { Text(stringResource(R.string.reload)) }
        }
        return
    }
    ui.profiles.forEach { p ->
        SectionCard(p.name) {
            KV(stringResource(R.string.k_encoding), p.summary, mono = true)
            KV(stringResource(R.string.k_token), p.token, mono = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.streamUrl(p) { url -> onPlay(url, if (p.hasPtz && ui.urls?.ptz != null) p.token else null) } }) {
                    Text(stringResource(R.string.play))
                }
                OutlinedButton({ vm.loadSnapshot(p) }) { Text(stringResource(R.string.snapshot)) }
            }
        }
    }
    ui.snapshot?.let { bmp ->
        SectionCard(stringResource(R.string.snapshot)) {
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
    if (withEnc.isEmpty()) {
        SectionCard(stringResource(R.string.video_encoder)) { Text(stringResource(R.string.no_encoder)) }
        return
    }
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
        SectionCard(stringResource(R.string.video_encoder)) {
            Dropdown(stringResource(R.string.profile), withEnc, p, { "${it.name} (${it.summary})" }) { sel = it.token }
            KV(stringResource(R.string.k_encoding), p.encoding, mono = true)
            val resOptions = (opt?.resolutions.orEmpty() + listOfNotNull(res)).distinct()
            Dropdown(stringResource(R.string.resolution), resOptions, res, { "${it.first} x ${it.second}" }) { res = it }
            NumField(stringResource(R.string.fps), fps, opt?.fps?.let { "${it.min} – ${it.max}" }) { fps = it }
            NumField(stringResource(R.string.bitrate), br, opt?.bitrate?.let { "${it.min} – ${it.max}" }) { br = it }
            NumField(stringResource(R.string.quality), q, opt?.quality?.let { "${it.min} – ${it.max}" }) { q = it }
            if (p.govLength != null) NumField(stringResource(R.string.gov), gov, opt?.gov?.let { "${it.min} – ${it.max}" }) { gov = it }
            Button({
                vm.saveEncoder(p, res?.first, res?.second, fps.toIntOrNull(), br.toIntOrNull(), q.toFloatOrNull(), gov.toIntOrNull())
            }, enabled = ui.busy == null) { Text(stringResource(R.string.save)) }
            Text(stringResource(R.string.h265_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Lowest-resolution profile of a video source: the sub stream, which is lighter for a preview. */
private fun previewProfile(profiles: List<MediaProfile>, source: String): MediaProfile? =
    profiles.filter { it.videoSourceToken == source || it.videoSourceToken == null }
        .minByOrNull { (it.width ?: Int.MAX_VALUE).toLong() * (it.height ?: 1) }

@Composable
private fun ImageTab(vm: AppViewModel, ui: OnvifUi) {
    val sources = ui.profiles.mapNotNull { it.videoSourceToken }.distinct()
    if (sources.isEmpty() || ui.urls?.imaging == null) {
        SectionCard(stringResource(R.string.tab_image)) { Text(stringResource(R.string.no_imaging)) }
        return
    }
    var src by remember { mutableStateOf(sources.first()) }
    LaunchedEffect(src) { if (ui.imaging[src] == null) vm.loadImaging(src) }

    // ---- Live preview, so changes can be judged while adjusting ----
    val pp = previewProfile(ui.profiles, src)
    var previewUrl by remember(src) { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<LiveStatus>(LiveStatus.Connecting) }
    LaunchedEffect(pp?.token) { pp?.let { vm.streamUrl(it, quiet = true) { url -> previewUrl = url } } }
    SectionCard(stringResource(R.string.live_preview) + (pp?.let { " · ${it.name}" } ?: "")) {
        previewUrl?.let { url -> RtspLiveView(url, tcp = true, onStatus = { status = it }) }
        Text(
            liveStatusText(status),
            style = MaterialTheme.typography.bodySmall,
            color = if (status is LiveStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    val cur = ui.imaging[src]
    val opt = ui.imagingOptions[src]
    SectionCard(stringResource(R.string.image_settings)) {
        if (sources.size > 1) Dropdown(stringResource(R.string.video_source), sources, src, { it }) { src = it }
        if (cur == null) { Text(stringResource(R.string.loading)); return@SectionCard }
        var instant by rememberSaveable { mutableStateOf(true) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.apply_live), Modifier.weight(1f))
            Switch(instant, { instant = it })
        }
        key(src, cur) {
            var b by remember { mutableFloatStateOf(cur.brightness ?: 0f) }
            var sat by remember { mutableFloatStateOf(cur.saturation ?: 0f) }
            var c by remember { mutableFloatStateOf(cur.contrast ?: 0f) }
            var sh by remember { mutableFloatStateOf(cur.sharpness ?: 0f) }
            var ir by remember { mutableStateOf(cur.irCut) }
            fun current() = ImagingSettings(
                cur.brightness?.let { b }, cur.saturation?.let { sat }, cur.contrast?.let { c },
                cur.sharpness?.let { sh }, cur.irCut?.let { ir },
            )
            val applyNow = { if (instant) vm.applyImagingQuiet(src, current()) }
            if (cur.brightness != null) Sl(stringResource(R.string.brightness), b, opt?.brightness, applyNow) { b = it }
            if (cur.saturation != null) Sl(stringResource(R.string.saturation), sat, opt?.saturation, applyNow) { sat = it }
            if (cur.contrast != null) Sl(stringResource(R.string.contrast), c, opt?.contrast, applyNow) { c = it }
            if (cur.sharpness != null) Sl(stringResource(R.string.sharpness), sh, opt?.sharpness, applyNow) { sh = it }
            val irModes = opt?.irCutModes?.ifEmpty { null } ?: listOf("AUTO", "ON", "OFF")
            if (cur.irCut != null) {
                Text(stringResource(R.string.ir_cut), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    irModes.forEach { m -> FilterChip(ir == m, { ir = m; applyNow() }, label = { Text(m) }) }
                }
            }
            Button({ vm.saveImaging(src, current()) }, enabled = ui.busy == null) { Text(stringResource(R.string.save)) }
        }
    }
}

@Composable
private fun Sl(label: String, v: Float, range: FloatRange2?, onDone: () -> Unit, onChange: (Float) -> Unit) {
    val r = range ?: FloatRange2(0f, 100f)
    Text("$label: ${v.toInt()}", style = MaterialTheme.typography.labelLarge)
    Slider(
        v.coerceIn(r.min, r.max), { onChange(Math.round(it).toFloat()) },
        valueRange = r.min..r.max.coerceAtLeast(r.min + 1),
        onValueChangeFinished = onDone,
    )
}

@Composable
private fun NetworkTab(vm: AppViewModel, ui: OnvifUi) {
    if (ui.interfaces == null && ui.busy != null) {
        SectionCard(stringResource(R.string.tab_network)) { Text(stringResource(R.string.loading)) }
        return
    }
    ui.interfaces.orEmpty().forEach { n ->
        SectionCard(stringResource(R.string.interface_n, n.name ?: n.token)) {
            KV(stringResource(R.string.k_mac), n.mac, mono = true)
            KV(stringResource(R.string.k_address), n.address?.let { a -> n.prefix?.let { "$a/$it" } ?: a }, mono = true)
            KV(stringResource(R.string.k_dhcp), stringResource(if (n.dhcp) R.string.on else R.string.dhcp_off))
            KV(stringResource(R.string.k_mtu), n.mtu?.toString(), mono = true)
            KV(stringResource(R.string.k_enabled), stringResource(if (n.enabled) R.string.yes else R.string.off))
        }
    }
    SectionCard(stringResource(R.string.gateway_dns)) {
        KV(stringResource(R.string.k_gateway), ui.gateway?.joinToString(", "), mono = true)
        KV(stringResource(R.string.k_dns), ui.dns?.let { (if (it.fromDhcp) "DHCP: " else "") + it.servers.joinToString(", ") }, mono = true)
    }
    SectionCard(stringResource(R.string.hostname)) {
        var h by remember(ui.hostname) { mutableStateOf(ui.hostname?.name ?: "") }
        LtrField(h, { h = it }, stringResource(R.string.hostname))
        Button({ vm.setHostname(h.trim()) }, enabled = h.isNotBlank() && ui.busy == null) { Text(stringResource(R.string.save_hostname)) }
    }
    SectionCard(stringResource(R.string.ntp)) {
        KV(stringResource(R.string.k_current), ui.ntp?.let { (if (it.fromDhcp) "DHCP: " else "") + it.servers.joinToString(", ").ifEmpty { "—" } }, mono = true)
        var ntp by remember(ui.ntp) { mutableStateOf(ui.ntp?.servers?.firstOrNull() ?: "pool.ntp.org") }
        LtrField(ntp, { ntp = it }, stringResource(R.string.ntp_server))
        Button({ vm.setNtp(ntp.trim()) }, enabled = ntp.isNotBlank() && ui.busy == null) { Text(stringResource(R.string.save_ntp)) }
    }
    ui.protocols?.takeIf { it.isNotEmpty() }?.let { ps ->
        SectionCard(stringResource(R.string.protocols)) {
            ps.forEach { KV(it.name, stringResource(if (it.enabled) R.string.on else R.string.off) + " · " + it.ports.joinToString(","), mono = true) }
        }
    }
    TextButton({ vm.loadNetwork() }, Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.reload)) }
}

@Composable
private fun SystemTab(vm: AppViewModel, ui: OnvifUi, users: Boolean) {
    var confirmReboot by remember { mutableStateOf(false) }
    var pwUser by remember { mutableStateOf<OnvifUser?>(null) }
    var delUser by remember { mutableStateOf<String?>(null) }
    var addUser by remember { mutableStateOf(false) }

    if (!users) SectionCard(stringResource(R.string.date_time)) {
        KV(stringResource(R.string.k_device_utc), ui.dateTime?.utcMillis?.let(::fmtUtc), mono = true)
        KV(stringResource(R.string.k_phone_utc), fmtUtc(System.currentTimeMillis()), mono = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.syncTime() }, enabled = ui.busy == null) { Text(stringResource(R.string.sync_time)) }
            OutlinedButton({ vm.refreshTime() }) { Text(stringResource(R.string.refresh)) }
        }
    }
    if (users) SectionCard(stringResource(R.string.users)) {
        ui.users?.forEach { u ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(u.name); Text(u.level, style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ pwUser = u }) { Text(stringResource(R.string.password)) }
                TextButton({ delUser = u.name }) { Text(stringResource(R.string.delete)) }
            }
            HorizontalDivider()
        } ?: Text(stringResource(R.string.loading))
        OutlinedButton({ addUser = true }) { Text(stringResource(R.string.add_user)) }
    }
    if (!users) SectionCard(stringResource(R.string.maintenance)) {
        Button({ confirmReboot = true }, enabled = ui.busy == null) { Text(stringResource(R.string.reboot_device)) }
    }

    if (confirmReboot) AlertDialog(
        onDismissRequest = { confirmReboot = false },
        title = { Text(stringResource(R.string.reboot_q, ui.ip)) },
        text = { Text(stringResource(R.string.reboot_hint)) },
        confirmButton = { TextButton({ confirmReboot = false; vm.reboot() }) { Text(stringResource(R.string.reboot)) } },
        dismissButton = { TextButton({ confirmReboot = false }) { Text(stringResource(R.string.cancel)) } },
    )
    delUser?.let { name ->
        AlertDialog(
            onDismissRequest = { delUser = null },
            title = { Text(stringResource(R.string.delete_user_q, name)) },
            text = { Text(stringResource(R.string.delete_user_hint)) },
            confirmButton = { TextButton({ delUser = null; vm.deleteUser(name) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ delUser = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    pwUser?.let { u ->
        var p1 by remember { mutableStateOf("") }
        var p2 by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pwUser = null },
            title = { Text(stringResource(R.string.new_password_for, u.name)) },
            text = {
                Column {
                    PasswordField(p1, { p1 = it }, label = stringResource(R.string.new_password))
                    PasswordField(p2, { p2 = it }, label = stringResource(R.string.repeat))
                    if (p2.isNotEmpty() && p1 != p2) Text(stringResource(R.string.pw_differ), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton({ pwUser = null; vm.setUserPassword(u, p1) }, enabled = p1.isNotEmpty() && p1 == p2) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ pwUser = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (addUser) {
        var n by remember { mutableStateOf("") }
        var p by remember { mutableStateOf("") }
        var level by remember { mutableStateOf("User") }
        AlertDialog(
            onDismissRequest = { addUser = false },
            title = { Text(stringResource(R.string.add_onvif_user)) },
            text = {
                Column {
                    LtrField(n, { n = it }, stringResource(R.string.username))
                    PasswordField(p, { p = it })
                    Row { listOf("Administrator", "Operator", "User").forEach { l -> FilterChip(level == l, { level = l }, label = { Text(l) }) } }
                }
            },
            confirmButton = {
                TextButton({ addUser = false; vm.createUser(n.trim(), p, level) }, enabled = n.isNotBlank() && p.isNotEmpty()) {
                    Text(stringResource(R.string.create))
                }
            },
            dismissButton = { TextButton({ addUser = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
