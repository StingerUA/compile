package com.stingerua.rttranslator.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.stingerua.rttranslator.Side
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/**
 * Держит связь со вторым телефоном: сам находит его, принимает подключения
 * и переподключается после обрыва.
 */
class PeerLink(
    context: Context,
    private val side: Side,
    private val scope: CoroutineScope,
    /** Вызывается в главном потоке. */
    private val onMessage: (Message) -> Unit,
) {
    data class State(
        val localIp: String? = null,
        val peerIp: String? = null,
        val sameApp: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val prefs = context.getSharedPreferences("link", Context.MODE_PRIVATE)
    private val connectivity =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val discovery = Discovery(context, side.code, side.other.code, PORT)

    private val lock = Any()
    private var active: PeerConnection? = null
    private val unsent = ArrayDeque<Pair<Long, Message>>()
    private var disconnectedAt = System.nanoTime()

    @Volatile private var wifi: Network? = null
    @Volatile private var server: ServerSocket? = null

    @Volatile var manualIp: String? = prefs.getString(KEY_IP, null)
        private set

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { wifi = network }
        override fun onLost(network: Network) { if (wifi == network) wifi = null }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { connectivity.registerNetworkCallback(request, wifiCallback) }
        scope.launch(Dispatchers.IO) { acceptLoop() }
        scope.launch(Dispatchers.IO) { dialLoop() }
        scope.launch(Dispatchers.Main) { watchAddress() }
    }

    fun stop() {
        runCatching { connectivity.unregisterNetworkCallback(wifiCallback) }
        discovery.stop()
        runCatching { server?.close() }
        synchronized(lock) { active }?.close()
    }

    fun setManualIp(ip: String?) {
        manualIp = ip
        prefs.edit().putString(KEY_IP, ip).apply()
        if (ip != null) scope.launch(Dispatchers.IO) { dialManual(ip) }
    }

    fun send(message: Message) {
        synchronized(lock) {
            val connection = active
            if (connection != null) {
                connection.send(message)
            } else if (message.type == Message.Type.CHUNK) {
                // Короткий обрыв не должен съедать фразы.
                unsent += System.nanoTime() to message
                while (unsent.size > MAX_UNSENT) unsent.removeFirst()
            }
        }
    }

    // ---- Подключение ----

    private suspend fun acceptLoop() {
        while (scope.isActive) {
            try {
                ServerSocket().use { socket ->
                    server = socket
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(PORT))
                    while (scope.isActive) open(socket.accept(), outgoing = false)
                }
            } catch (e: IOException) {
                delay(2000)
            }
        }
    }

    private suspend fun dialLoop() {
        while (scope.isActive) {
            if (needsConnection()) {
                // Обычно звонит русский телефон; турецкий — если это не помогло,
                // чтобы они не соединялись навстречу друг другу одновременно.
                val waited = System.nanoTime() - synchronized(lock) { disconnectedAt }
                if (side == Side.RUSSIAN || waited > FALLBACK_DIAL_NS) {
                    for (peer in discovery.peers) {
                        if (needsConnection() && dial(peer.address, peer.port)) break
                    }
                }
                manualIp?.let { if (needsConnection()) dialManual(it) }
            }
            delay(1500)
        }
    }

    private fun needsConnection() = synchronized(lock) { active == null }

    private fun dialManual(ip: String) {
        // Только цифровой адрес, поэтому обращения к DNS здесь нет.
        runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { dial(it, PORT) }
    }

    private fun dial(address: InetAddress, port: Int): Boolean {
        val socket = Socket()
        return try {
            // Если у Wi-Fi нет интернета, Android иначе отправит трафик в мобильную сеть.
            wifi?.let { network -> runCatching { network.bindSocket(socket) } }
            socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
            open(socket, outgoing = true)
            Thread.sleep(300) // время на приветствие, чтобы не звонить повторно
            true
        } catch (e: IOException) {
            runCatching { socket.close() }
            false
        }
    }

    private fun open(socket: Socket, outgoing: Boolean) {
        PeerConnection(socket, side.code, outgoing, callbacks).start()
    }

    private val callbacks = object : PeerConnection.Callbacks {
        override fun onHello(connection: PeerConnection, peerCode: String): Boolean {
            if (peerCode != side.other.code) {
                if (peerCode == side.code) _state.update { it.copy(sameApp = true) }
                return false
            }
            val replaced: PeerConnection?
            synchronized(lock) {
                replaced = active
                if (replaced != null && !prefer(connection, replaced)) return false
                active = connection
                val freshAfter = System.nanoTime() - UNSENT_TTL_NS
                unsent.filter { it.first > freshAfter }.forEach { connection.send(it.second) }
                unsent.clear()
                _state.update { it.copy(peerIp = connection.remoteAddress, sameApp = false) }
            }
            replaced?.close()
            return true
        }

        override fun onMessage(connection: PeerConnection, message: Message) {
            scope.launch(Dispatchers.Main) { onMessage(message) }
        }

        override fun onClosed(connection: PeerConnection) {
            synchronized(lock) {
                if (active !== connection) return
                active = null
                disconnectedAt = System.nanoTime()
                _state.update { it.copy(peerIp = null) }
            }
        }
    }

    /**
     * Новое соединение обычно значит, что старое умерло. Но если телефоны
     * позвонили друг другу одновременно, оба должны выбрать одно и то же:
     * то, которое начал русский.
     */
    private fun prefer(new: PeerConnection, old: PeerConnection): Boolean {
        val simultaneous = new.createdAt - old.createdAt < SIMULTANEOUS_NS
        return !simultaneous || startedByRussian(new) || !startedByRussian(old)
    }

    private fun startedByRussian(c: PeerConnection) = c.outgoing == (side == Side.RUSSIAN)

    // ---- Адрес телефона ----

    private suspend fun watchAddress() {
        var known: String? = null
        while (scope.isActive) {
            val ip = withContext(Dispatchers.IO) { findLocalIp() }
            if (ip != known) {
                known = ip
                _state.update { it.copy(localIp = ip) }
                synchronized(lock) { active }?.close()
                if (ip != null) discovery.start() else discovery.stop()
            }
            delay(2000)
        }
    }

    private fun findLocalIp(): String? {
        wifi?.let { network ->
            connectivity.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address }
                ?.let { return it.hostAddress }
        }
        // Телефон сам раздаёт Wi-Fi: такой сети в ConnectivityManager нет.
        return runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && HOTSPOT_INTERFACE.containsMatchIn(it.name) }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    private companion object {
        const val PORT = 48_765
        const val KEY_IP = "manual_ip"
        const val CONNECT_TIMEOUT_MS = 2500
        const val MAX_UNSENT = 20
        const val UNSENT_TTL_NS = 30_000_000_000L
        const val FALLBACK_DIAL_NS = 6_000_000_000L
        const val SIMULTANEOUS_NS = 3_000_000_000L
        val HOTSPOT_INTERFACE = Regex("^(wlan|ap|swlan|softap)")
    }
}
