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
import androidx.compose.ui.unit.dp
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
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            SectionCard("Device") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(kindIcon(d.kind), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("  ${d.kind.label}", style = MaterialTheme.typography.titleSmall)
                }
                KV("IP", d.ip, mono = true)
                KV("Hostname", d.hostname)
                KV("Brand (guess)", d.brand)
                KV("ONVIF name", d.onvifName)
                KV("Hardware", d.onvifHardware)
                KV("Location", d.onvif.firstNotNullOfOrNull { it.location })
                KV("ONVIF URL", d.onvifXAddr, mono = true)
                d.http.forEach { h ->
                    KV("HTTP :${h.port}", listOfNotNull(h.status?.toString(), h.server, h.title, h.realm?.let { "realm=$it" }).joinToString(" · "))
                }
                d.rtsp?.let { r ->
                    KV("RTSP :${r.port}", listOfNotNull(r.server, if (r.needsAuth) "auth required" else "open", r.realm?.let { "realm=$it" }).joinToString(" · "))
                }
                if (d.openPorts.isNotEmpty()) {
                    Text("Open ports", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.openPorts.sorted().forEach { p -> AssistChip({}, label = { Text("$p ${Ports.NAMES[p] ?: ""}") }) }
                    }
                }
                d.webPort?.let { p ->
                    OutlinedButton({
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip" + if (p == 80) "" else ":$p")))
                    }) { Text("Open web page (:$p)") }
                }
            }

            SectionCard("ONVIF login") {
                Text(
                    "Uses only the credentials you enter. Some brands need ONVIF enabled and a separate ONVIF user in the camera's web page.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true)
                PasswordField(pass, { pass = it })
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("ONVIF device service URL") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(remember, { remember = it }); Text("Remember on this phone")
                }
                val busy = onvif?.connecting == true && onvif?.ip == ip
                Button({ vm.connectOnvif(ip, user, pass, url, remember) }, enabled = !busy) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Connect")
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

    SectionCard("RTSP live view (without ONVIF)") {
        Text("Pick your brand's URL pattern, or edit the URL directly. Uses the username/password above.", style = MaterialTheme.typography.bodySmall)
        ExposedDropdownMenuBox(expanded, { expanded = it }) {
            OutlinedTextField(
                "${t.brand} — ${t.label}", {}, readOnly = true, label = { Text("Template") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
            )
            ExposedDropdownMenu(expanded, { expanded = false }) {
                templates.forEachIndexed { i, tt ->
                    DropdownMenuItem(text = { Text("${tt.brand} — ${tt.label}") }, onClick = { idx = i; expanded = false })
                }
            }
        }
        OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(), label = { Text("RTSP URL") })
        Button({ onPlay(custom.trim()) }) { Text("Play") }
    }
}
