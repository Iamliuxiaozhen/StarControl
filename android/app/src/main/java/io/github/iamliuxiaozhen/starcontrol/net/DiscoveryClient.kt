package io.github.iamliuxiaozhen.starcontrol.net

import android.content.Context
import android.net.wifi.WifiManager
import io.github.iamliuxiaozhen.starcontrol.protocol.DiscoveredServer
import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol
import io.github.iamliuxiaozhen.starcontrol.protocol.ProtocolException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * UDP broadcast discovery (docs/PROTOCOL.md §2).
 *
 * The PC answers every probe with one JSON line carrying its control port; the sender
 * address of that packet supplies the IP.
 */
object DiscoveryClient {

    private const val TIMEOUT_MS = 1_500
    private const val READ_TIMEOUT_MS = 400

    /**
     * Sends probes to every broadcast address and collects replies for [TIMEOUT_MS].
     *
     * [context] is used only to hold a Wi-Fi multicast lock: without it many devices silently
     * drop the broadcast packets that carry the replies.
     */
    suspend fun discover(context: Context? = null): List<DiscoveredServer> = withContext(Dispatchers.IO) {
        val lock = context?.let(::acquireMulticastLock)
        try {
            discoverLocked()
        } finally {
            try { lock?.release() } catch (_: Exception) { /* lock already gone */ }
        }
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("starcontrol-discovery")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    } catch (_: Exception) {
        null
    }

    private fun discoverLocked(): List<DiscoveredServer> {
        val payload = (Protocol.DISCOVERY_PROBE + "\n").toByteArray(Charsets.UTF_8)
        val targets = broadcastTargets()
        val found = LinkedHashMap<String, DiscoveredServer>()

        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = READ_TIMEOUT_MS
            targets.forEach { address ->
                try {
                    socket.send(DatagramPacket(payload, payload.size, address, Protocol.DISCOVERY_PORT))
                } catch (_: Exception) {
                    // Some interfaces refuse broadcast; keep probing the others.
                }
            }

            val buffer = ByteArray(2048)
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                val parsed = try {
                    Protocol.decodeDiscovery(text)
                } catch (_: ProtocolException) {
                    continue
                }
                val host = packet.address?.hostAddress ?: continue
                val server = parsed.copy(host = host)
                found["$host:${server.port}"] = server
            }
        }

        return found.values.sortedBy { it.name }
    }

    private fun broadcastTargets(): List<InetAddress> {
        val addresses = mutableListOf<InetAddress>()
        try {
            addresses += InetAddress.getByName("255.255.255.255")
        } catch (_: Exception) {
            // Ignore: subnet broadcasts below still work.
        }
        NetworkUtils.directedBroadcasts().forEach { addresses += it }
        return addresses.distinct()
    }
}
