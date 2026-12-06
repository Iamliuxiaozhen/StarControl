package io.github.iamliuxiaozhen.starcontrol.net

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

    /** Sends probes to every broadcast address and collects replies for [TIMEOUT_MS]. */
    suspend fun discover(): List<DiscoveredServer> = withContext(Dispatchers.IO) {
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

        found.values.sortedBy { it.name }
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
