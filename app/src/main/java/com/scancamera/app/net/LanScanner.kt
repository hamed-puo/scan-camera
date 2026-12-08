package com.scancamera.app.net

import com.scancamera.app.onvif.ProbeMatch
import com.scancamera.app.onvif.WsDiscovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class LanDevice(
    val ip: String,
    val hostname: String? = null,
    val openPorts: Set<Int> = emptySet(),
    val http: List<HttpBanner> = emptyList(),
    val rtsp: RtspBanner? = null,
    val onvif: List<ProbeMatch> = emptyList(),
    val brand: String? = null,
    val kind: DeviceKind = DeviceKind.UNKNOWN,
    val isSelf: Boolean = false,
    val isGateway: Boolean = false,
    /** Answer to a brand discovery protocol (SADP / DHIP / XM): MAC, model, serial, its own netmask. */
    val vendor: VendorInfo? = null,
    /** NetBIOS / mDNS / UPnP self-description. */
    val client: ClientInfo? = null,
) {
    val mac get() = vendor?.mac ?: client?.mac
    val isCameraLike get() = kind == DeviceKind.CAMERA || kind == DeviceKind.NVR
    val onvifName get() = onvif.firstNotNullOfOrNull { it.name }
    val onvifHardware get() = onvif.firstNotNullOfOrNull { it.hardware }
    val onvifXAddr get() = onvif.firstNotNullOfOrNull { WsDiscovery.bestXAddr(it) }
    val webPort get() = http.firstOrNull()?.port ?: listOf(80, 8080, 81, 88).firstOrNull { it in openPorts }

    /** Combines a fresh (possibly partial) scan result with what an earlier scan already knew. */
    fun mergedWith(old: LanDevice?, unionPorts: Boolean = true): LanDevice = if (old == null) this else copy(
        hostname = hostname ?: old.hostname,
        openPorts = if (unionPorts) openPorts + old.openPorts else openPorts,
        http = http.ifEmpty { old.http },
        rtsp = rtsp ?: old.rtsp,
        onvif = onvif.ifEmpty { old.onvif },
        vendor = vendor ?: old.vendor,
        client = client?.merge(old.client) ?: old.client,
    ).reclassify()

    fun reclassify(): LanDevice {
        val names = listOfNotNull(hostname, client?.mdnsName, client?.netbiosName, client?.upnpName,
            client?.upnpMaker, client?.upnpModel, client?.upnpServer).joinToString(" ")
        val b = vendor?.brand ?: BrandGuess.brand(onvif, http, rtsp, openPorts, names.ifEmpty { null })
        val k = BrandGuess.kind(isSelf, isGateway, onvif, http, rtsp, openPorts, b, vendor?.model, client, names)
        return copy(brand = b, kind = k)
    }
}

enum class ScanPhase { STARTING, SWEEP, PORTS, ONVIF, IDENTIFY, DONE, STOPPED }

sealed interface ScanEvent {
    data class Phase(val phase: ScanPhase, val count: Int = 0) : ScanEvent
    data class Progress(val done: Int, val total: Int) : ScanEvent
    data class Update(val device: LanDevice) : ScanEvent
}

/**
 * Three phases: TCP connect sweep (alive hosts + open ports), WS-Discovery,
 * then banner grabbing / reverse DNS for alive hosts. All sockets go over
 * Wi-Fi because the process is bound to the Wi-Fi network by the caller.
 */
class LanScanner(
    private val connectTimeoutMs: Int = 450,
    private val parallelism: Int = 160,
) {
    suspend fun scan(
        hosts: List<String>, selfIp: String?, gateway: String?, broadcast: String?,
        emit: suspend (ScanEvent) -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            val devices = LinkedHashMap<String, LanDevice>()
            suspend fun put(d: LanDevice) {
                val r = d.reclassify()
                synchronized(devices) { devices[r.ip] = r }
                emit(ScanEvent.Update(r))
            }
            selfIp?.let { put(LanDevice(it, isSelf = true)) }

            // ---- Phase 1: port sweep ----
            emit(ScanEvent.Phase(ScanPhase.SWEEP, hosts.size))
            val sem = Semaphore(parallelism)
            // 1a: fast liveness sweep (a few common ports + ICMP/echo) over every address.
            // Progress counts individual probes: hosts all finish together at the end, probes don't.
            val sweepTotal = hosts.size * (Ports.QUICK.size + 1)
            val sweepDone = AtomicInteger()
            suspend fun sweepTick() {
                val n = sweepDone.incrementAndGet()
                if (n % 40 == 0) emit(ScanEvent.Progress(n, sweepTotal))
            }
            val found = java.util.concurrent.ConcurrentHashMap<String, MutableSet<Int>>()
            coroutineScope {
                hosts.filter { it != selfIp }.map { ip ->
                    async {
                        val open = java.util.Collections.synchronizedSet(HashSet<Int>())
                        val states = (Ports.QUICK.map { port ->
                            async {
                                sem.withPermit { coroutineContext.ensureActive(); probe(ip, port).also { if (it == PortState.OPEN) open += port } }
                                    .also { sweepTick() }
                            }
                        } + async {
                            sem.withPermit {
                                if (runCatching { InetAddress.getByName(ip).isReachable(700) }.getOrDefault(false)) PortState.CLOSED else PortState.FILTERED
                            }.also { sweepTick() }
                        }).awaitAll()
                        if (states.any { it != PortState.FILTERED } || ip == gateway) {
                            found[ip] = open
                            put(LanDevice(ip, openPorts = open.toSet(), isGateway = ip == gateway))
                        }
                    }
                }.awaitAll()
            }
            emit(ScanEvent.Progress(sweepTotal, sweepTotal))

            // 1b: full port list, only on hosts that answered.
            emit(ScanEvent.Phase(ScanPhase.PORTS, found.size))
            val portsDone = AtomicInteger()
            val portsTotal = found.values.sumOf { open -> Ports.SCAN.count { it !in open } }
            coroutineScope {
                found.map { (ip, open) ->
                    async {
                        // Re-check the quick ports too, and retry timeouts once: busy DVRs drop some SYNs.
                        Ports.SCAN.filter { it !in open }.map { port ->
                            async {
                                sem.withPermit {
                                    var st = probe(ip, port)
                                    if (st == PortState.FILTERED) st = probe(ip, port, connectTimeoutMs * 2)
                                    if (st == PortState.OPEN) open += port
                                }
                                val n = portsDone.incrementAndGet()
                                if (n % 20 == 0) emit(ScanEvent.Progress(n, portsTotal))
                            }
                        }.awaitAll()
                        val cur = synchronized(devices) { devices[ip] } ?: LanDevice(ip, isGateway = ip == gateway)
                        put(cur.copy(openPorts = open.toSet()))
                    }
                }.awaitAll()
            }

            // ---- Phase 2: ONVIF WS-Discovery ----
            emit(ScanEvent.Phase(ScanPhase.ONVIF))
            val alive = synchronized(devices) { devices.keys.filter { it != selfIp } }
            // Brand protocols run alongside: they also find devices whose IP is in another range.
            val (matches, vendors) = coroutineScope {
                val ws = async { runCatching { WsDiscovery.discover(alive) }.getOrDefault(emptyMap()) }
                val vd = async { runCatching { VendorDiscovery.discover(listOfNotNull(broadcast)) }.getOrDefault(emptyMap()) }
                ws.await() to vd.await()
            }
            for ((ip, v) in vendors) {
                if (ip == selfIp) continue
                val cur = synchronized(devices) { devices[ip] } ?: LanDevice(ip, isGateway = ip == gateway)
                put(cur.copy(vendor = v))
            }
            for ((ip, m) in matches) {
                if (ip == selfIp) continue
                val cur = synchronized(devices) { devices[ip] } ?: LanDevice(ip, isGateway = ip == gateway)
                put(cur.copy(onvif = m))
            }

            // ---- Phase 3: fingerprint ----
            emit(ScanEvent.Phase(ScanPhase.IDENTIFY))
            // Only addresses in our own subnet: TCP to another range would just time out.
            val inRange = hosts.toHashSet()
            val targets = synchronized(devices) { devices.values.filter { !it.isSelf && it.ip in inRange }.toList() }
            // Names (NetBIOS / mDNS / UPnP) run alongside the banner grabbing below.
            val names = async { runCatching { ClientId.discover(targets.map { it.ip }) }.getOrDefault(emptyMap()) }
            val idDone = AtomicInteger()
            coroutineScope {
                targets.map { d ->
                    async {
                        val httpPorts = Ports.HTTP.filter { it in d.openPorts }.take(2)
                        val http = httpPorts.mapNotNull { p -> sem.withPermit { Banner.http(d.ip, p) } }
                        val rtspPort = Ports.RTSP_PORTS.firstOrNull { it in d.openPorts }
                        val rtsp = rtspPort?.let { p -> sem.withPermit { Banner.rtsp(d.ip, p) } }
                        val host = reverseDns(d.ip)
                        val cur = synchronized(devices) { devices[d.ip] } ?: d
                        put(cur.copy(http = http, rtsp = rtsp, hostname = host))
                        emit(ScanEvent.Progress(idDone.incrementAndGet(), targets.size))
                    }
                }.awaitAll()
            }
            for ((ip, c) in names.await()) {
                val cur = synchronized(devices) { devices[ip] } ?: continue
                put(cur.copy(client = c.merge(cur.client)))
            }
            emit(ScanEvent.Phase(ScanPhase.DONE))
        }

    private enum class PortState { OPEN, CLOSED, FILTERED }

    private fun probe(ip: String, port: Int, timeoutMs: Int = connectTimeoutMs): PortState = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
        PortState.OPEN
    } catch (e: ConnectException) {
        // ECONNREFUSED = host answered with RST, so it is alive. EHOSTUNREACH etc. = nothing there.
        if (e.message?.contains("ECONNREFUSED") == true || e.message?.contains("refused", true) == true) PortState.CLOSED
        else PortState.FILTERED
    } catch (_: Exception) {
        PortState.FILTERED
    }

    /** Reverse DNS can block for many seconds; run it on a detached pool and stop waiting after 2.5 s. */
    private fun reverseDns(ip: String): String? = runCatching {
        dnsPool.submit<String?> { InetAddress.getByName(ip).canonicalHostName?.takeIf { it != ip } }
            .get(2500, TimeUnit.MILLISECONDS)
    }.getOrNull()

    private companion object {
        val dnsPool: java.util.concurrent.ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "rdns").apply { isDaemon = true } }
    }
}
