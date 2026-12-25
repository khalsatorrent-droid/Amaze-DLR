package com.khalsatorrent.amazedlr.network

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Lets OkHttp use proxies that are themselves reached over TLS ("https" proxies).
 *
 * The connection to the file server runs inside, with its own TLS and its certificate
 * checked as always. That is why the proxy's own certificate does not matter: free
 * proxies sign their own, and nothing readable passes this hop. These proxies are only
 * used for https links.
 */
internal object TlsProxySocketFactory : SocketFactory() {
    override fun createSocket(): Socket = TlsProxySocket()
    override fun createSocket(host: String, port: Int): Socket = unsupported()
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = unsupported()
    override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = unsupported()
    private fun unsupported(): Nothing = throw UnsupportedOperationException()
}

/**
 * Android's TLS may write directly to the file descriptor of the socket below it, which
 * would bypass a TLS layer in between. So OkHttp gets a plain local socket, and two small
 * threads pass its bytes through the TLS connection to the proxy.
 */
private class TlsProxySocket : Socket() {
    @Volatile
    private var outer: SSLSocket? = null

    override fun connect(endpoint: SocketAddress) = connect(endpoint, DEFAULT_TIMEOUT_MS)

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val proxy = endpoint as? InetSocketAddress ?: throw IOException("Unsupported address")
        val limit = if (timeout > 0) timeout else DEFAULT_TIMEOUT_MS
        val plain = Socket()
        var bridge: Socket? = null
        try {
            plain.connect(proxy, limit)
            plain.soTimeout = limit
            val tls = anyCertificate.createSocket(plain, proxy.hostString, proxy.port, true) as SSLSocket
            outer = tls
            tls.startHandshake()
            tls.soTimeout = 0
            val home = InetAddress.getByName("127.0.0.1")
            ServerSocket(0, 1, home).use { door ->
                door.soTimeout = LOCAL_TIMEOUT_MS
                super.connect(InetSocketAddress(home, door.localPort), LOCAL_TIMEOUT_MS)
                bridge = door.accept()
            }
            val near = bridge!!
            if (near.port != localPort) throw IOException("Unexpected local connection")
            pass("up", near.getInputStream(), tls.getOutputStream(), near, tls)
            pass("down", tls.getInputStream(), near.getOutputStream(), near, tls)
        } catch (e: Exception) {
            for (socket in listOf(bridge, plain)) runCatching { socket?.close() }
            runCatching { close() }
            throw e as? IOException ?: IOException(e.message ?: "TLS to the proxy failed", e)
        }
    }

    override fun close() {
        super.close()
        val tls = outer ?: return
        outer = null
        // Closing TLS may write to the network; never do that on the caller's thread.
        thread(isDaemon = true, name = "amaze-tls-close") { runCatching { tls.close() } }
    }

    private fun pass(name: String, from: InputStream, to: OutputStream, vararg sockets: Socket) {
        thread(isDaemon = true, name = "amaze-tls-$name") {
            try {
                from.copyTo(to, 32 * 1024)
            } catch (_: IOException) {
                // one side closed
            } finally {
                sockets.forEach { runCatching { it.close() } }
            }
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 6_000
        const val LOCAL_TIMEOUT_MS = 2_000

        val anyCertificate: SSLSocketFactory by lazy {
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }.socketFactory
        }
    }
}
