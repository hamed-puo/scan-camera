package com.scancamera.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scancamera.app.data.CredentialStore
import com.scancamera.app.data.SavedLogin
import com.scancamera.app.net.Ipv4
import com.scancamera.app.net.LanDevice
import com.scancamera.app.net.LanScanner
import com.scancamera.app.net.ScanEvent
import com.scancamera.app.net.ScanPhase
import com.scancamera.app.R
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
    val phase: ScanPhase? = null,
    val phaseCount: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
    val devices: Map<String, LanDevice> = emptyMap(),
    /** Whole-scan progress 0..100 across all stages (each stage owns a slice). */
    val percent: Int = 0,
)

/** Share of the whole scan each stage covers, as [start, end) percent. */
private fun ScanPhase.slice(): IntRange = when (this) {
    ScanPhase.STARTING -> 0..0
    ScanPhase.SWEEP -> 0..55
    ScanPhase.PORTS -> 55..80
    ScanPhase.ONVIF -> 80..88
    ScanPhase.IDENTIFY -> 88..100
    ScanPhase.DONE, ScanPhase.STOPPED -> 100..100
}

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
    // "<Wi-Fi connection>|<gateway>" -> modem identity (see RouterId); keys saved logins per modem.
    // Declared first: init {} below calls refreshNetwork(), which uses them.
    private val routerIds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val routerIdAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()


    val net = MutableStateFlow<WifiNetworkInfo?>(null)
    val scan = MutableStateFlow(ScanUi())

    /** Internet test of the current Wi-Fi: null = never run; steps fill in as they finish. */
    data class NetTestUi(val running: Boolean = false, val report: com.scancamera.app.net.InternetReport? = null)
    val netTest = MutableStateFlow(NetTestUi())

    data class RouterUi(val loading: Boolean = false, val info: com.scancamera.app.net.RouterInfo? = null, val gateway: String? = null)
    val router = MutableStateFlow(RouterUi())

    fun loadRouter(force: Boolean = false) {
        val n = net.value ?: return
        val gw = n.gateway ?: return
        val cur = router.value
        if (cur.loading || (!force && cur.gateway == gw && cur.info != null)) return
        router.value = RouterUi(loading = true, info = cur.info.takeIf { cur.gateway == gw }, gateway = gw)
        viewModelScope.launch(Dispatchers.IO) {
            val info = runCatching { com.scancamera.app.net.RouterInfoReader.read(gw, n.network) }.getOrNull()
            router.value = RouterUi(false, info, gw)
        }
    }

    data class WanUi(val loading: Boolean = false, val info: com.scancamera.app.net.WanInfo? = null, val simOperator: String? = null)
    val wan = MutableStateFlow(WanUi())

    fun loadWan(force: Boolean = false) {
        if (wan.value.loading || (!force && wan.value.info != null)) return
        refreshNetwork()
        val n = net.value
        val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
        val sim = runCatching {
            listOfNotNull(tm?.networkOperatorName?.ifBlank { null }, tm?.simOperatorName?.ifBlank { null }).distinct().joinToString(" / ").ifEmpty { null }
        }.getOrNull()
        wan.value = WanUi(loading = true, info = wan.value.info, simOperator = sim)
        viewModelScope.launch(Dispatchers.IO) {
            // The router's own WAN address (UPnP) tells whether port forwarding can work.
            val gw = n?.gateway
            var r = router.value.info.takeIf { router.value.gateway == gw }
            if (r == null && gw != null) {
                r = runCatching { com.scancamera.app.net.RouterInfoReader.read(gw, n.network) }.getOrNull()
                router.value = RouterUi(false, r, gw)
            }
            val info = runCatching { com.scancamera.app.net.WanInfoReader.read(n?.network, r?.wanIp, n?.vpnActive == true) }.getOrNull()
            wan.value = WanUi(false, info, sim)
        }
    }

    /** A stream played with these credentials, so they are right: remember them for the camera. */
    fun rememberRtspLogin(url: String) {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return
        val ip = u.host ?: return
        val info = u.rawUserInfo ?: return
        val user = java.net.URLDecoder.decode(info.substringBefore(':'), "UTF-8").ifEmpty { return }
        val pass = java.net.URLDecoder.decode(info.substringAfter(':', ""), "UTF-8")
        val old = creds.get(ip)
        if (old?.user == user && old.password == pass) return
        // Keep a working ONVIF login of another user (e.g. admin) instead of the video-only one.
        if (old != null && old.onvifUrl != null && old.user != user) return
        creds.save(ip, SavedLogin(user, pass, old?.onvifUrl))
    }

    fun runInternetTest() {
        if (netTest.value.running) return
        refreshNetwork()
        val n = net.value
        netTest.value = NetTestUi(running = true)
        viewModelScope.launch(Dispatchers.IO) {
            val ic = com.scancamera.app.net.InternetCheck
            var r = com.scancamera.app.net.InternetReport(null, null, null)
            r = r.copy(gateway = ic.gateway(n?.gateway, n?.network)); netTest.value = NetTestUi(true, r)
            r = r.copy(dns = ic.dns(n?.network)); netTest.value = NetTestUi(true, r)
            val (http, portal) = ic.http(n?.network)
            r = r.copy(http = http, captivePortal = portal)
            netTest.value = NetTestUi(false, r)
        }
    }
    val onvif = MutableStateFlow<OnvifUi?>(null)
    /** Logins are remembered per network (router BSSID, or Wi-Fi name + gateway), never across sites. */
    val creds = CredentialStore(app) {
        net.value?.let { CredentialStore.keysFor(it.bssid, it.ssid, it.gateway, it.prefix, it.gateway6, routerIds["${it.network}|${it.gateway}"]) } ?: emptyList()
    }

    private var scanJob: Job? = null
    private var client: OnvifClient? = null
    var login: SavedLogin? = null
        private set
    private val ctx: Context get() = getApplication()

    /**
     * Wi-Fi reconnects (roaming, DHCP renew, toggling) create a new Network object; a process
     * still bound to the old one fails every socket with ENONET. Re-bind whenever Wi-Fi changes.
     */
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNetwork()
        override fun onLost(network: Network) = refreshNetwork()
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = refreshNetwork()
    }

    init {
        OnvifClient.log = { android.util.Log.d("Onvif", it) }
        com.scancamera.app.net.VendorDiscovery.log = { android.util.Log.d("VendorDisc", it) }
        refreshNetwork()
        runCatching {
            ctx.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCallback,
            )
        }
    }

    override fun onCleared() {
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiCallback) }
    }

    fun refreshNetwork() {
        val info = WifiInfoReader.read(ctx)
        net.value = info
        val gw = info?.gateway
        val idKey = "${info?.network}|$gw"
        if (gw != null && routerIdAsked.add(idKey)) {
            viewModelScope.launch(Dispatchers.IO) {
                com.scancamera.app.net.RouterId.read(gw, info.network)?.let {
                    routerIds[idKey] = it
                    creds.version.value++ // saved-login badges may change now
                }
            }
        }
        // Route every socket of this app over Wi-Fi, even if Wi-Fi has no internet
        // (typical for camera-only networks) and Android would prefer mobile data.
        runCatching { ctx.getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(info?.network) }
    }

    private var lastScanNet: String? = null

    private fun netKey(n: WifiNetworkInfo) = listOf(n.gateway, n.prefix, n.bssid ?: n.ssid).joinToString("|")

    /** Scan on first launch and whenever the phone joins a different network. */
    fun autoScan() {
        val n = net.value ?: return
        if (n.ip != null && !scan.value.running && netKey(n) != lastScanNet) startScan()
    }

    fun startScan() {
        refreshNetwork()
        val n = net.value ?: return
        val ip = n.ip ?: return
        val hosts = Ipv4.hostsToScan(ip, n.prefix ?: 24)
        scanJob?.cancel()
        // Every scan starts from an empty list: only what answers this time is shown.
        lastScanNet = netKey(n)
        scan.value = ScanUi(running = true, phase = ScanPhase.STARTING, total = hosts.size)
        scanJob = viewModelScope.launch {
            val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
            val lock = wm.createMulticastLock("onvif-discovery").apply { setReferenceCounted(false); acquire() }
            try {
                LanScanner().scan(hosts, ip, n.gateway, n.broadcast) { ev ->
                    when (ev) {
                        is ScanEvent.Phase -> scan.update {
                            it.copy(phase = ev.phase, phaseCount = ev.count, done = 0, percent = maxOf(it.percent, ev.phase.slice().first))
                        }
                        is ScanEvent.Progress -> scan.update {
                            val s = (it.phase ?: ScanPhase.STARTING).slice()
                            val p = s.first + (s.last - s.first) * ev.done / ev.total.coerceAtLeast(1)
                            it.copy(done = ev.done, total = ev.total, percent = maxOf(it.percent, p.coerceIn(0, 100)))
                        }
                        is ScanEvent.Update -> scan.update {
                            // Later stages add facts to what earlier stages of this same scan found.
                            it.copy(devices = it.devices + (ev.device.ip to ev.device.mergedWith(it.devices[ev.device.ip])))
                        }
                    }
                }
            } finally {
                runCatching { lock.release() }
                scan.update { it.copy(running = false, phase = if (it.phase == ScanPhase.DONE) null else it.phase) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scan.update { it.copy(running = false, phase = ScanPhase.STOPPED) }
    }

    fun device(ip: String): LanDevice? = scan.value.devices[ip]

    // ------------------------------------------------------------------ ONVIF

    fun defaultOnvifUrl(ip: String): String =
        device(ip)?.onvifXAddr ?: creds.get(ip)?.onvifUrl ?: run {
            // Without WS-Discovery, guess from open ports (ONVIF usually lives on the web port).
            val open = device(ip)?.openPorts.orEmpty()
            val port = onvifPortCandidates(open).firstOrNull() ?: 80
            "http://$ip${if (port == 80) "" else ":$port"}/onvif/device_service"
        }

    /** Likely ONVIF ports, best first. XMEye/Xiongmai serve ONVIF on 8899 while 80 is their web UI. */
    private fun onvifPortCandidates(open: Set<Int>): List<Int> {
        val order = if (34567 in open || 8899 in open) listOf(8899, 80, 2020, 8080, 8000, 5000, 8081)
        else listOf(80, 8899, 2020, 8080, 8000, 5000, 8081)
        return order.filter { it in open }
    }

    /**
     * If the given URL doesn't speak ONVIF (wrong port, 404, not SOAP), probe the device's other
     * open ports with the unauthenticated GetSystemDateAndTime and return the first that answers.
     */
    private fun findWorkingOnvifUrl(ip: String, tried: String): String? {
        val path = runCatching { java.net.URI(tried).path }.getOrNull()?.takeIf { it.length > 1 } ?: "/onvif/device_service"
        val triedPort = runCatching { java.net.URI(tried).port.let { if (it == -1) 80 else it } }.getOrDefault(80)
        val open = device(ip)?.openPorts.orEmpty().ifEmpty { setOf(80, 8899, 2020, 8080, 8000) }
        for (port in onvifPortCandidates(open) - triedPort) {
            val url = "http://$ip${if (port == 80) "" else ":$port"}$path"
            val ok = runCatching { OnvifClient(ip, url, "", "", timeoutMs = 3000).getSystemDateAndTime() }.isSuccess
            if (ok) return url
        }
        return null
    }

    fun connectOnvif(ip: String, user: String, pass: String, url: String, remember: Boolean) {
        refreshNetwork()
        onvif.value = OnvifUi(ip, connecting = true)
        viewModelScope.launch {
            var c = OnvifClient(ip, url.trim(), user.trim(), pass)
            try {
                val (dt, info, urls, profiles) = withContext(Dispatchers.IO) {
                    var dt = runCatching { c.getSystemDateAndTime() }.getOrNull()
                    if (dt == null) {
                        // Unauthenticated time query failed outright: probably not the ONVIF port.
                        findWorkingOnvifUrl(ip, c.deviceUrl)?.let { found ->
                            c = OnvifClient(ip, found, user.trim(), pass)
                            dt = runCatching { c.getSystemDateAndTime() }.getOrNull()
                        }
                    }
                    val info = c.getDeviceInformation()
                    val urls = c.loadServiceUrls()
                    val profiles = runCatching { c.getProfiles() }.getOrDefault(emptyList())
                    Quad(dt, info, urls, profiles)
                }
                client = c
                login = SavedLogin(user.trim(), pass, c.deviceUrl)
                if (remember) creds.save(ip, login!!) else creds.forget(ip)
                onvif.value = OnvifUi(ip, connected = true, info = info, dateTime = dt, urls = urls, profiles = profiles)
            } catch (e: Exception) {
                val msg = when (e) {
                    is OnvifAuthException ->
                        if (e.httpRejected) str(R.string.err_auth_locked, ip) else str(R.string.err_auth, e.message ?: "")
                    is java.net.ConnectException, is java.net.SocketTimeoutException -> str(R.string.err_unreachable, url)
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

    private fun str(id: Int, vararg args: Any): String = ctx.getString(id, *args)

    private fun op(labelId: Int, success: String? = null, quiet: Boolean = false, block: suspend (OnvifClient) -> Unit) {
        val label = str(labelId)
        val c = client ?: return
        if (!quiet) onvif.update { it?.copy(busy = label, message = null) }
        viewModelScope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { block(c) } }
            onvif.update {
                it?.copy(
                    busy = if (quiet) it.busy else null,
                    message = r.exceptionOrNull()?.let { e -> str(R.string.op_failed, label, e.message ?: e.javaClass.simpleName) } ?: success,
                )
            }
        }
    }

    fun clearMessage() = onvif.update { it?.copy(message = null) }

    fun loadNetwork() = op(R.string.op_load_network) { c ->
        val ifs = runCatching { c.getNetworkInterfaces() }.getOrNull()
        val host = runCatching { c.getHostname() }.getOrNull()
        val dns = runCatching { c.getDns() }.getOrNull()
        val ntp = runCatching { c.getNtp() }.getOrNull()
        val gw = runCatching { c.getGateway() }.getOrNull()
        val pr = runCatching { c.getProtocols() }.getOrNull()
        onvif.update { it?.copy(interfaces = ifs, hostname = host, dns = dns, ntp = ntp, gateway = gw, protocols = pr) }
    }

    fun loadUsers() = op(R.string.op_load_users) { c -> val u = c.getUsers(); onvif.update { it?.copy(users = u) } }

    fun refreshTime() = op(R.string.op_read_time) { c -> val d = c.getSystemDateAndTime(); onvif.update { it?.copy(dateTime = d) } }

    fun setHostname(name: String) = op(R.string.op_set_hostname, str(R.string.ok_hostname)) { c ->
        c.setHostname(name); val h = c.getHostname(); onvif.update { it?.copy(hostname = h) }
    }

    fun setNtp(server: String) = op(R.string.op_set_ntp, str(R.string.ok_ntp)) { c ->
        c.setNtp(server); val n = c.getNtp(); onvif.update { it?.copy(ntp = n) }
    }

    fun syncTime() = op(R.string.op_sync_time, str(R.string.ok_sync_time)) { c ->
        c.syncTimeWithPhone(onvif.value?.dateTime?.timeZone)
        val d = c.getSystemDateAndTime(); onvif.update { it?.copy(dateTime = d) }
    }

    fun reboot() = op(R.string.op_reboot, str(R.string.ok_reboot)) { c -> c.reboot() }

    fun setUserPassword(u: OnvifUser, newPass: String) = op(R.string.op_change_password, str(R.string.ok_password, u.name)) { c ->
        c.setUserPassword(u.name, newPass, u.level)
    }

    fun createUser(name: String, pass: String, level: String) = op(R.string.op_create_user, str(R.string.ok_user_created, name)) { c ->
        c.createUser(name, pass, level); val us = c.getUsers(); onvif.update { it?.copy(users = us) }
    }

    fun deleteUser(name: String) = op(R.string.op_delete_user, str(R.string.ok_user_deleted, name)) { c ->
        c.deleteUser(name); val us = c.getUsers(); onvif.update { it?.copy(users = us) }
    }

    fun reloadProfiles() = op(R.string.op_load_profiles) { c -> val p = c.getProfiles(); onvif.update { it?.copy(profiles = p) } }

    fun loadEncoderOptions(p: MediaProfile) {
        val token = p.encoderToken ?: return
        op(R.string.op_load_encoder) { c ->
            val o = c.getEncoderOptions(token, p.token, p.encoding)
            onvif.update { it?.copy(encoderOptions = it.encoderOptions + (token to o)) }
        }
    }

    fun saveEncoder(p: MediaProfile, w: Int?, h: Int?, fps: Int?, bitrate: Int?, quality: Float?, gov: Int?) {
        val token = p.encoderToken ?: return
        op(R.string.op_save_video, str(R.string.ok_video)) { c ->
            c.setEncoder(token, w, h, fps, bitrate, quality, gov)
            val ps = c.getProfiles(); onvif.update { it?.copy(profiles = ps) }
        }
    }

    fun loadImaging(sourceToken: String) = op(R.string.op_load_image) { c ->
        val s = c.getImaging(sourceToken)
        val o = runCatching { c.getImagingOptions(sourceToken) }.getOrNull()
        onvif.update {
            it?.copy(
                imaging = it.imaging + (sourceToken to s),
                imagingOptions = if (o != null) it.imagingOptions + (sourceToken to o) else it.imagingOptions,
            )
        }
    }

    fun saveImaging(sourceToken: String, s: ImagingSettings) = op(R.string.op_save_image, str(R.string.ok_image)) { c ->
        c.setImaging(sourceToken, s)
        val n = c.getImaging(sourceToken); onvif.update { it?.copy(imaging = it.imaging + (sourceToken to n)) }
    }

    /** Apply without a success toast or progress bar, for live tuning while watching the preview. */
    fun applyImagingQuiet(sourceToken: String, s: ImagingSettings) = op(R.string.op_save_image, quiet = true) { c ->
        c.setImaging(sourceToken, s)
        onvif.update { it?.copy(imaging = it.imaging + (sourceToken to s)) }
    }

    fun loadSnapshot(p: MediaProfile) = op(R.string.op_snapshot) { c ->
        val uri = c.getSnapshotUri(p.token) ?: error("Device returned no snapshot URI")
        val bytes = c.fetchSnapshot(uri)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Not an image")
        onvif.update { it?.copy(snapshot = bmp) }
    }

    /** Resolve the RTSP URL for a profile with credentials embedded, then hand it to [onReady]. */
    fun streamUrl(p: MediaProfile, quiet: Boolean = false, onReady: (String) -> Unit) = op(R.string.op_stream_url, quiet = quiet) { c ->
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
