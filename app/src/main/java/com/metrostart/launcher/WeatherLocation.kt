package com.metrostart.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** One foreground request at a time. The owner cancels on pause or when leaving setup. */
internal class WeatherLocation(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(LocationManager::class.java)
    private var active: Request? = null

    fun granted() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    fun locate(done: (WeatherPoint?, String?) -> Unit) {
        cancel()
        val request = Request(done)
        active = request
        main.post(request)
    }

    fun cancel() {
        val request = active ?: return
        active = null
        request.stop()
    }

    private fun enabled(provider: String) = runCatching { manager?.isProviderEnabled(provider) == true }
        .getOrDefault(false)

    fun problem(): String? = when {
        !granted() -> tr("请允许 Metro 使用大致位置，或手动选择地区")
        manager == null -> tr("设备未提供定位服务，请手动选择地区")
        Build.VERSION.SDK_INT >= 28 && !runCatching { manager.isLocationEnabled }.getOrDefault(false) ->
            tr("请开启系统定位，或手动选择地区")
        Build.VERSION.SDK_INT < 28 && !enabled(LocationManager.NETWORK_PROVIDER) &&
            !enabled(LocationManager.GPS_PROVIDER) -> tr("请开启系统定位，或手动选择地区")
        else -> null
    }

    private fun usable(fix: Location): Boolean {
        val stamp = fix.elapsedRealtimeNanos
        return stamp > 0L && SystemClock.elapsedRealtimeNanos() - stamp in 0L..300_000_000_000L &&
            fix.longitude in -180.0..180.0 && fix.latitude in -90.0..90.0
    }

    private inner class Request(private val done: (WeatherPoint?, String?) -> Unit) : Runnable {
        private val cleanup = mutableListOf<() -> Unit>()
        private val timeout = Runnable { finish(null, tr("定位超时，请稍后再试或手动选择地区")) }
        private var pending = 0

        override fun run() {
            if (active !== this) return
            val service = manager
            if (problem() != null || service == null) return finish(null)
            val providers = buildList {
                add(LocationManager.NETWORK_PROVIDER)
                if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            }.filter(::enabled)
            // A recent coarse fix avoids waking the providers. Never trust wall-clock timestamps.
            val recent = (providers + LocationManager.PASSIVE_PROVIDER).mapNotNull { provider ->
                runCatching { service.getLastKnownLocation(provider) }.getOrNull()
            }.filter(::usable).maxByOrNull { it.elapsedRealtimeNanos }
            if (recent != null) return finish(recent)

            pending = providers.size
            if (pending == 0) return finish(null)
            main.postDelayed(timeout, 10_000L)
            for (provider in providers) {
                if (active !== this) return
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        val signal = CancellationSignal()
                        cleanup.add { signal.cancel() }
                        service.getCurrentLocation(provider, signal, context.mainExecutor) { accept(it) }
                    } else {
                        val listener = object : LocationListener {
                            override fun onLocationChanged(location: Location) = accept(location)
                            override fun onProviderDisabled(provider: String) = accept(null)
                            override fun onProviderEnabled(provider: String) = Unit
                            @Deprecated("Required on Android 8–10")
                            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                        }
                        cleanup.add { service.removeUpdates(listener) }
                        @Suppress("DEPRECATION")
                        service.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }
                } catch (_: RuntimeException) {
                    // A provider may vanish or reject coarse access while the other still works.
                    accept(null)
                }
            }
        }

        private fun accept(fix: Location?) {
            if (active !== this) return
            if (fix != null && usable(fix)) finish(fix)
            else if (--pending == 0) finish(null)
        }

        private fun finish(fix: Location?, error: String = tr("暂时无法定位，请稍后再试或手动选择地区")) {
            if (active !== this) return
            cancel()
            val reason = problem()
            if (reason != null || fix == null) done(null, reason ?: error)
            else done(WeatherPoint(fix.latitude, fix.longitude), null)
        }

        fun stop() {
            main.removeCallbacks(this)
            main.removeCallbacks(timeout)
            cleanup.forEach { runCatching(it) }
            cleanup.clear()
        }
    }
}
