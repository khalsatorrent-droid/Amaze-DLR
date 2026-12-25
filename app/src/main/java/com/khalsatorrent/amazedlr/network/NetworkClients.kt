package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.BuildConfig
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Locale
import java.util.concurrent.TimeUnit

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
        .connectTimeout(2_000, TimeUnit.MILLISECONDS)
        .readTimeout(3_500, TimeUnit.MILLISECONDS)
        .writeTimeout(3_500, TimeUnit.MILLISECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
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
        if (candidate.protocol.equals("socks4", ignoreCase = true)) {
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
