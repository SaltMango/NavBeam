package io.github.saltmango.navbeam.dash.profile

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.URL
import java.nio.channels.SocketChannel
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class HttpFetchResponse(
    val statusCode: Int,
    val contentLength: Long,
    val locationHeader: String?,
    val bodyStream: InputStream?,
    private val closeAction: () -> Unit = {},
) : AutoCloseable {
    override fun close() {
        try {
            bodyStream?.close()
        } catch (_: IOException) {
            // Best-effort stream close in cleanup path
        } finally {
            closeAction()
        }
    }
}

fun interface HttpUrlFetcher {
    fun fetch(
        url: URL,
        pinnedAddress: InetAddress,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpFetchResponse
}

/**
 * Bounded HTTP/1.1 + chunked-encoding HTTPS client that connects only to a pre-validated
 * pinned IP address while preserving SNI and strict hostname verification (preventing DNS rebinding).
 */
object DefaultHttpUrlFetcher : HttpUrlFetcher {
    private const val MAX_HEADER_BYTES = 16 * 1024
    private const val MAX_HEADER_LINES = 100
    private const val MAX_CHUNK_LINE_CHARS = 128

    override fun fetch(
        url: URL,
        pinnedAddress: InetAddress,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpFetchResponse = fetchWithFactory(
        url = url,
        pinnedAddress = pinnedAddress,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        delegateSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory(),
        hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
    )

    internal fun fetchWithFactory(
        url: URL,
        pinnedAddress: InetAddress,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        delegateSocketFactory: SSLSocketFactory,
        hostnameVerifier: HostnameVerifier,
    ): HttpFetchResponse {
        if (!url.protocol.equals("https", ignoreCase = true)) {
            throw SecurityException("Only HTTPS connections are supported.")
        }
        val expectedHost = url.host.removePrefix("[").removeSuffix("]")
        val port = url.port.takeIf { it != -1 } ?: 443
        val factory = PinnedAddressSSLSocketFactory(
            delegate = delegateSocketFactory,
            expectedHost = expectedHost,
            pinnedAddress = pinnedAddress,
            connectTimeoutMs = connectTimeoutMs,
        )
        val sslSocket = factory.createSocket(expectedHost, port) as? SSLSocket
            ?: throw SecurityException("Expected SSLSocket from pinned factory.")

        var handedOff = false
        try {
            sslSocket.soTimeout = readTimeoutMs
            sslSocket.startHandshake()
            val session = sslSocket.session
            if (!hostnameVerifier.verify(expectedHost, session)) {
                throw SSLPeerUnverifiedException("Hostname verification failed for $expectedHost")
            }

            val targetUri = url.toURI()
            val rawTarget = buildString {
                val path = targetUri.rawPath
                append(if (path.isNullOrEmpty()) "/" else path)
                if (!targetUri.rawQuery.isNullOrEmpty()) {
                    append('?').append(targetUri.rawQuery)
                }
            }
            val hostHeader = formatHostHeader(expectedHost, port)
            val request = buildString {
                append("GET ").append(rawTarget).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("User-Agent: NavBeam-App\r\n")
                append("Accept: application/json, text/plain;q=0.9\r\n")
                append("Accept-Encoding: identity\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            val out = sslSocket.outputStream
            out.write(request.toByteArray(Charsets.US_ASCII))
            out.flush()

            val response = parseHttpResponse(
                input = sslSocket.inputStream,
                closeAction = { sslSocket.close() },
            )
            handedOff = true
            return response
        } finally {
            if (!handedOff) {
                try {
                    sslSocket.close()
                } catch (_: IOException) {
                    // Best-effort close on setup/handshake failure
                }
            }
        }
    }

    internal fun parseHttpResponse(
        input: InputStream,
        closeAction: () -> Unit = {},
    ): HttpFetchResponse {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input)
        val headerBlock = readHeaderBlock(buffered)
        val lines = headerBlock.split("\r\n")
        if (lines.isEmpty()) {
            throw IOException("Malformed HTTP response: missing status line.")
        }
        val statusParts = lines[0].split(' ', limit = 3)
        if (statusParts.size < 2 || !statusParts[0].startsWith("HTTP/1.", ignoreCase = true)) {
            throw IOException("Unsupported HTTP status line.")
        }
        val statusCode = statusParts[1].toIntOrNull()
            ?: throw IOException("Invalid HTTP status code.")

        var contentLength = -1L
        var location: String? = null
        var isChunked = false
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            when (name) {
                "location" -> if (location == null) location = value
                "content-length" -> contentLength = value.toLongOrNull() ?: -1L
                "transfer-encoding" -> if (value.contains("chunked", ignoreCase = true)) isChunked = true
            }
        }

        val bodyStream: InputStream? = if (statusCode in 200..299) {
            when {
                isChunked -> ChunkedBodyInputStream(buffered)
                contentLength >= 0L -> BoundedLengthInputStream(buffered, contentLength)
                else -> buffered
            }
        } else {
            try {
                closeAction()
            } catch (_: IOException) {
                // Non-2xx response closes socket immediately
            }
            null
        }

        return HttpFetchResponse(
            statusCode = statusCode,
            contentLength = contentLength,
            locationHeader = location,
            bodyStream = bodyStream,
            closeAction = closeAction,
        )
    }

    private fun readHeaderBlock(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var matched = 0
        var lineCount = 0
        while (true) {
            val b = input.read()
            if (b == -1) {
                throw EOFException("Unexpected end of stream while reading HTTP headers.")
            }
            if (out.size() >= MAX_HEADER_BYTES) {
                throw SecurityException("HTTP response headers exceed maximum allowed size.")
            }
            out.write(b)
            when (matched) {
                0 -> if (b == '\r'.code) matched = 1
                1 -> matched = if (b == '\n'.code) { lineCount++; 2 } else if (b == '\r'.code) 1 else 0
                2 -> matched = if (b == '\r'.code) 3 else 0
                3 -> matched = if (b == '\n'.code) { lineCount++; 4 } else if (b == '\r'.code) 1 else 0
            }
            if (lineCount > MAX_HEADER_LINES) {
                throw SecurityException("HTTP response contains too many header lines.")
            }
            if (matched == 4) break
        }
        return out.toByteArray().toString(Charsets.ISO_8859_1).trimEnd('\r', '\n')
    }

    private fun formatHostHeader(host: String, port: Int): String {
        val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return if (port == 443) formattedHost else "$formattedHost:$port"
    }

    private class BoundedLengthInputStream(
        private val delegate: InputStream,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b != -1) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }
    }

    private class ChunkedBodyInputStream(
        private val delegate: InputStream,
    ) : InputStream() {
        private var remainingInChunk = 0
        private var eof = false

        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else (single[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (eof) return -1
            if (len == 0) return 0
            while (remainingInChunk == 0) {
                val sizeLine = readCrLfLine()
                    ?: throw EOFException("Unexpected EOF in chunked HTTP stream.")
                val hexPart = sizeLine.substringBefore(';').trim()
                val chunkSize = hexPart.toIntOrNull(16)
                    ?: throw IOException("Invalid HTTP chunk size header.")
                if (chunkSize < 0) {
                    throw IOException("Negative HTTP chunk size.")
                }
                if (chunkSize == 0) {
                    eof = true
                    return -1
                }
                remainingInChunk = chunkSize
            }
            val toRead = minOf(len, remainingInChunk)
            val n = delegate.read(b, off, toRead)
            if (n == -1) {
                throw EOFException("Unexpected EOF inside HTTP chunk.")
            }
            remainingInChunk -= n
            if (remainingInChunk == 0) {
                consumeCrLf()
            }
            return n
        }

        private fun readCrLfLine(): String? {
            val sb = StringBuilder()
            while (true) {
                val b = delegate.read()
                if (b == -1) return if (sb.isEmpty()) null else throw EOFException("Truncated chunk line.")
                if (b == '\r'.code) {
                    val next = delegate.read()
                    if (next != '\n'.code) throw IOException("Invalid CRLF in chunked encoding.")
                    return sb.toString()
                }
                if (sb.length >= MAX_CHUNK_LINE_CHARS) {
                    throw SecurityException("HTTP chunk header line too long.")
                }
                sb.append(b.toChar())
            }
        }

        private fun consumeCrLf() {
            val cr = delegate.read()
            val lf = delegate.read()
            if (cr != '\r'.code || lf != '\n'.code) {
                throw IOException("Missing CRLF after HTTP chunk payload.")
            }
        }
    }
}

internal class PinnedAddressSSLSocketFactory(
    private val delegate: SSLSocketFactory,
    private val expectedHost: String,
    private val pinnedAddress: InetAddress,
    private val connectTimeoutMs: Int,
) : SSLSocketFactory() {

    private val pinnedAddressWithHost: InetAddress =
        InetAddress.getByAddress(expectedHost, pinnedAddress.address)

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(): Socket {
        val inner = (delegate.createSocket() as? SSLSocket)
            ?: throw SecurityException("Expected SSLSocket from delegate factory.")
        applyTlsParameters(inner)
        return PinnedSSLSocket(
            delegate = inner,
            pinnedAddressWithHost = pinnedAddressWithHost,
            onBeforeHandshake = { applyTlsParameters(inner) },
        )
    }

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        val matchesPinned = s.isConnected && s.inetAddress.address.contentEquals(pinnedAddress.address)
        val targetSocket = if (matchesPinned) {
            s
        } else {
            try {
                s.close()
            } catch (_: IOException) {
                // Best-effort close of unpinned socket
            }
            connectPinnedTcpSocket(port)
        }
        val wrapped = delegate.createSocket(targetSocket, expectedHost, port, if (matchesPinned) autoClose else true)
        if (wrapped is SSLSocket) {
            applyTlsParameters(wrapped)
        }
        return wrapped
    }

    override fun createSocket(host: String, port: Int): Socket {
        val rawSocket = connectPinnedTcpSocket(port)
        return wrapConnectedSocket(rawSocket, port)
    }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket {
        val rawSocket = connectPinnedTcpSocket(port, localHost, localPort)
        return wrapConnectedSocket(rawSocket, port)
    }

    override fun createSocket(host: InetAddress, port: Int): Socket {
        val rawSocket = connectPinnedTcpSocket(port)
        return wrapConnectedSocket(rawSocket, port)
    }

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket {
        val rawSocket = connectPinnedTcpSocket(port, localAddress, localPort)
        return wrapConnectedSocket(rawSocket, port)
    }

    private fun connectPinnedTcpSocket(
        port: Int,
        localAddress: InetAddress? = null,
        localPort: Int = 0,
    ): Socket {
        val socket = Socket()
        try {
            if (localAddress != null) {
                socket.bind(InetSocketAddress(localAddress, localPort))
            }
            socket.connect(InetSocketAddress(pinnedAddressWithHost, port), connectTimeoutMs)
            return socket
        } catch (t: Throwable) {
            try {
                socket.close()
            } catch (_: IOException) {
                // Best-effort close on failed connect
            }
            throw t
        }
    }

    private fun wrapConnectedSocket(rawSocket: Socket, port: Int): Socket {
        val wrapped = delegate.createSocket(rawSocket, expectedHost, port, true)
        if (wrapped is SSLSocket) {
            applyTlsParameters(wrapped)
        }
        return wrapped
    }

    private fun applyTlsParameters(sslSocket: SSLSocket) {
        val params = sslSocket.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        if (!isNumericIpLiteral(expectedHost)) {
            params.serverNames = listOf(SNIHostName(expectedHost))
        }
        sslSocket.sslParameters = params
    }

    private fun isNumericIpLiteral(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        return clean.contains(':') || clean.all { it in '0'..'9' || it == '.' }
    }
}

private class PinnedSSLSocket(
    private val delegate: SSLSocket,
    private val pinnedAddressWithHost: InetAddress,
    private val onBeforeHandshake: () -> Unit,
) : SSLSocket() {

    override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val inetEndpoint = endpoint as? InetSocketAddress
            ?: throw IOException("Unsupported socket address type.")
        onBeforeHandshake()
        delegate.connect(InetSocketAddress(pinnedAddressWithHost, inetEndpoint.port), timeout)
    }

    override fun bind(bindpoint: SocketAddress?) = delegate.bind(bindpoint)
    override fun getInetAddress(): InetAddress = delegate.inetAddress
    override fun getLocalAddress(): InetAddress = delegate.localAddress
    override fun getPort(): Int = delegate.port
    override fun getLocalPort(): Int = delegate.localPort
    override fun getRemoteSocketAddress(): SocketAddress? = delegate.remoteSocketAddress
    override fun getLocalSocketAddress(): SocketAddress? = delegate.localSocketAddress
    override fun getChannel(): SocketChannel? = delegate.channel
    override fun getInputStream(): InputStream = delegate.inputStream
    override fun getOutputStream(): OutputStream = delegate.outputStream
    override fun setTcpNoDelay(on: Boolean) { delegate.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = delegate.tcpNoDelay
    override fun setSoLinger(on: Boolean, linger: Int) = delegate.setSoLinger(on, linger)
    override fun getSoLinger(): Int = delegate.soLinger
    override fun sendUrgentData(data: Int) = delegate.sendUrgentData(data)
    override fun setOOBInline(on: Boolean) { delegate.oobInline = on }
    override fun getOOBInline(): Boolean = delegate.oobInline
    override fun setSoTimeout(timeout: Int) { delegate.soTimeout = timeout }
    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setSendBufferSize(size: Int) { delegate.sendBufferSize = size }
    override fun getSendBufferSize(): Int = delegate.sendBufferSize
    override fun setReceiveBufferSize(size: Int) { delegate.receiveBufferSize = size }
    override fun getReceiveBufferSize(): Int = delegate.receiveBufferSize
    override fun setKeepAlive(on: Boolean) { delegate.keepAlive = on }
    override fun getKeepAlive(): Boolean = delegate.keepAlive
    override fun setTrafficClass(tc: Int) { delegate.trafficClass = tc }
    override fun getTrafficClass(): Int = delegate.trafficClass
    override fun setReuseAddress(on: Boolean) { delegate.reuseAddress = on }
    override fun getReuseAddress(): Boolean = delegate.reuseAddress
    override fun close() = delegate.close()
    override fun shutdownInput() = delegate.shutdownInput()
    override fun shutdownOutput() = delegate.shutdownOutput()
    override fun isConnected(): Boolean = delegate.isConnected
    override fun isBound(): Boolean = delegate.isBound
    override fun isClosed(): Boolean = delegate.isClosed
    override fun isInputShutdown(): Boolean = delegate.isInputShutdown
    override fun isOutputShutdown(): Boolean = delegate.isOutputShutdown
    override fun setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int) =
        delegate.setPerformancePreferences(connectionTime, latency, bandwidth)

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    override fun getEnabledCipherSuites(): Array<String> = delegate.enabledCipherSuites
    override fun setEnabledCipherSuites(suites: Array<out String>?) { delegate.enabledCipherSuites = suites }
    override fun getSupportedProtocols(): Array<String> = delegate.supportedProtocols
    override fun getEnabledProtocols(): Array<String> = delegate.enabledProtocols
    override fun setEnabledProtocols(protocols: Array<out String>?) { delegate.enabledProtocols = protocols }
    override fun getSession(): SSLSession = delegate.session
    override fun getHandshakeSession(): SSLSession? = delegate.handshakeSession
    override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) =
        delegate.addHandshakeCompletedListener(listener)
    override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) =
        delegate.removeHandshakeCompletedListener(listener)
    override fun startHandshake() {
        onBeforeHandshake()
        delegate.startHandshake()
    }
    override fun setUseClientMode(mode: Boolean) { delegate.useClientMode = mode }
    override fun getUseClientMode(): Boolean = delegate.useClientMode
    override fun setNeedClientAuth(need: Boolean) { delegate.needClientAuth = need }
    override fun getNeedClientAuth(): Boolean = delegate.needClientAuth
    override fun setWantClientAuth(want: Boolean) { delegate.wantClientAuth = want }
    override fun getWantClientAuth(): Boolean = delegate.wantClientAuth
    override fun setEnableSessionCreation(flag: Boolean) { delegate.enableSessionCreation = flag }
    override fun getEnableSessionCreation(): Boolean = delegate.enableSessionCreation
    override fun getSSLParameters(): SSLParameters = delegate.sslParameters
    override fun setSSLParameters(params: SSLParameters?) { delegate.sslParameters = params }
}
