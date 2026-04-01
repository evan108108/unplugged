package com.unplugged.network

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Utility to find the hotspot IP address for binding servers.
 */
object NetworkBinder {

    /** Common hotspot interface names on Android */
    private val HOTSPOT_INTERFACES = listOf("ap0", "swlan0", "wlan1", "softap0")

    /** Common hotspot gateway IPs */
    private val FALLBACK_IPS = listOf("192.168.43.1", "192.168.49.1", "10.204.0.1")

    /**
     * Find the hotspot interface IP address.
     * Returns the first IPv4 address on a known hotspot interface,
     * or a fallback if no hotspot interface is found.
     */
    fun getHotspotIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return FALLBACK_IPS.first()
            for (iface in interfaces) {
                if (HOTSPOT_INTERFACES.any { iface.name.startsWith(it) }) {
                    for (addr in iface.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: continue
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return FALLBACK_IPS.first()
    }

    /**
     * Get the gateway IP of the currently connected WiFi network.
     * Used to find the Tuya device IP when connected to its AP.
     */
    fun getWifiGateway(dhcpInfo: android.net.DhcpInfo?): String {
        if (dhcpInfo == null) return "192.168.175.1"
        val ip = dhcpInfo.gateway
        return "${ip and 0xFF}.${ip shr 8 and 0xFF}.${ip shr 16 and 0xFF}.${ip shr 24 and 0xFF}"
    }
}
