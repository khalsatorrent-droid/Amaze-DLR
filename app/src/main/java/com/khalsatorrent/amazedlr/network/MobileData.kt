package com.khalsatorrent.amazedlr.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.download.MobileRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Dns
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.time.LocalDate
import java.time.YearMonth
import java.util.Collections
import java.util.WeakHashMap
import javax.net.SocketFactory

/** What Boost is doing, for the user. */
enum class BoostState(val text: String) {
    OFF(""),
    READY("Starts with the next download"),
    WAITING("Waiting for mobile data"),
    ON("Using Wi-Fi and mobile data"),
    LIMIT("Paused: your limit is reached"),
    NO_WIFI("Works while you are on Wi-Fi"),
    VPN("Paused while a VPN is on"),
    BATTERY_SAVER("Paused by battery saver"),
    DATA_SAVER("Paused by Data Saver"),
    HOT("Paused because the phone is hot")
}

/**
 * Boost: mobile data next to Wi-Fi, so that a download gets the speed of both.
 *
 * Its rules follow the Boost mode of Maglev (github.com/Kaos599/Maglev, GPL-3.0):
 * mobile data is only held while something downloads, never while roaming, on a VPN or
 * with Data Saver on, and with battery saver only when the user allows it. Every connection
 * over it ends the moment one of these changes.
 * A connection is on the list of those to end before it is opened, not after.
 */
class MobileData(context: Context, private val scope: CoroutineScope, private val settings: () -> AppSettings) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val counts = app.getSharedPreferences("mobile_data", Context.MODE_PRIVATE)

    val budget = MobileBudget(
        load = { counts.getLong(it, 0L) },
        // Older counts are of no use any more.
        save = { period, bytes -> counts.edit().clear().putLong(period, bytes).commit() },
        period = { if (settings().boostMonthly) YearMonth.now().toString() else LocalDate.now().toString() },
        limit = { settings().boostLimitMb * 1024L * 1024L }
    )

    private val _state = MutableStateFlow(BoostState.OFF)
    val state: StateFlow<BoostState> = _state

    private var users = 0
    private var releasing: Job? = null
    private var request: ConnectivityManager.NetworkCallback? = null

    /** Lets downloads use mobile data as long as it is there. */
    val route = object : MobileRoute {
        override val maxLanes = MAX_LANES
        override fun route(): ProxyCandidate? = if (link == null) null else MOBILE
        override fun spend(bytes: Int): Boolean = budget.spend(bytes).also { if (!it) review() }
    }

    init {
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = review()
                override fun onLost(network: Network) = review()
            })
        }
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = review()
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).apply { addAction(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED) }
        runCatching { ContextCompat.registerReceiver(app, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { power.addThermalStatusListener { review() } }
    }

    /** A download that can use mobile data runs from now on. */
    @Synchronized
    fun begin() {
        users++
        releasing?.cancel()
        review()
    }

    @Synchronized
    fun end() {
        users--
        if (users > 0) return
        // The next one in line may start in a moment.
        releasing?.cancel()
        releasing = scope.launch {
            delay(RELEASE_AFTER_MS)
            review()
        }
        if (link == null) review()
    }

    /** Works out whether mobile data may be used now, and asks for it or lets it go. */
    @Synchronized
    fun review() {
        val saver = pausedBySaver(
            batterySaver = power.isPowerSaveMode,
            allowed = settings().boostInBatterySaver,
            dataSaver = connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        )
        val why = when {
            !settings().boost -> BoostState.OFF
            isVpn() -> BoostState.VPN
            !onWifi() -> BoostState.NO_WIFI
            budget.exhausted -> BoostState.LIMIT
            saver != null -> saver
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> BoostState.HOT
            users <= 0 && releasing?.isActive != true -> BoostState.READY
            else -> null
        }
        if (why != null) {
            letGo()
            show(why)
        } else {
            if (request == null) ask()
            show(if (link != null) BoostState.ON else BoostState.WAITING)
        }
    }

    private fun show(state: BoostState) {
        if (_state.value == state) return
        _state.value = state
        AppLog.log { "boost $state used=${budget.usedBytes / 1024 / 1024} MB" }
    }

    private fun ask() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var seen = ""

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = synchronized(this@MobileData) {
                if (request !== this) return@synchronized
                val now = "validated=${capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} down=${capabilities.linkDownstreamBandwidthKbps / 1000} Mbps"
                if (now != seen) AppLog.log { "boost: mobile network is up, $now" }
                seen = now
                // Not before the provider really lets us out to the internet, and never while roaming.
                val good = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                    (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING))
                if (good && link?.network != network) connect(network) else if (!good) disconnect()
                review()
            }

            override fun onLost(network: Network) = synchronized(this@MobileData) {
                if (request !== this) return@synchronized
                disconnect()
                review()
            }
        }
        val wanted = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            // Android refuses a request that asks for "not roaming", so that is checked once it is up.
            .build()
        runCatching { connectivity.requestNetwork(wanted, callback) }
            .onSuccess { request = callback }
            .onFailure { problem -> AppLog.log { "boost: Android does not give mobile data: ${problem.javaClass.simpleName} ${problem.message?.take(120)}" } }
    }

    private fun letGo() {
        disconnect()
        request?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        request = null
        budget.settle()
    }

    private fun isVpn() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

    private fun onWifi() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.let {
        (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true

    /** One mobile network and everything that is connected over it. */
    internal class Link(val network: Network) : SocketFactory(), Dns {
        private val sockets = Collections.newSetFromMap(WeakHashMap<Socket, Boolean>())
        private var open = true

        override fun createSocket(): Socket = synchronized(sockets) {
            if (!open) throw IOException("mobile data is off")
            network.socketFactory.createSocket().also(sockets::add)
        }

        override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = throw UnsupportedOperationException()

        /** Names are looked up over the same network. OkHttp also tells its connections apart by this object. */
        override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()

        fun close() = synchronized(sockets) {
            open = false
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
    }

    companion object {
        private const val MAX_LANES = 12
        private const val RELEASE_AFTER_MS = 30_000L
        const val PROTOCOL = "mobile"

        /** Battery saver is up to the user. Data Saver is there to stop just this, so it always counts. */
        internal fun pausedBySaver(batterySaver: Boolean, allowed: Boolean, dataSaver: Boolean): BoostState? = when {
            dataSaver -> BoostState.DATA_SAVER
            batterySaver && !allowed -> BoostState.BATTERY_SAVER
            else -> null
        }

        /** Stands for mobile data wherever a proxy could stand. */
        val MOBILE = ProxyCandidate("mobile://data", PROTOCOL, "mobile data", 0)

        @Volatile
        internal var link: Link? = null
            private set

        private fun connect(network: Network) {
            link?.close()
            link = Link(network)
        }

        private fun disconnect() {
            val old = link ?: return
            link = null
            old.close()
        }
    }
}
