package io.github.derusto.gocasa.display.server

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A GoCasa server Server discovery found and resolved. */
internal data class FoundServer(val name: String, val url: String, val tooOld: Boolean)

/**
 * Browses `_gocasa._tcp` with [NsdManager] while holding a Wi-Fi multicast lock, resolving each
 * service it finds. [onChange] gets the resolved servers, sorted by name, on the main thread.
 */
internal class ServerDiscovery(context: Context, private val onChange: (List<FoundServer>) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val servers = mutableMapOf<String, FoundServer>()
    private val resolving = mutableMapOf<String, Any>()
    private val legacyQueue = ArrayDeque<NsdServiceInfo>()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var browsing: NsdManager.DiscoveryListener? = null

    fun start() {
        if (browsing != null) return
        multicastLock = wifi?.createMulticastLock("gocasa-discovery")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        val listener = BrowseListener()
        browsing = listener
        nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        browsing?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        browsing = null
        if (Build.VERSION.SDK_INT >= 34) {
            resolving.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it as NsdManager.ServiceInfoCallback) } }
        }
        resolving.clear()
        legacyQueue.clear()
        servers.clear()
        multicastLock?.takeIf { it.isHeld }?.release()
        multicastLock = null
    }

    private fun onMain(block: () -> Unit) {
        main.post(block)
    }

    private fun found(info: NsdServiceInfo) {
        val name = info.serviceName
        if (browsing == null || name in resolving) return
        if (Build.VERSION.SDK_INT >= 34) {
            val callback = InfoCallback(name)
            resolving[name] = callback
            nsd.registerServiceInfoCallback(info, Executor { main.post(it) }, callback)
        } else {
            resolving[name] = Unit
            legacyQueue.addLast(info)
            if (legacyQueue.size == 1) resolveNextLegacy()
        }
    }

    private fun lost(name: String) {
        val callback = resolving.remove(name)
        if (Build.VERSION.SDK_INT >= 34 && callback is NsdManager.ServiceInfoCallback) {
            runCatching { nsd.unregisterServiceInfoCallback(callback) }
        }
        legacyQueue.removeAll { it.serviceName == name && it !== legacyQueue.firstOrNull() }
        if (servers.remove(name) != null) publish()
    }

    private fun resolved(info: NsdServiceInfo, addresses: List<InetAddress>) {
        val name = info.serviceName
        if (name !in resolving) return
        val address = ServerAddress.preferredAddress(addresses) ?: return
        val ver = info.attributes["ver"]?.toString(Charsets.UTF_8)
        servers[name] = FoundServer(name, ServerAddress.forService(address, info.port), GoCasaVersion.isTooOld(ver))
        publish()
    }

    private fun publish() = onChange(servers.values.sortedBy { it.name.lowercase() })

    /** Before API 34, NsdManager resolves one service at a time. */
    @Suppress("DEPRECATION")
    private fun resolveNextLegacy() {
        val next = legacyQueue.firstOrNull() ?: return
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) = onMain {
                resolved(info, listOfNotNull(info.host))
                finishLegacy()
            }

            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = onMain {
                Log.w(TAG, "Couldn't resolve ${info.serviceName}: $errorCode")
                resolving.remove(info.serviceName)
                finishLegacy()
            }
        })
    }

    private fun finishLegacy() {
        legacyQueue.removeFirstOrNull()
        resolveNextLegacy()
    }

    private inner class BrowseListener : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onServiceFound(info: NsdServiceInfo) = onMain { if (browsing === this) found(info) }
        override fun onServiceLost(info: NsdServiceInfo) = onMain { if (browsing === this) lost(info.serviceName) }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = onMain {
            Log.w(TAG, "Server discovery didn't start: $errorCode")
            if (browsing !== this) return@onMain
            browsing = null
            main.postDelayed({ if (multicastLock != null && browsing == null) restart() }, RETRY_MS)
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }

    private fun restart() {
        val listener = BrowseListener()
        browsing = listener
        nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    @RequiresApi(34)
    private inner class InfoCallback(private val name: String) : NsdManager.ServiceInfoCallback {
        override fun onServiceUpdated(info: NsdServiceInfo) = resolved(info, info.hostAddresses)
        override fun onServiceLost() = lost(name)
        override fun onServiceInfoCallbackUnregistered() = Unit

        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            Log.w(TAG, "Couldn't resolve $name: $errorCode")
            resolving.remove(name)
        }
    }

    companion object {
        private const val TAG = "ServerDiscovery"

        /** Device tests browse their own type, so a real GoCasa on the network stays out of them. */
        @VisibleForTesting
        internal var serviceType = "_gocasa._tcp"
        private const val RETRY_MS = 5_000L

        /** Resolves [name] afresh, waiting up to [timeoutMs]. Blocks: call off the main thread. */
        fun resolveUrl(context: Context, name: String, timeoutMs: Long): String? {
            val latch = CountDownLatch(1)
            val url = AtomicReference<String?>()
            lateinit var discovery: ServerDiscovery
            Handler(Looper.getMainLooper()).post {
                discovery = ServerDiscovery(context) { servers ->
                    servers.firstOrNull { it.name == name }?.let {
                        url.set(it.url)
                        latch.countDown()
                    }
                }
                discovery.start()
            }
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                // The Wall closed while waiting: give up quietly.
                Thread.currentThread().interrupt()
            } finally {
                // Runs after the start above, even when the wait is interrupted.
                Handler(Looper.getMainLooper()).post { discovery.stop() }
            }
            return url.get()
        }
    }
}
