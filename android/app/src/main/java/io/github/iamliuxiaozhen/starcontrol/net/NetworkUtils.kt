package io.github.iamliuxiaozhen.starcontrol.net

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Small helpers around [NetworkInterface] that keep Android-specific code out of the client. */
object NetworkUtils {

    /** Subnet broadcast addresses (e.g. 192.168.1.255) for every up IPv4 interface. */
    fun directedBroadcasts(): List<InetAddress> {
        val result = mutableListOf<InetAddress>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Exception) {
            return result
        }
        for (nic in interfaces) {
            if (!nic.isUp || nic.isLoopback) continue
            for (address in nic.interfaceAddresses) {
                val ip = address.address
                if (ip !is Inet4Address) continue
                val broadcast = address.broadcast ?: continue
                result += broadcast
            }
        }
        return result.distinct()
    }
}
