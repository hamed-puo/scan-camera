package com.scancamera.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.scancamera.app.R
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.Ports
import com.scancamera.app.rtsp.RtspTemplates

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceScreen(vm: AppViewModel, ip: String, onBack: () -> Unit, onOnvifConnected: () -> Unit, onPlay: (String) -> Unit) {
    val scan by vm.scan.collectAsState()
    val d = scan.devices[ip] ?: LanDevice(ip)
    val onvif by vm.onvif.collectAsState()
    val saved = remember(ip) { vm.creds.get(ip) }
    val ctx = LocalContext.current

    var user by rememberSaveable(ip) { mutableStateOf(saved?.user ?: "admin") }
    var pass by rememberSaveable(ip) { mutableStateOf(saved?.password ?: "") }
    var url by rememberSaveable(ip) { mutableStateOf(vm.defaultOnvifUrl(ip)) }
    var remember by rememberSaveable(ip) { mutableStateOf(saved != null) }

    LaunchedEffect(onvif?.connected, onvif?.ip) {
        if (onvif?.connected == true && onvif?.ip == ip) onOnvifConnected()
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(d.onvifName ?: d.brand ?: ip) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            SectionCard(stringResource(R.string.device)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(kindIcon(d.kind), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("  " + kindLabel(d.kind), style = MaterialTheme.typography.titleSmall)
                }
                KV(stringResource(R.string.k_ip), d.ip, mono = true)
                KV(stringResource(R.string.k_hostname), d.hostname, mono = true)
                KV(stringResource(R.string.k_brand), d.brand)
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
                d.webPort?.let { p ->
                    OutlinedButton({
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip" + if (p == 80) "" else ":$p")))
                    }) { Text(stringResource(R.string.open_web, p)) }
                }
            }

            SectionCard(stringResource(R.string.onvif_login)) {
                Text(stringResource(R.string.onvif_login_hint), style = MaterialTheme.typography.bodySmall)
                LtrField(user, { user = it }, stringResource(R.string.username))
                PasswordField(pass, { pass = it })
                LtrField(url, { url = it }, stringResource(R.string.onvif_service_url))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(remember, { remember = it }); Text(stringResource(R.string.remember))
                }
                val busy = onvif?.connecting == true && onvif?.ip == ip
                Button({ vm.connectOnvif(ip, user, pass, url, remember) }, enabled = !busy) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.connect))
                }
                onvif?.takeIf { it.ip == ip }?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }

            RtspCard(ip, d.brand, user, pass, onPlay)
            Gap(24)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RtspCard(ip: String, brand: String?, user: String, pass: String, onPlay: (String) -> Unit) {
    val templates = remember(brand) { RtspTemplates.forBrand(brand) }
    var idx by rememberSaveable(ip) { mutableStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    val t = templates[idx]
    var custom by rememberSaveable(ip, idx, user, pass) { mutableStateOf(RtspTemplates.build(ip, t, user, pass)) }

    SectionCard(stringResource(R.string.rtsp_card)) {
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
        LtrField(custom, { custom = it }, stringResource(R.string.rtsp_url), singleLine = false)
        Button({ onPlay(custom.trim()) }) { Text(stringResource(R.string.play)) }
    }
}
