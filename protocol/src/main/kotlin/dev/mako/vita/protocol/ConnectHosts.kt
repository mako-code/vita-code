package dev.mako.vita.protocol

/** Which kind of network an address belongs to. Decides route order and which tokens may travel over plain HTTP. */
internal object Hosts {
    fun isLoopback(host: String): Boolean {
        val name = normalize(host)
        return name == "localhost" || name == "::1" || ipv4(name)?.get(0) == 127
    }

    /** Only the name and the IPv6 prefix are Tailscale's own. A bare 100.64.0.0/10 address could be any VPN. */
    fun isTailnet(host: String): Boolean {
        val name = normalize(host)
        if (name.endsWith(".ts.net")) return true
        val parts = ipv6(name) ?: return false
        return parts[0] == 0xfd7a && parts[1] == 0x115c && parts[2] == 0xa1e0
    }

    fun isSharedSpace(host: String): Boolean = ipv4(normalize(host))?.let { it[0] == 100 && it[1] in 64..127 } == true

    fun isLan(host: String): Boolean {
        val name = normalize(host)
        if (name.endsWith(".lan") || name.endsWith(".local") || name.endsWith(".localhost") || name.endsWith(".ts.net")) return true
        if (name == "home.arpa" || name.endsWith(".home.arpa") || name == "::") return true
        if ('.' !in name && ':' !in name) return true
        val v4 = ipv4(name) ?: mappedIpv4(name)
        if (v4 != null) return privateIpv4(v4)
        val first = ipv6(name)?.get(0) ?: return false
        // Unique local fc00::/7 and link local fe80::/10.
        return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
    }

    private fun normalize(host: String) = host.lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')

    private fun privateIpv4(p: IntArray) = p[0] == 0 || p[0] == 10 || p[0] == 127 ||
        (p[0] == 100 && p[1] in 64..127) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) ||
        (p[0] == 169 && p[1] == 254) || (p[0] == 198 && p[1] in 18..19)

    private fun ipv4(host: String): IntArray? {
        val parts = host.split('.').map { it.toIntOrNull() ?: return null }
        return if (parts.size == 4 && parts.all { it in 0..255 }) parts.toIntArray() else null
    }

    private fun mappedIpv4(host: String): IntArray? {
        if (!host.startsWith("::ffff:")) return null
        ipv4(host.removePrefix("::ffff:"))?.let { return it }
        val parts = ipv6(host) ?: return null
        return intArrayOf(parts[6] shr 8, parts[6] and 0xff, parts[7] shr 8, parts[7] and 0xff)
    }

    private fun ipv6(host: String): IntArray? {
        if (':' !in host) return null
        val halves = host.split("::")
        if (halves.size > 2) return null
        fun words(text: String): List<Int>? {
            if (text.isEmpty()) return emptyList()
            return text.split(':').map { word -> word.takeIf { it.length in 1..4 }?.toIntOrNull(16) ?: return null }
        }
        val head = words(halves[0]) ?: return null
        val tail = (if (halves.size == 2) words(halves[1]) else emptyList()) ?: return null
        val missing = 8 - head.size - tail.size
        if (if (halves.size == 1) missing != 0 else missing < 1) return null
        return (head + List(missing) { 0 } + tail).toIntArray()
    }
}
