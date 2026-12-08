package com.scancamera.app.net

/** Pure IPv4 helpers (no Android dependencies, unit-tested). */
object Ipv4 {

    fun toLong(ip: String): Long {
        val parts = ip.trim().split(".")
        require(parts.size == 4) { "Not an IPv4 address: $ip" }
        return parts.fold(0L) { acc, p ->
            val v = p.toInt()
            require(v in 0..255) { "Not an IPv4 address: $ip" }
            (acc shl 8) or v.toLong()
        }
    }

    fun toString(v: Long): String =
        "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"

    fun isValid(ip: String): Boolean = runCatching { toLong(ip) }.isSuccess

    fun maskOf(prefix: Int): Long =
        if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL

    fun prefixToMask(prefix: Int): String = toString(maskOf(prefix))

    fun broadcastAddress(ip: String, prefix: Int): String =
        toString((toLong(ip) and maskOf(prefix)) or (maskOf(prefix).inv() and 0xFFFFFFFFL))

    fun networkAddress(ip: String, prefix: Int): String = toString(toLong(ip) and maskOf(prefix))

    fun sameSubnet(a: String, b: String, prefix: Int): Boolean =
        runCatching { (toLong(a) and maskOf(prefix)) == (toLong(b) and maskOf(prefix)) }.getOrDefault(false)

    /**
     * Host addresses to scan around [ip]. Large subnets are clamped to [minPrefix]
     * (default /22 = 1022 hosts) centred on the phone's own block, so a /16 Wi-Fi
     * does not mean 65k probes.
     */
    fun hostsToScan(ip: String, prefix: Int, minPrefix: Int = 22): List<String> {
        val p = prefix.coerceIn(0, 32).coerceAtLeast(minPrefix)
        if (p >= 31) return listOf(ip)
        val mask = maskOf(p)
        val network = toLong(ip) and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        return ((network + 1) until broadcast).map { toString(it) }
    }
}
