package com.scancamera.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scancamera.app.data.AppLocale
import com.scancamera.app.ui.AppViewModel
import com.scancamera.app.ui.DeviceScreen
import com.scancamera.app.ui.HomeScreen
import com.scancamera.app.ui.CameraSection
import com.scancamera.app.ui.SectionScreen
import com.scancamera.app.ui.PlayerScreen

sealed interface Screen {
    data object Home : Screen
    data class Device(val ip: String) : Screen
    data class Section(val section: CameraSection) : Screen
    data class Player(val url: String, val ptzProfile: String?) : Screen
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                val vm: AppViewModel = viewModel()
                val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
                fun push(s: Screen) { stack.add(s) }
                fun pop() {
                    val top = stack.removeAt(stack.lastIndex)
                    if (top is Screen.Device) vm.disconnectOnvif()
                }

                var hasLoc by remember { mutableStateOf(hasLocation()) }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    hasLoc = hasLocation(); vm.refreshNetwork()
                }
                val ask = { launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
                LaunchedEffect(Unit) { if (!hasLoc) ask() }

                BackHandler(enabled = stack.size > 1) { pop() }
                val netInfo by vm.net.collectAsState()
                androidx.compose.runtime.CompositionLocalProvider(com.scancamera.app.ui.LocalNet provides netInfo) {
                when (val s = stack.last()) {
                    Screen.Home -> HomeScreen(
                        vm, hasLoc, ask,
                        onOpenDevice = { push(Screen.Device(it)) },
                        onPlay = { push(Screen.Player(it, null)) },
                        currentLanguage = remember { AppLocale.current(this@MainActivity) },
                        onLanguage = { AppLocale.set(this@MainActivity, it) },
                    )
                    is Screen.Device -> DeviceScreen(
                        vm, s.ip, onBack = ::pop,
                        onOpenSection = { push(Screen.Section(it)) },
                        onPlay = { url, ptz -> push(Screen.Player(url, ptz)) },
                    )
                    is Screen.Section -> SectionScreen(vm, s.section, onBack = ::pop, onPlay = { url, ptz -> push(Screen.Player(url, ptz)) })
                    is Screen.Player -> PlayerScreen(vm, s.url, s.ptzProfile, onBack = ::pop)
                }
                }
            }
        }
    }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}
