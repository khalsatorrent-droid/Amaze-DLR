package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.RequestHeaders
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Marks a request whose login headers belong to [host]. */
internal class LoginOwner(val host: String, val https: Boolean)

/** Drops login headers when a redirect leads to another host or away from encryption. */
private object KeepLoginsAtHome : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val owner = request.tag(LoginOwner::class.java) ?: return chain.proceed(request)
        if (request.url.host == owner.host && (request.isHttps || !owner.https)) return chain.proceed(request)
        val builder = request.newBuilder()
        request.headers.names().filter(RequestHeaders::isSecret).forEach(builder::removeHeader)
        return chain.proceed(builder.build())
    }
}

/** Adds what the browser would send for this download. */
internal fun Request.Builder.withHeaders(url: String, headers: Map<String, String>): Request.Builder {
    header("User-Agent", NetworkClients.USER_AGENT)
    header("Accept", "*/*")
    for ((name, value) in headers) runCatching { header(name, value) } // skips values HTTP does not allow
    header("Accept-Encoding", "identity")
    if (headers.keys.any(RequestHeaders::isSecret)) {
        url.toHttpUrlOrNull()?.let { tag(LoginOwner::class.java, LoginOwner(it.host, it.isHttps)) }
    }
    return this
}

object NetworkClients {
    val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; AmazeDLR/${BuildConfig.VERSION_NAME}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val connectionPool = ConnectionPool(64, 60, TimeUnit.SECONDS)
    private val dispatcher = Dispatcher().apply {
        maxRequests = 128
        maxRequestsPerHost = 128
    }

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(connectionPool)
        .dispatcher(dispatcher)
        .followRedirects(true)
        .followSslRedirects(true)
        // HTTP/2 would squeeze all direct lanes into a single connection.
        .protocols(listOf(Protocol.HTTP_1_1))
        .retryOnConnectionFailure(true)
        .addNetworkInterceptor(KeepLoginsAtHome)
        .build()

    fun directDownloadClient(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun directProbeClient(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    fun listClient(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun proxyTestClient(candidate: ProxyCandidate): OkHttpClient = baseClient.newBuilder()
        .through(candidate)
        // It has answered a knock already. Busy proxies need patience, and turn out fine.
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        // Nine of ten good ones need less than 6 seconds.
        .callTimeout(7, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun proxyDownloadClient(candidate: ProxyCandidate): OkHttpClient = baseClient.newBuilder()
        .through(candidate)
        // Short, because a lane keeps its progress and has other proxies to turn to.
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun OkHttpClient.Builder.through(candidate: ProxyCandidate): OkHttpClient.Builder =
        if (candidate.protocol == MobileData.PROTOCOL) {
            val link = MobileData.link ?: throw IOException("mobile data is off")
            proxy(Proxy.NO_PROXY).socketFactory(link).dns(link)
        } else if (candidate.protocol.equals("https", ignoreCase = true)) {
            proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(candidate.host, candidate.port)))
                .socketFactory(TlsProxySocketFactory)
        } else if (candidate.protocol.equals("socks4", ignoreCase = true)) {
            proxy(Proxy.NO_PROXY)
                .socketFactory(Socks4SocketFactory(InetSocketAddress(candidate.host, candidate.port)))
                .dns(Socks4Dns(candidate.url))
        } else {
            proxy(candidate.toJavaProxy())
        }

    private fun ProxyCandidate.toJavaProxy(): Proxy {
        return when (protocol.lowercase(Locale.US)) {
            "socks5" -> Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(host, port))
            else -> Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
        }
    }
}
