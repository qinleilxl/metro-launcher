package com.metrostart.launcher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the local encryption key lives in Android Keystore. No bundled API credentials. */
private object WeatherKey {
    private const val ALIAS = "metro.weather.v2"
    private const val STORE = "AndroidKeyStore"
    private const val MODE = "AES/GCM/NoPadding"
    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }
    private fun get() = store().getKey(ALIAS, null) as? SecretKey
    private fun create() = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        generateKey()
    }
    fun seal(value: String): String = runCatching {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.ENCRYPT_MODE, get() ?: create())
        val encrypted = cipher.doFinal(value.toByteArray())
        Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }.getOrElse { throw WeatherError(tr("手机无法安全保存 Key，请解锁后重试")) }

    fun open(value: String): String = runCatching {
        val iv = Base64.decode(value.substringBefore('.'), Base64.NO_WRAP)
        val data = Base64.decode(value.substringAfter('.'), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.DECRYPT_MODE, requireNotNull(get()), GCMParameterSpec(128, iv))
        cipher.doFinal(data).toString(Charsets.UTF_8)
    }.getOrElse { throw WeatherError(tr("无法读取已保存的 Key，请重新输入 API Key")) }

    fun delete(alias: String = ALIAS) { runCatching { store().deleteEntry(alias) } }
}

internal class Weather(private val home: HomeActivity) {
    private val prefs = home.getSharedPreferences("weather.v2", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    companion object { const val LOCATION_PERMISSION = 746 }
    private val location = WeatherLocation(home)
    private val cities by lazy { WeatherCities(home.assets.open("weather-cities.tsv")) }
    private var pauseRefresh = false
    fun hasLocationPermission() = location.granted()
    fun needsLocationSetup() = location.problem() != null
    private var foreground = false
    private var afterPermission: (() -> Unit)? = null
    private var answered = false
    private var locating = false
    private var onLocationInterrupted: ((String?) -> Unit)? = null
    private var job: Future<*>? = null
    private var generation = 0
    private var lastFailure = 0L

    init {
        // Preserve only the offline choice. Old credentials must never reach another provider.
        val old = home.getSharedPreferences("weather.v1", Context.MODE_PRIVATE)
        if (old.all.isNotEmpty()) {
            if (old.getBoolean("localOnly", false) && prefs.all.isEmpty())
                prefs.edit().putBoolean("localOnly", true).apply()
            old.edit().clear().apply()
            worker.execute { WeatherKey.delete("metro.weather.v1") }
        }
    }

    var config: WeatherConfig = WeatherConfig(
        prefs.getString("city", "").orEmpty(), prefs.getString("host", "").orEmpty(),
        WeatherCache.place(prefs.getString("place", null)), prefs.getBoolean("air", false),
        prefs.getInt("minutes", 30).takeIf { it in WeatherPolicy.intervals } ?: 30,
        prefs.getBoolean("automatic", false)
    )
        private set
    private var cached: WeatherReading? = WeatherCache.reading(prefs.getString("reading", null), config, System.currentTimeMillis())
    var failure: String? = null
        private set

    val configured get() = prefs.contains("sealed") && QWeatherPolicy.host(config.host) != null
    val enabled get() = configured && config.hasRegion
    val localOnly get() = prefs.getBoolean("localOnly", false)
    val reading: WeatherReading? get() = cached?.takeIf { it.usable(System.currentTimeMillis()) && enabled }
    val refreshing get() = job != null || locating || afterPermission != null
    fun stale(data: WeatherReading) = failure != null || data.stale(System.currentTimeMillis())
    fun status(): String {
        if (!configured) return if (localOnly) tr("仅打开本机天气") else tr("和风天气 · 配置 API")
        if (!enabled) return tr("和风天气 · 设置天气地区")
        val data = reading
        if (data == null) return failure ?: if (refreshing) tr("正在更新天气…") else tr("等待更新")
        val state = if (stale(data)) tr(" · 缓存") else ""
        return tr("和风天气 · ") + data.city + " " + data.temperature + "° " + data.text + state
    }

    fun resume() {
        foreground = true
        continueAfterPermission()
    }

    fun pause() {
        foreground = false
        if (locating) {
            val done = onLocationInterrupted
            cancel()
            done?.invoke(tr("定位已中止，请回到桌面后重试"))
        }
    }

    fun permissionResult() {
        answered = true
        continueAfterPermission()
    }

    private fun continueAfterPermission() {
        if (!answered || !foreground) return
        answered = false
        val next = afterPermission
        afterPermission = null
        next?.invoke()
    }

    fun refreshIfDue() {
        if (!foreground || !enabled || refreshing || pauseRefresh || home.board.tiles.none { it.id == "weather" }) return
        val zone = config.place?.zone ?: reading?.zone ?: java.time.ZoneId.systemDefault()
        if (WeatherPolicy.due(System.currentTimeMillis(), reading?.receivedAt ?: 0L, lastFailure, config.minutes, zone))
            resolve(config, null, null)
    }

    private fun hint(error: Throwable) = when (error) {
        is WeatherError -> error.hint
        is java.net.UnknownHostException -> tr("无法连接和风天气，请检查 API Host 和网络")
        is IOException -> tr("天气连接失败，请检查网络后重试")
        else -> tr("未能读取有效天气，请检查地区和 API 配置")
    }

    private fun <T> runJob(work: () -> T, complete: (Result<T>) -> Unit) {
        val version = ++generation
        job = worker.submit {
            val result = runCatching(work)
            home.runOnUiThread {
                if (version != generation || home.isDestroyed || home.isFinishing) return@runOnUiThread
                job = null
                complete(result)
            }
        }
    }

    fun verifyApi(rawHost: String, newKey: String, done: (String?) -> Unit) {
        val host = QWeatherPolicy.host(rawHost) ?: return done(tr("请粘贴控制台中以 .qweatherapi.com 结尾的 API Host"))
        if (newKey.isEmpty() && !configured) return done(tr("请填写和风天气 API Key"))
        if (newKey.isEmpty() && host != config.host) return done(tr("已更改 API Host，请重新填写对应的 Key"))
        if (newKey.isNotEmpty() && !QWeatherPolicy.key(newKey)) return done(tr("请检查 Key，去除空格或换行"))
        cancel()
        val saved = prefs.getString("sealed", null)
        val candidate = config.copy(host = host)
        runJob({
            val key = newKey.ifEmpty { WeatherKey.open(saved.orEmpty()) }
            val data = if (candidate.place == null || candidate.automatic) {
                QWeather.verify(candidate, key)
                cached
            } else QWeather.load(candidate, key)
            (if (newKey.isNotEmpty()) WeatherKey.seal(newKey) else requireNotNull(saved)) to data
        }) { result ->
            result.onSuccess { (sealed, data) ->
                val edit = prefs.edit().putString("host", host).putString("sealed", sealed).remove("localOnly")
                if (data != null) edit.putString("reading", WeatherCache.encode(data))
                edit.apply()
                config = candidate
                cached = data
                pauseRefresh = false
                failure = null
                lastFailure = 0L
                home.weatherChanged()
            }
            done(result.exceptionOrNull()?.let(::hint))
        }
    }

    fun verify(input: WeatherConfig, choose: (List<WeatherPlace>) -> Unit, done: (String?) -> Unit) {
        if (!configured) return done(tr("请先完成 API 配置"))
        if (!input.automatic && !WeatherPolicy.validCity(input.city))
            return done(tr("请输入城市、区县、拼音或和风城市 ID"))
        cancel()
        val desired = input.copy(host = config.host)
        if (desired.automatic && !location.granted()) {
            afterPermission = { resolve(desired, choose, done) }
            runCatching {
                home.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION_PERMISSION)
            }.onFailure {
                afterPermission = null
                done(tr("无法申请大致位置权限，请手动选区"))
            }
        } else resolve(desired, choose, done)
    }

    private fun fail(message: String, done: ((String?) -> Unit)?) {
        if (done == null) {
            lastFailure = System.currentTimeMillis()
            failure = message
            home.weatherChanged()
        } else done(message)
    }

    private fun resolve(input: WeatherConfig, choose: ((List<WeatherPlace>) -> Unit)?, done: ((String?) -> Unit)?) {
        if (!input.automatic) return fetch(input, null, choose, done)
        if (!location.granted()) return fail(tr("未获大致位置权限，请在系统设置授权或手动选区"), done)
        if (!foreground) return fail(tr("请在桌面可见时更新定位"), done)
        locating = true
        onLocationInterrupted = done
        location.locate { coordinates, error ->
            locating = false
            onLocationInterrupted = null
            if (coordinates == null) fail(error ?: tr("定位失败，请手动选区"), done)
            else fetch(input, coordinates, null, done)
        }
    }

    private data class Update(val choices: List<WeatherPlace> = emptyList(),
        val selected: WeatherConfig? = null, val data: WeatherReading? = null)

    private fun fetch(input: WeatherConfig, point: WeatherPoint?, choose: ((List<WeatherPlace>) -> Unit)?,
                      done: ((String?) -> Unit)?) {
        val saved = prefs.getString("sealed", null).orEmpty()
        runJob({
            val key = WeatherKey.open(saved)
            val selected = if (input.automatic) {
                requireNotNull(point)
                val nearby = cities.nearby(point.latitude, point.longitude)
                // The name is approximate. The weather itself is always for the device point.
                input.copy(place = null, city = nearby?.let { it.name + tr("附近") } ?: tr("当前位置"))
            } else {
                val place = input.place ?: run {
                    val candidates = cities.search(input.city).ifEmpty { QWeather.lookup(input, key) }
                    if (candidates.size > 1 && choose != null) return@runJob Update(choices = candidates)
                    candidates.first()
                }
                input.copy(place = place)
            }
            Update(selected = selected, data = QWeather.load(selected, key, point))
        }) { result ->
            result.onFailure { error ->
                if (done == null && error is WeatherError && error.status in listOf(401, 402, 403, 410)) pauseRefresh = true
                fail(hint(error), done)
            }
            result.onSuccess { update ->
                if (update.choices.isNotEmpty()) {
                    choose?.invoke(update.choices)
                    return@onSuccess
                }
                val verified = requireNotNull(update.selected)
                val data = requireNotNull(update.data)
                prefs.edit().putString("city", verified.city).putBoolean("automatic", verified.automatic)
                    .putBoolean("air", verified.air).putInt("minutes", verified.minutes)
                    .putString("place", verified.place?.let(WeatherCache::encode))
                    .putString("reading", WeatherCache.encode(data)).apply()
                config = verified
                cached = data
                pauseRefresh = false
                lastFailure = 0L
                failure = null
                home.weatherChanged()
                done?.invoke(null)
            }
        }
    }

    fun useLocal() {
        cancel()
        prefs.edit().clear().putBoolean("localOnly", true).apply()
        config = WeatherConfig("", "")
        pauseRefresh = false
        cached = null
        failure = null
        lastFailure = 0L
        worker.execute { WeatherKey.delete() }
        home.weatherChanged()
    }

    fun cancel() {
        generation++
        location.cancel()
        afterPermission = null
        answered = false
        onLocationInterrupted = null
        locating = false
        job?.cancel(true)
        job = null
    }

    fun close() {
        cancel()
        worker.shutdownNow()
    }
}
