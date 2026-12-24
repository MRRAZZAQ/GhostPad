package phonepad.net

import phonepad.protocol.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

interface PhoneSessionListener {
    fun onStatus(message: String)
    fun onConnected(pcName: String)
    fun onDisconnected(reason: String)
    fun onRumble(command: RumbleCommand)
    fun onServerStatus(status: StatusInfo) = Unit
}

/** UDP discovery, PIN pairing and authenticated controller session. */
class PhoneSessionClient(
    private val input: () -> GamepadState,
    private val listener: PhoneSessionListener
) : AutoCloseable {
    private data class Received(val bytes: ByteArray, val address: InetAddress, val port: Int)
    private data class DiscoveredOffer(val offer: OfferData, val address: InetAddress)

    private val active = AtomicBoolean(false)
    private val random = SecureRandom()
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var thread: Thread? = null

    fun connect(host: String?, pin: String) {
        require(pin.length == 6 && pin.all { it in '0'..'9' }) { "PIN must be six digits" }
        require(host.isNullOrBlank() || host.length <= 253) { "PC address is too long" }
        require(host.isNullOrBlank() || isPrivateIpv4(host.trim())) { "Enter the PC's private local IPv4 address" }
        if (!active.compareAndSet(false, true)) return

        thread = Thread({ connectLoop(host?.trim()?.takeIf(String::isNotEmpty), pin) }, "Ghostpad-UDP").apply {
            isDaemon = true
            start()
        }
    }

    private fun connectLoop(host: String?, pin: String) {
        var connectedOnce = false
        var reconnectAttempt = 0
        var preferredHost = host
        while (active.get()) {
            var local: DatagramSocket? = null
            try {
                local = DatagramSocket().apply { broadcast = true; soTimeout = 1200 }
                socket = local
                listener.onStatus(if (connectedOnce) "Looking for your PC to reconnect…" else "Searching for PC…")
                val discovered = discover(local, preferredHost) ?: throw IllegalStateException("No PC answered discovery")
                preferredHost = discovered.address.hostAddress
                val offer = discovered.offer
                if (offer.version != ProtocolConstants.VERSION.toInt()) {
                    throw IllegalStateException("PC protocol version is not supported")
                }
                if (offer.port !in 1..65535) throw IllegalStateException("PC returned an invalid UDP port")

                listener.onStatus("Pairing with ${offer.pcName}…")
                val pair = pair(local, discovered.address, offer, pin)
                listener.onConnected(offer.pcName)
                connectedOnce = true
                reconnectAttempt = 0
                runSession(local, discovered.address, offer.port, pair.first, pair.second)
                if (active.get()) throw IllegalStateException("PC stopped responding")
            } catch (e: Exception) {
                if (!active.get()) break
                listener.onDisconnected(friendlyReason(e))
                if (!connectedOnce || isPermanentPairingError(e)) break

                reconnectAttempt++
                val delaySeconds = minOf(10, 2 shl minOf(reconnectAttempt - 1, 3))
                listener.onStatus("Connection lost. Reconnecting in ${delaySeconds}s…")
                try {
                    Thread.sleep(delaySeconds * 1000L)
                } catch (_: InterruptedException) {
                    break
                }
            } finally {
                if (socket === local) socket = null
                local?.close()
            }
        }
        socket = null
        active.set(false)
    }

    private fun discover(local: DatagramSocket, host: String?): DiscoveredOffer? {
        if (host != null) {
            val direct = discoverFrom(local, discoveryDestinations(host), rounds = 2)
            if (direct != null) return direct
        }
        return discoverFrom(local, discoveryDestinations(null), rounds = 3)
    }

    private fun discoverFrom(local: DatagramSocket, destinations: List<InetAddress>, rounds: Int): DiscoveredOffer? {
        val request = PacketCodec.encodeDiscover("Ghostpad Android", ProtocolConstants.VERSION.toInt())
        repeat(rounds) {
            destinations.forEach { destination ->
                try {
                    send(local, request, destination, ProtocolConstants.PORT)
                } catch (_: SocketException) {
                    // A broadcast may be unsupported on one interface; keep trying the others.
                }
            }
            val deadline = System.nanoTime() + 850_000_000L
            while (active.get() && System.nanoTime() < deadline) {
                try {
                    val remaining = ((deadline - System.nanoTime()) / 1_000_000L).toInt().coerceAtLeast(1)
                    val datagram = receive(local, minOf(850, remaining))
                    if (Header.parse(datagram.bytes).type == MessageType.OFFER) {
                        return DiscoveredOffer(PacketCodec.decodeOffer(datagram.bytes), datagram.address)
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    break
                } catch (_: ProtocolException) {
                    // Ignore unrelated or malformed broadcast traffic.
                }
            }
        }
        return null
    }

    private fun discoveryDestinations(host: String?): List<InetAddress> {
        if (host != null) return listOf(InetAddress.getByName(host))

        val destinations = linkedMapOf<String, InetAddress>()
        val limitedBroadcast = InetAddress.getByName("255.255.255.255")
        destinations[limitedBroadcast.hostAddress] = limitedBroadcast
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback || network.isVirtual) continue
                for (address in network.interfaceAddresses) {
                    val localAddress = address.address
                    val broadcast = address.broadcast
                    if (localAddress !is Inet4Address || broadcast !is Inet4Address ||
                        localAddress.isLoopbackAddress || localAddress.isLinkLocalAddress) continue
                    destinations[broadcast.hostAddress] = broadcast
                }
            }
        } catch (_: Exception) {
            // Limited broadcast remains available if interface enumeration is restricted.
        }
        return destinations.values.toList()
    }

    private fun isPermanentPairingError(error: Exception): Boolean =
        error.message in setOf(
            "Pairing PIN was rejected",
            "PC protocol version is not supported",
            "PC does not support this protocol version"
        )

    private fun pair(local: DatagramSocket, address: InetAddress, offer: OfferData, pin: String): Pair<Long, ByteArray> {
        val provisioningKey = KeyDerivation.provisioningKey(offer.serverNonce, KeyDerivation.pinAscii(pin))
        val phoneNonce = ByteArray(8).also(random::nextBytes)
        send(local, PacketCodec.encodePairRequest(offer.serverNonce, provisioningKey, phoneNonce, pin), address, offer.port)
        // Starting a Windows virtual controller can take longer than the UDP
        // response itself. Keep waiting while the PC finishes that startup.
        local.soTimeout = 10_000
        val deadline = System.nanoTime() + 10_000_000_000L
        while (active.get() && System.nanoTime() < deadline) {
            val response = receive(local, 10_000)
            if (!response.address.address.contentEquals(address.address) || response.port != offer.port) continue
            when (Header.parse(response.bytes).type) {
                MessageType.PAIR_RESPONSE -> {
                    val result = PacketCodec.decodePairResponse(response.bytes, offer.serverNonce, provisioningKey)
                    if (result.status != 0 || result.sessionId == 0L) {
                        val detail = when (result.status) {
                            1 -> "Pairing PIN was rejected"
                            2 -> "PC already has a paired phone"
                            3 -> "PC does not support this protocol version"
                            else -> "Pairing failed (status ${result.status})"
                        }
                        throw IllegalStateException(detail)
                    }
                    return result.sessionId to KeyDerivation.sessionKey(offer.serverNonce, phoneNonce, provisioningKey)
                }
                MessageType.ERROR -> throw IllegalStateException(PacketCodec.decodeError(response.bytes).message)
                else -> Unit
            }
        }
        throw IllegalStateException("PC did not answer the pairing request")
    }

    private fun runSession(local: DatagramSocket, address: InetAddress, port: Int, sessionId: Long, key: ByteArray) {
        local.soTimeout = 4
        var sequence = 0L
        var nextInput = 0L
        var nextPing = 0L
        var lastPong = System.nanoTime()
        val inbound = ReplayWindow()
        while (active.get()) {
            val now = System.nanoTime()
            if (now - lastPong > 2_000_000_000L) throw IllegalStateException("PC stopped responding")
            if (now >= nextInput) {
                sequence = nextSequence(sequence)
                send(local, PacketCodec.encodeInput(key, sessionId, sequence, input()), address, port)
                nextInput = now + 8_333_333L
            }
            if (now >= nextPing) {
                sequence = nextSequence(sequence)
                send(local, PacketCodec.encodeHeartbeat(key, sessionId, sequence, MessageType.PING, ProtocolConstants.DIRECTION_PHONE_TO_PC), address, port)
                nextPing = now + 500_000_000L
            }
            try {
                val datagram = receive(local, 4)
                if (!datagram.address.address.contentEquals(address.address) || datagram.port != port) continue
                val header = Header.parse(datagram.bytes)
                if (header.isProtected) {
                    val nonce = KeyDerivation.sessionNonce(key, sessionId, header.sequence, ProtocolConstants.DIRECTION_PC_TO_PHONE)
                    PacketCodec.open(datagram.bytes, key, nonce)
                    if (!inbound.accept(header.sequence)) continue
                }
                when (header.type) {
                    MessageType.PING -> {
                        PacketCodec.decodeHeartbeat(datagram.bytes, key, MessageType.PING, ProtocolConstants.DIRECTION_PC_TO_PHONE)
                        sequence = nextSequence(sequence)
                        send(local, PacketCodec.encodeHeartbeat(key, sessionId, sequence, MessageType.PONG, ProtocolConstants.DIRECTION_PHONE_TO_PC), address, port)
                        lastPong = System.nanoTime()
                    }
                    MessageType.PONG -> {
                        PacketCodec.decodeHeartbeat(datagram.bytes, key, MessageType.PONG, ProtocolConstants.DIRECTION_PC_TO_PHONE)
                        lastPong = System.nanoTime()
                    }
                    MessageType.STATUS -> listener.onServerStatus(PacketCodec.decodeStatus(datagram.bytes, key))
                    MessageType.RUMBLE -> listener.onRumble(PacketCodec.decodeRumble(datagram.bytes, key))
                    MessageType.ERROR -> throw IllegalStateException(PacketCodec.decodeError(datagram.bytes).message)
                    else -> Unit
                }
            } catch (_: java.net.SocketTimeoutException) {
                // Keep the high-rate sender independent of receive timing.
            } catch (_: ProtocolException) {
                // Drop malformed, unauthenticated, or replayed peer traffic.
            }
        }
    }

    private fun send(socket: DatagramSocket, bytes: ByteArray, address: InetAddress, port: Int) {
        if (!active.get()) return
        socket.send(DatagramPacket(bytes, bytes.size, address, port))
    }

    private fun receive(socket: DatagramSocket, timeoutMs: Int): Received {
        socket.soTimeout = timeoutMs.coerceAtLeast(1)
        val buffer = ByteArray(ProtocolConstants.MAX_DATAGRAM)
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        return Received(packet.data.copyOf(packet.length), packet.address, packet.port)
    }

    private fun nextSequence(current: Long): Long = if (current == 0xFFFF_FFFFL) 1L else current + 1L

    private fun friendlyReason(error: Exception): String = when {
        error is java.net.SocketTimeoutException ->
            "No reply from the PC. Check Wi-Fi and keep the Windows companion open."
        error.message == "No PC answered discovery" ->
            "PC not found. Check that both devices are on the same Wi-Fi."
        error.message == "PC did not answer the pairing request" ->
            "Pairing timed out. Check the current code on your PC and try again."
        error.message == "PC stopped responding" ->
            "Connection lost. Check Wi-Fi and keep Ghostpad open."
        error.message == "Virtual pad backend is unavailable" ->
            "PC needs admin access. Restart the PC app and tap Yes."
        error.message == "Pairing PIN was rejected" ->
            "That code did not match. Enter the current six-digit code shown on the PC."
        error.message == "PC already has a paired phone" ->
            "Another phone is already connected to the PC. Disconnect it first."
        else -> error.message ?: "Connection ended. Check the PC and Wi-Fi."
    }

    private fun isPrivateIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4 || parts.any { part ->
                part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } || (part.toIntOrNull() ?: 999) !in 0..255
            }) return false
        val octets = parts.map { it.toInt() }
        val privateAddress = octets[0] == 10 ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 169 && octets[1] == 254)
        return privateAddress
    }

    override fun close() {
        active.set(false)
        try { socket?.close() } catch (_: SocketException) { }
        thread?.interrupt()
    }
}
