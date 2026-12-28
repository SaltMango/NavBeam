package io.github.saltmango.navbeam.dash.link

import android.net.Network
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.dash.profile.NetworkConfig
import io.github.saltmango.navbeam.dash.profile.ProtocolConfig
import io.github.saltmango.navbeam.dash.protocol.DashPacket
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Transport contract used by [DashSession] so session handshake/watchdog tests avoid real UDP sockets. */
interface DashTransport : AutoCloseable {
    fun send(data: ByteArray)
    fun sendRtp(data: ByteArray, length: Int)
    fun getAndResetMetrics(): Triple<Int, Int, Int>
    fun setReceiveTimeout(ms: Int)
    suspend fun receive(): ByteArray?
    /** Returns true when this transport was opened on [lost] (matching network token). */
    fun boundTo(lost: Any?): Boolean = false
    /** Permanently silences outgoing control and RTP sends after the bound dash network is lost. */
    fun networkLost() = Unit
    /** Returns true after [networkLost] has muted this transport. */
    fun isSilenced(): Boolean = false
}

/**
 * UDP sockets for the dash link:
 *   TX  – bound to profile controlTxPort, SO_BROADCAST, sends to broadcastIp:controlTxPort.
 *   RX  – bound to profile controlRxPort; opened before the first TX packet so early pubkey
 *         replies are captured and unanswered dash packets don't trigger ICMP port-unreachable.
 *   RTP – ephemeral, sends H.264 to configured gateway IP and video RTP port.
 *
 * [sendRtp] reuses a single pre-allocated [DatagramPacket] via `setData` to avoid per-packet
 * allocations in the streaming hot path.
 */
class DashSocket(
    private val network: Network? = null,
    val networkConfig: NetworkConfig,
    private val protocolConfig: ProtocolConfig,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : DashTransport {
    companion object {
        private const val BUF = 65535
        private const val RECV_TIMEOUT_MS = 500
        private const val TAG = "DashSocket"

        /**
         * Accepts incoming control packets only from the configured dash IP (rejecting
         * loopback, unspecified, and arbitrary third-party hosts on the subnet).
         */
        internal fun isTrustedControlSender(sender: InetAddress?, expectedDash: InetAddress): Boolean {
            if (sender == null || sender.isLoopbackAddress || sender.isAnyLocalAddress) return false
            return sender.address.contentEquals(expectedDash.address)
        }

        /**
         * Assigns the rolling sequence number, patches [data], and invokes [transmit] atomically
         * under [lock] so control packets leave in sequence order (out-of-order packets are dropped
         * by the dash). Failure handling runs outside [lock] so logging never blocks other senders.
         * Checks [isSilenced] both before and inside [lock] so packets queued during a Wi-Fi loss
         * never leave over another network.
         */
        internal inline fun sendSequenced(
            lock: Any,
            seq: AtomicInteger,
            data: ByteArray,
            protocolConfig: ProtocolConfig,
            isSilenced: () -> Boolean = { false },
            onSilenced: () -> Unit = {},
            transmit: (ByteArray) -> Unit,
            onFailure: (Exception) -> Unit,
        ): ByteArray? {
            if (isSilenced()) {
                onSilenced()
                return null
            }
            var failure: Exception? = null
            var silenced = false
            val pkt = synchronized(lock) {
                if (isSilenced()) {
                    silenced = true
                    null
                } else {
                    val numbered = DashPacket.patchSeq(data, seq.getAndIncrement(), protocolConfig)
                    try {
                        transmit(numbered)
                    } catch (e: Exception) {
                        failure = e
                    }
                    numbered
                }
            }
            if (silenced) {
                onSilenced()
                return null
            }
            if (failure != null) {
                onFailure(failure)
                return null
            }
            return pkt
        }
    }

    val dashIp: String get() = networkConfig.gatewayIp
    val broadcastIp: String get() = networkConfig.resolvedBroadcastIp
    val ctrlPort: Int get() = networkConfig.controlTxPort
    val rxPort: Int get() = networkConfig.controlRxPort
    val rtpPort: Int get() = networkConfig.videoRtpPort

    private val broadcastAddr: InetAddress = InetAddress.getByName(broadcastIp)
    private val dashAddr: InetAddress = InetAddress.getByName(dashIp)
    private val txSocket: DatagramSocket
    private val rxSocket: DatagramSocket
    private val rtpSocket: DatagramSocket

    private val seq = AtomicInteger(0)

    // Broadcast control packets can leak onto another Wi-Fi network after the dash link drops.
    @Volatile private var openedOn: Any? = network
    @Volatile private var networkGone = false
    private val closed = AtomicBoolean(false)
    private val droppedControl = AtomicInteger(0)
    private val droppedVideo = AtomicInteger(0)

    // Reused on every RTP packet, control TX send, and control RX read to keep hot paths allocation-free.
    private val rtpSendPacket = DatagramPacket(ByteArray(0), 0, dashAddr, rtpPort)
    private val txSendPacket = DatagramPacket(ByteArray(0), 0, broadcastAddr, ctrlPort)
    private val txLock = Any()
    private val rxBuf = DatagramPacket(ByteArray(BUF), BUF)

    init {
        require(dashIp.isNotBlank() && broadcastIp.isNotBlank()) {
            "DashSocket requires a configured network profile (gatewayIp/broadcastIp missing)"
        }
        require(ctrlPort in 1024..65535 && rxPort in 1024..65535 && rtpPort in 1024..65535) {
            "DashSocket requires valid unprivileged ports (got tx=$ctrlPort, rx=$rxPort, rtp=$rtpPort)"
        }
        var tx: DatagramSocket? = null
        var rx: DatagramSocket? = null
        var rtp: DatagramSocket? = null
        try {
            tx = DatagramSocket(null).also {
                it.reuseAddress = true
                it.broadcast = true
                it.bind(InetSocketAddress(ctrlPort))
                network?.bindSocket(it)
            }
            rx = DatagramSocket(null).also {
                it.reuseAddress = true
                it.soTimeout = RECV_TIMEOUT_MS
                it.bind(InetSocketAddress(rxPort))
                network?.bindSocket(it)
            }
            rtp = DatagramSocket().also {
                runCatching { it.sendBufferSize = 256 * 1024 }
                network?.bindSocket(it)
                runCatching { it.connect(dashAddr, rtpPort) }
            }
            AppLog.i(TAG) {
                "Sockets open — TX :$ctrlPort->$broadcastIp:$ctrlPort (broadcast), RX :$rxPort, RTP->$dashIp:$rtpPort"
            }
            txSocket = tx
            rxSocket = rx
            rtpSocket = rtp
        } catch (e: Exception) {
            tx?.close()
            rx?.close()
            rtp?.close()
            throw e
        }
    }

    override fun boundTo(lost: Any?): Boolean = lost != null && openedOn == lost

    override fun networkLost() {
        if (networkGone) return
        networkGone = true
        AppLog.w(TAG, "Dash Wi-Fi network lost — silencing outgoing control and RTP sends")
        AppLog.diag("dash", "network lost: socket silenced")
    }

    override fun isSilenced(): Boolean = networkGone

    /** Send a control packet with the rolling sequence byte patched under [txLock]. */
    override fun send(data: ByteArray) {
        val pkt = sendSequenced(
            lock = txLock,
            seq = seq,
            data = data,
            protocolConfig = protocolConfig,
            isSilenced = { networkGone },
            onSilenced = { droppedControl.incrementAndGet() },
            transmit = { numbered ->
                txSendPacket.setData(numbered, 0, numbered.size)
                txSocket.send(txSendPacket)
            },
            onFailure = { e ->
                AppLog.w(TAG, "TX send failed (link down?): ${e.message}")
            },
        ) ?: return
        AppLog.i(TAG) { "TX ->$broadcastIp:$ctrlPort  ${pkt.size}B  ${pkt.hex()}" }
    }

    val rtpSent = AtomicInteger(0)
    val rtpDropped = AtomicInteger(0)
    private val rtpBytes = AtomicLong(0)

    /** Send an RTP packet using the pre-allocated [rtpSendPacket] with zero array copy. */
    override fun sendRtp(data: ByteArray, length: Int) {
        if (networkGone) {
            droppedVideo.incrementAndGet()
            rtpDropped.incrementAndGet()
            return
        }
        try {
            rtpSendPacket.setData(data, 0, length)
            if (networkGone) {
                droppedVideo.incrementAndGet()
                rtpDropped.incrementAndGet()
                return
            }
            rtpSocket.send(rtpSendPacket)
            rtpSent.incrementAndGet()
            rtpBytes.addAndGet(length.toLong())
        } catch (e: Exception) {
            AppLog.w(TAG, "RTP send failed (link down?): ${e.message}")
            rtpDropped.incrementAndGet()
        }
    }

    /** Returns (sentCount, droppedCount, avgBytes) and resets the counters. */
    override fun getAndResetMetrics(): Triple<Int, Int, Int> {
        val s = rtpSent.getAndSet(0)
        val d = rtpDropped.getAndSet(0)
        val b = rtpBytes.getAndSet(0)
        val avg = if (s > 0) (b / s).toInt() else 0
        return Triple(s, d, avg)
    }

    fun sendRtp(data: ByteArray) = sendRtp(data, data.size)

    /** Adjust control socket SO_TIMEOUT for the current motion profile (500ms moving, 1000ms idle). */
    override fun setReceiveTimeout(ms: Int) {
        runCatching { rxSocket.soTimeout = ms }
    }

    /**
     * Blocks up to [rxSocket] `soTimeout`; returns null on timeout or unexpected sender IP.
     * Throws on a genuine socket error so the caller's receive loop ends the session.
     */
    override suspend fun receive(): ByteArray? = withContext(dispatchers.networking) {
        rxBuf.length = BUF
        return@withContext try {
            rxSocket.receive(rxBuf)
            if (!isTrustedControlSender(rxBuf.address, dashAddr)) {
                AppLog.w(TAG) { "Ignored control packet from untrusted source ${rxBuf.address?.hostAddress}:${rxBuf.port}" }
                return@withContext null
            }
            val bytes = rxBuf.data.copyOf(rxBuf.length)
            AppLog.i(TAG) { "RX <-${rxBuf.address?.hostAddress}:${rxBuf.port}  ${bytes.size}B  ${bytes.hex()}" }
            bytes
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true) && networkGone) {
            AppLog.diag(
                "dash",
                "socket closed after network loss: dropped ${droppedControl.get()} ctrl and ${droppedVideo.get()} rtp packets",
            )
        }
        AppLog.w(TAG, "Sockets closed")
        runCatching { txSocket.close() }
        runCatching { rxSocket.close() }
        runCatching { rtpSocket.close() }
    }
}

private fun ByteArray.hex(max: Int = 64): String =
    take(max).joinToString(" ") { "%02X".format(it) }.let {
        if (size > max) "$it ...(+${size - max})" else it
    }
