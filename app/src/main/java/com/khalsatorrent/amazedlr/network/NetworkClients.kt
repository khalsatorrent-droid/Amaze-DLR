package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Locale
import java.util.concurrent.TimeUnit

object NetworkClients {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; AmazeDLR/1.0.1) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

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
        .retryOnConnectionFailure(true)
        .build()

    fun directDownloadClient(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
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
        .proxy(candidate.toJavaProxy())
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun proxyDownloadClient(candidate: ProxyCandidate): OkHttpClient = baseClient.newBuilder()
        .proxy(candidate.toJavaProxy())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun ProxyCandidate.toJavaProxy(): Proxy {
        return when (protocol.lowercase(Locale.US)) {
            "socks5", "socks4" -> Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(host, port))
            else -> Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
        }
    }
}
