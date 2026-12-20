package app.pwhs.tv.presentation.send

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A TV or car receiver discovered on the local network. */
data class DiscoveredDevice(
    val name: String,
    val host: String,
    val port: Int,
    val token: String = "",
    val ipCode: String = "",
)

/** Discovers receivers advertising `_uinstaller._tcp.` via Android NSD (mDNS). */
object DeviceDiscovery {

    private const val TAG = "DeviceDiscovery"
    private const val SERVICE_TYPE = "_uinstaller._tcp."

    @Suppress("DEPRECATION")
    fun discover(context: Context): Flow<List<DiscoveredDevice>> = callbackFlow {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val found = mutableMapOf<String, DiscoveredDevice>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        var isResolving = false

        fun processNextResolve() {
            if (isResolving) return
            val next = resolveQueue.tryReceive().getOrNull() ?: return
            isResolving = true

            nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "NSD resolve failed for ${serviceInfo.serviceName}: $errorCode")
                    isResolving = false
                    processNextResolve()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    if (host != null) {
                        val token = runCatching {
                            serviceInfo.attributes?.get("token")?.let { String(it, Charsets.UTF_8) }
                        }.getOrNull().orEmpty()
                        val ipCode = runCatching {
                            serviceInfo.attributes?.get("ipcode")?.let { String(it, Charsets.UTF_8) }
                        }.getOrNull().orEmpty()

                        val device = DiscoveredDevice(
                            name = serviceInfo.serviceName
                                .removePrefix("UIns-")
                                .replace("_", " "),
                            host = host,
                            port = serviceInfo.port,
                            token = token,
                            ipCode = ipCode,
                        )
                        found[serviceInfo.serviceName] = device
                        trySend(found.values.toList())
                    }
                    isResolving = false
                    processNextResolve()
                }
            })
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveQueue.trySend(serviceInfo)
                processNextResolve()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                found.remove(serviceInfo.serviceName)
                trySend(found.values.toList())
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD discovery failed to start: $errorCode")
                runCatching { nsdManager.stopServiceDiscovery(this) }
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD discovery failed to stop: $errorCode")
            }
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start NSD discovery", e)
            close(e)
        }

        awaitClose {
            runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            resolveQueue.close()
        }
    }
}