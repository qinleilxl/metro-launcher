package com.metrostart.launcher

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import java.net.NetworkInterface
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Only resolve advertised ports on this device. Never dial a discovered address. */
@Suppress("DEPRECATION")
internal fun debugPort(context: Context, type: String, active: () -> Boolean): Int? {
    val manager = context.getSystemService(NsdManager::class.java) ?: return null
    val found = LinkedBlockingQueue<NsdServiceInfo>(32)
    val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onStartDiscoveryFailed(t: String, error: Int) {}
        override fun onStopDiscoveryFailed(t: String, error: Int) {}
        override fun onServiceLost(info: NsdServiceInfo) { found.remove(info) }
        override fun onServiceFound(info: NsdServiceInfo) { found.offer(info) }
    }
    val deadline = SystemClock.elapsedRealtime() + 5000
    manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery)
    try {
        // On Android 11–13 only one resolveService can be outstanding at a time.
        while (active() && SystemClock.elapsedRealtime() < deadline) {
            val advertised = found.poll(150, TimeUnit.MILLISECONDS) ?: continue
            val result = LinkedBlockingQueue<Int>(1)
            manager.resolveService(advertised, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) { result.offer(0) }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val local = runCatching {
                        val host = info.host ?: return@runCatching false
                        !host.isAnyLocalAddress && !host.isMulticastAddress &&
                            (host.isLoopbackAddress || NetworkInterface.getByInetAddress(host) != null)
                    }.getOrDefault(false)
                    result.offer(if (ActivationPolicy.accept(info.serviceType, type, local, info.port))
                        info.port else 0)
                }
            })
            while (active() && SystemClock.elapsedRealtime() < deadline) {
                val port = result.poll(150, TimeUnit.MILLISECONDS) ?: continue
                if (port != 0) return port
                break
            }
        }
    } finally {
        runCatching { manager.stopServiceDiscovery(discovery) }
    }
    return null
}
