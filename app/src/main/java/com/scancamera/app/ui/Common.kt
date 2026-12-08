package com.scancamera.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.scancamera.app.R
import com.scancamera.app.net.DeviceKind
import com.scancamera.app.net.ScanPhase
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun SectionCard(
    title: String, modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    content: @Composable () -> Unit,
) {
    androidx.compose.material3.Surface(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (icon != null) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.padding(end = 10.dp).size(32.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) { Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                }
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
fun KV(key: String, value: String?, mono: Boolean = false) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth()) {
        Text(key, Modifier.width(120.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer {
            // IPs, MACs and URLs stay left-to-right inside Persian (RTL) layouts.
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    textDirection = if (mono) TextDirection.Ltr else TextDirection.Content,
                    // Keep the column aligned with the layout (right in Persian) even for LTR values.
                    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
                ),
                fontFamily = if (mono) FontFamily.Monospace else null,
            )
        }
    }
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, label: String? = null) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label ?: stringResource(R.string.password)) }, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton({ show = !show }) { Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, null) }
        },
    )
}

@Composable
fun Gap(h: Int = 8) = Spacer(Modifier.padding(top = h.dp))

/** Single-line text field for technical values (URLs, IPs) that must stay left-to-right. */
@Composable
fun LtrField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, singleLine: Boolean = true) {
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = singleLine,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
    )
}

@Composable
fun kindLabel(k: DeviceKind): String = stringResource(
    when (k) {
        DeviceKind.CAMERA -> R.string.kind_camera
        DeviceKind.NVR -> R.string.kind_nvr
        DeviceKind.ROUTER -> R.string.kind_router
        DeviceKind.COMPUTER -> R.string.kind_computer
        DeviceKind.PHONE -> R.string.kind_phone
        DeviceKind.MEDIA -> R.string.kind_media
        DeviceKind.PRINTER -> R.string.kind_printer
        DeviceKind.THIS_PHONE -> R.string.kind_this_phone
        DeviceKind.UNKNOWN -> R.string.kind_unknown
    },
)

@Composable
fun phaseText(p: ScanPhase?, count: Int): String? = when (p) {
    null, ScanPhase.DONE -> null
    ScanPhase.STARTING -> stringResource(R.string.phase_starting)
    ScanPhase.SWEEP -> stringResource(R.string.phase_sweep, count)
    ScanPhase.PORTS -> stringResource(R.string.phase_ports, count)
    ScanPhase.ONVIF -> stringResource(R.string.phase_onvif)
    ScanPhase.IDENTIFY -> stringResource(R.string.phase_identify)
    ScanPhase.STOPPED -> stringResource(R.string.phase_stopped)
}
