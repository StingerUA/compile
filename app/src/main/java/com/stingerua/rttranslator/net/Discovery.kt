package com.stingerua.rttranslator.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Объявляет себя в сети и ищет второй телефон через NSD.
 * start/stop вызываются из главного потока, туда же переносятся ответы системы.
 */
class Discovery(
    context: Context,
    private val myCode: String,
    private val peerCode: String,
    private val port: Int,
) {
    data class Peer(val address: InetAddress, val port: Int)

    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val multicastLock =
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("rttranslator")
            .apply { setReferenceCounted(false) }
    private val handler = Handler(Looper.getMainLooper())
    private val found = ConcurrentHashMap<String, Peer>()

    // Система умеет разрешать только один адрес за раз.
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var generation = 0
    private var registration: NsdManager.RegistrationListener? = null
    private var browsing: NsdManager.DiscoveryListener? = null

    val peers: Collection<Peer> get() = found.values.toList()

    fun start() {
        stop()
        val gen = generation
        runCatching { multicastLock.acquire() }

        val info = NsdServiceInfo().apply {
            serviceName = "$NAME_PREFIX$myCode-${(1000..9999).random()}"
            serviceType = SERVICE_TYPE
            port = this@Discovery.port
        }
        val register = RegistrationListener(gen)
        val browse = BrowseListener(gen)
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, register)
            registration = register
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, browse)
            browsing = browse
        } catch (e: RuntimeException) {
            retryLater(gen)
        }
    }

    fun stop() {
        generation++
        handler.removeCallbacksAndMessages(null)
        registration?.let { runCatching { nsd.unregisterService(it) } }
        browsing?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        registration = null
        browsing = null
        resolveQueue.clear()
        resolving = false
        found.clear()
        runCatching { multicastLock.release() }
    }

    private fun retryLater(gen: Int) {
        handler.postDelayed({ if (gen == generation) start() }, RETRY_MS)
    }

    private fun onMain(gen: Int, block: () -> Unit) {
        handler.post { if (gen == generation) block() }
    }

    private fun resolveNext() {
        if (resolving) return
        val service = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        val gen = generation
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) = onMain(gen) {
                    info.bestAddress()?.let { found[info.serviceName] = Peer(it, info.port) }
                    resolving = false
                    resolveNext()
                }

                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = onMain(gen) {
                    resolving = false
                    handler.postDelayed({
                        if (gen == generation) {
                            resolveQueue += service
                            resolveNext()
                        }
                    }, 1000)
                }
            })
        } catch (e: RuntimeException) {
            resolving = false
        }
    }

    private fun NsdServiceInfo.bestAddress(): InetAddress? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return hostAddresses.firstOrNull { it is Inet4Address } ?: hostAddresses.firstOrNull()
        }
        @Suppress("DEPRECATION")
        return host
    }

    private inner class RegistrationListener(private val gen: Int) : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = onMain(gen) {
            registration = null
            retryLater(gen)
        }
    }

    private inner class BrowseListener(private val gen: Int) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = onMain(gen) {
            browsing = null
            retryLater(gen)
        }

        override fun onServiceFound(info: NsdServiceInfo) = onMain(gen) {
            if (info.serviceName.startsWith("$NAME_PREFIX$peerCode-")) {
                resolveQueue += info
                resolveNext()
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) = onMain(gen) {
            found.remove(info.serviceName)
        }
    }

    private companion object {
        const val SERVICE_TYPE = "_rttranslator._tcp."
        const val NAME_PREFIX = "rtt-"
        const val RETRY_MS = 5000L
    }
}
