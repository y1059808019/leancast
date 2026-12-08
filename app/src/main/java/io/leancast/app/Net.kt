package io.leancast.app

import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

/** LAN address helpers for composing SSDP LOCATION and description URLs. */
object Net {

    /** First non-loopback, site-local IPv4 address, or null when offline. */
    fun lanIpv4(): String? = lanInterfaceAndIpv4()?.second

    /**
     * Best active non-loopback [NetworkInterface] that carries a site-local
     * IPv4 address, paired with that address's host string.
     *
     * Prefers physical multicast-capable LAN interfaces (`eth*`/`wlan*`) and
     * skips VPN tunnels (`tun*`/`ppp*`), virtual, and Wi-Fi Direct (`p2p*`)
     * interfaces when a real LAN interface is present.
     */
    fun lanInterfaceAndIpv4(): Pair<NetworkInterface, String>? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces()
            ?.asSequence()
            ?.filter { it.isUp && !it.isLoopback }
            ?.mapNotNull { nif ->
                val ipv4 = nif.inetAddresses.asSequence()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { it.isSiteLocalAddress }
                ipv4?.hostAddress?.let { nif to it }
            }
            ?.toList()
            .orEmpty()

        if (candidates.isEmpty()) return@runCatching null

        candidates.minByOrNull { (nif, _) -> interfaceRank(nif) }
    }.getOrNull()

    /**
     * Ensures the car head unit is in Wi-Fi client mode (hotspot off, Wi-Fi on)
     * so it can automatically join the user's phone hotspot for DLNA casting.
     */
    @Suppress("DEPRECATION")
    fun ensureWifiClientMode(context: Context) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        runCatching {
            val state = WifiManager::class.java.getMethod("getWifiApState").invoke(wifi) as? Int ?: -1
            if (state == 12 || state == 13) {
                WifiManager::class.java
                    .getMethod("setWifiApEnabled", WifiConfiguration::class.java, Boolean::class.javaPrimitiveType)
                    .invoke(wifi, null, false)
            }
        }
        runCatching {
            if (!wifi.isWifiEnabled) {
                wifi.isWifiEnabled = true
            }
        }
    }

    private fun interfaceRank(nif: NetworkInterface): Int {
        val name = nif.name.orEmpty().lowercase()
        val isTunnelOrVirtual = nif.isPointToPoint || nif.isVirtual ||
            name.startsWith("tun") || name.startsWith("tap") ||
            name.startsWith("ppp") || name.startsWith("p2p") ||
            name.startsWith("rmnet") || name.startsWith("r_rmnet") ||
            name.startsWith("ccmni") || name.startsWith("dummy")
        val isWifiOrAp = name.startsWith("wlan") || name.startsWith("ap") ||
            name.startsWith("softap") || name.startsWith("swlan")
        val multicast = runCatching { nif.supportsMulticast() }.getOrDefault(false)
        return when {
            // Car head units (e.g. BYD DiLink) keep an internal eth0 (192.168.195.x) always up;
            // always prefer Wi-Fi / SoftAP interfaces so phones on the car hotspot discover CVideos.
            !isTunnelOrVirtual && isWifiOrAp && multicast -> 0
            !isTunnelOrVirtual && isWifiOrAp -> 1
            !isTunnelOrVirtual && multicast && name.startsWith("eth") -> 2
            !isTunnelOrVirtual && multicast -> 3
            !isTunnelOrVirtual -> 4
            else -> 5
        }
    }
}
