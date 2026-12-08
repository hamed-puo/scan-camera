package com.scancamera.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scancamera.app.data.CredentialStore
import com.scancamera.app.data.SavedLogin
import com.scancamera.app.net.Ipv4
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.LanScanner
import com.scancamera.app.net.ScanEvent
import com.scancamera.app.net.WifiInfoReader
import com.scancamera.app.net.WifiNetworkInfo
import com.scancamera.app.onvif.DateTimeInfo
import com.scancamera.app.onvif.DeviceInfo
import com.scancamera.app.onvif.DnsInfo
import com.scancamera.app.onvif.EncoderOptions
import com.scancamera.app.onvif.HostnameInfo
import com.scancamera.app.onvif.ImagingOptions
import com.scancamera.app.onvif.ImagingSettings
import com.scancamera.app.onvif.MediaProfile
import com.scancamera.app.onvif.NetInterface
import com.scancamera.app.onvif.NetProtocol
import com.scancamera.app.onvif.NtpInfo
import com.scancamera.app.onvif.OnvifAuthException
import com.scancamera.app.onvif.OnvifClient
import com.scancamera.app.onvif.OnvifUser
import com.scancamera.app.onvif.ServiceUrls
import com.scancamera.app.rtsp.RtspTemplates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ScanUi(
    val running: Boolean = false,
    val phase: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val devices: Map<String, LanDevice> = emptyMap(),
)

data class OnvifUi(
    val ip: String,
    val connecting: Boolean = false,
    val busy: String? = null,
    val error: String? = null,
    val message: String? = null,
    val connected: Boolean = false,
    val info: DeviceInfo? = null,
    val dateTime: DateTimeInfo? = null,
    val urls: ServiceUrls? = null,
    val profiles: List<MediaProfile> = emptyList(),
    val interfaces: List<NetInterface>? = null,
    val hostname: HostnameInfo? = null,
    val dns: DnsInfo? = null,
    val ntp: NtpInfo? = null,
    val gateway: List<String>? = null,
    val protocols: List<NetProtocol>? = null,
    val users: List<OnvifUser>? = null,
    val encoderOptions: Map<String, EncoderOptions> = emptyMap(),
    val imaging: Map<String, ImagingSettings> = emptyMap(),
    val imagingOptions: Map<String, ImagingOptions> = emptyMap(),
    val snapshot: Bitmap? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val net = MutableStateFlow<WifiNetworkInfo?>(null)
    val scan = MutableStateFlow(ScanUi())
    val onvif = MutableStateFlow<OnvifUi?>(null)
    val creds = CredentialStore(app)

    private var scanJob: Job? = null
    private var client: OnvifClient? = null
    private var login: SavedLogin? = null
    private val ctx: Context get() = getApplication()

    init { refreshNetwork() }

    fun refreshNetwork() {
        val info = WifiInfoReader.read(ctx)
        net.value = info
        // Route every socket of this app over Wi-Fi, even if Wi-Fi has no internet
        // (typical for camera-only networks) and Android would prefer mobile data.
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(info?.network) }
    }

    fun startScan() {
        refreshNetwork()
        val n = net.value ?: return
        val ip = n.ip ?: return
        val hosts = Ipv4.hostsToScan(ip, n.prefix ?: 24)
        scanJob?.cancel()
        scan.value = ScanUi(running = true, phase = "Starting…", total = hosts.size)
        scanJob = viewModelScope.launch {
            val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
            val lock = wm.createMulticastLock("onvif-discovery").apply { setReferenceCounted(false); acquire() }
            try {
                LanScanner().scan(hosts, ip, n.gateway) { ev ->
                    when (ev) {
                        is ScanEvent.Phase -> scan.update { it.copy(phase = ev.text) }
                        is ScanEvent.Progress -> scan.update { it.copy(done = ev.done, total = ev.total) }
                        is ScanEvent.Update -> scan.update { it.copy(devices = it.devices + (ev.device.ip to ev.device)) }
                    }
                }
            } finally {
                runCatching { lock.release() }
                scan.update { it.copy(running = false, phase = if (it.phase == "Done") null else it.phase) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scan.update { it.copy(running = false, phase = "Stopped") }
    }

    fun device(ip: String): LanDevice? = scan.value.devices[ip]

    // ------------------------------------------------------------------ ONVIF

    fun defaultOnvifUrl(ip: String): String =
        device(ip)?.onvifXAddr ?: creds.get(ip)?.onvifUrl ?: run {
            // Without WS-Discovery, guess from open ports (ONVIF usually lives on the web port).
            val open = device(ip)?.openPorts.orEmpty()
            val port = listOf(80, 8899, 2020, 8080, 8000, 5000).firstOrNull { it in open } ?: 80
            "http://$ip${if (port == 80) "" else ":$port"}/onvif/device_service"
        }

    fun connectOnvif(ip: String, user: String, pass: String, url: String, remember: Boolean) {
        val c = OnvifClient(ip, url.trim(), user.trim(), pass)
        onvif.value = OnvifUi(ip, connecting = true)
        viewModelScope.launch {
            try {
                val (dt, info, urls, profiles) = withContext(Dispatchers.IO) {
                    val dt = runCatching { c.getSystemDateAndTime() }.getOrNull()
                    val info = c.getDeviceInformation()
                    val urls = c.loadServiceUrls()
                    val profiles = runCatching { c.getProfiles() }.getOrDefault(emptyList())
                    Quad(dt, info, urls, profiles)
                }
                client = c
                login = SavedLogin(user.trim(), pass, url.trim())
                if (remember) creds.save(ip, login!!) else creds.forget(ip)
                onvif.value = OnvifUi(ip, connected = true, info = info, dateTime = dt, urls = urls, profiles = profiles)
            } catch (e: Exception) {
                val msg = when (e) {
                    is OnvifAuthException -> "Wrong username/password, or this user has no ONVIF rights. (${e.message})"
                    is java.net.ConnectException, is java.net.SocketTimeoutException ->
                        "Cannot reach ONVIF service at $url. Is ONVIF enabled on the device? Try port 80, 8000, 8080, 2020 or 8899."
                    else -> e.message ?: e.javaClass.simpleName
                }
                onvif.value = OnvifUi(ip, error = msg)
            }
        }
    }

    fun disconnectOnvif() {
        client = null
        onvif.value = null
    }

    private fun op(label: String, success: String? = null, block: suspend (OnvifClient) -> Unit) {
        val c = client ?: return
        onvif.update { it?.copy(busy = label, message = null) }
        viewModelScope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { block(c) } }
            onvif.update {
                it?.copy(
                    busy = null,
                    message = r.exceptionOrNull()?.let { e -> "$label failed: ${e.message ?: e.javaClass.simpleName}" } ?: success,
                )
            }
        }
    }

    fun clearMessage() = onvif.update { it?.copy(message = null) }

    fun loadNetwork() = op("Loading network settings") { c ->
        val ifs = runCatching { c.getNetworkInterfaces() }.getOrNull()
        val host = runCatching { c.getHostname() }.getOrNull()
        val dns = runCatching { c.getDns() }.getOrNull()
        val ntp = runCatching { c.getNtp() }.getOrNull()
        val gw = runCatching { c.getGateway() }.getOrNull()
        val pr = runCatching { c.getProtocols() }.getOrNull()
        onvif.update { it?.copy(interfaces = ifs, hostname = host, dns = dns, ntp = ntp, gateway = gw, protocols = pr) }
    }

    fun loadUsers() = op("Loading users") { c -> val u = c.getUsers(); onvif.update { it?.copy(users = u) } }

    fun refreshTime() = op("Reading time") { c -> val d = c.getSystemDateAndTime(); onvif.update { it?.copy(dateTime = d) } }

    fun setHostname(name: String) = op("Set hostname", "Hostname saved") { c ->
        c.setHostname(name); val h = c.getHostname(); onvif.update { it?.copy(hostname = h) }
    }

    fun setNtp(server: String) = op("Set NTP", "NTP server saved") { c ->
        c.setNtp(server); val n = c.getNtp(); onvif.update { it?.copy(ntp = n) }
    }

    fun syncTime() = op("Sync time", "Device clock set to phone time (UTC)") { c ->
        c.syncTimeWithPhone(onvif.value?.dateTime?.timeZone)
        val d = c.getSystemDateAndTime(); onvif.update { it?.copy(dateTime = d) }
    }

    fun reboot() = op("Reboot", "Reboot command sent") { c -> c.reboot() }

    fun setUserPassword(u: OnvifUser, newPass: String) = op("Change password", "Password changed for ${u.name}") { c ->
        c.setUserPassword(u.name, newPass, u.level)
    }

    fun createUser(name: String, pass: String, level: String) = op("Create user", "User $name created") { c ->
        c.createUser(name, pass, level); val us = c.getUsers(); onvif.update { it?.copy(users = us) }
    }

    fun deleteUser(name: String) = op("Delete user", "User $name deleted") { c ->
        c.deleteUser(name); val us = c.getUsers(); onvif.update { it?.copy(users = us) }
    }

    fun reloadProfiles() = op("Loading profiles") { c -> val p = c.getProfiles(); onvif.update { it?.copy(profiles = p) } }

    fun loadEncoderOptions(p: MediaProfile) {
        val token = p.encoderToken ?: return
        op("Loading encoder options") { c ->
            val o = c.getEncoderOptions(token, p.token, p.encoding)
            onvif.update { it?.copy(encoderOptions = it.encoderOptions + (token to o)) }
        }
    }

    fun saveEncoder(p: MediaProfile, w: Int?, h: Int?, fps: Int?, bitrate: Int?, quality: Float?, gov: Int?) {
        val token = p.encoderToken ?: return
        op("Save video settings", "Video settings saved") { c ->
            c.setEncoder(token, w, h, fps, bitrate, quality, gov)
            val ps = c.getProfiles(); onvif.update { it?.copy(profiles = ps) }
        }
    }

    fun loadImaging(sourceToken: String) = op("Loading image settings") { c ->
        val s = c.getImaging(sourceToken)
        val o = runCatching { c.getImagingOptions(sourceToken) }.getOrNull()
        onvif.update {
            it?.copy(
                imaging = it.imaging + (sourceToken to s),
                imagingOptions = if (o != null) it.imagingOptions + (sourceToken to o) else it.imagingOptions,
            )
        }
    }

    fun saveImaging(sourceToken: String, s: ImagingSettings) = op("Save image settings", "Image settings saved") { c ->
        c.setImaging(sourceToken, s)
        val n = c.getImaging(sourceToken); onvif.update { it?.copy(imaging = it.imaging + (sourceToken to n)) }
    }

    fun loadSnapshot(p: MediaProfile) = op("Snapshot") { c ->
        val uri = c.getSnapshotUri(p.token) ?: error("Device returned no snapshot URI")
        val bytes = c.fetchSnapshot(uri)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Not an image")
        onvif.update { it?.copy(snapshot = bmp) }
    }

    /** Resolve the RTSP URL for a profile with credentials embedded, then hand it to [onReady]. */
    fun streamUrl(p: MediaProfile, onReady: (String) -> Unit) = op("Getting stream URL") { c ->
        val uri = c.getStreamUri(p.token) ?: error("Device returned no stream URI")
        val l = login
        val full = if (l != null && l.user.isNotEmpty()) RtspTemplates.withCredentials(uri, l.user, l.password) else uri
        withContext(Dispatchers.Main) { onReady(full) }
    }

    fun ptzMove(profileToken: String, pan: Float, tilt: Float, zoom: Float) {
        val c = client ?: return
        viewModelScope.launch(Dispatchers.IO) { runCatching { c.ptzMove(profileToken, pan, tilt, zoom) } }
    }

    fun ptzStop(profileToken: String) {
        val c = client ?: return
        viewModelScope.launch(Dispatchers.IO) { runCatching { c.ptzStop(profileToken) } }
    }

    val hasPtz get() = client?.urls?.ptz != null

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
