package ru.mishgansp.mobiletrafficmeter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TrafficService : Service() {
    companion object {
        const val ACTION_START = "ru.mishgansp.mobiletrafficmeter.START"
        const val ACTION_STOP = "ru.mishgansp.mobiletrafficmeter.STOP"
        const val ACTION_RESET = "ru.mishgansp.mobiletrafficmeter.RESET"
        const val ACTION_UPDATE = "ru.mishgansp.mobiletrafficmeter.UPDATE"
        const val EXTRA_BYTES = "bytes"
        const val EXTRA_BPS = "bps"
        const val EXTRA_ELAPSED = "elapsed"
        const val EXTRA_STATUS = "status"
        private const val CHANNEL_ID = "mobile_traffic_meter"
        private const val NOTIFICATION_ID = 101
        private const val WORKERS = 4
        // Public static test files from independent hosting networks.
        // Keep endpoints separate from the connectivity-check hosts below.
        private val DOWNLOAD_URLS = listOf(
            "https://lil1-rbx.speedtest.network.ovh.net/files/100Mb.dat",
            "https://eu.speedtest.hostiserver.com/100MB",
            "https://lg.liquidweb.com/static/files/100mb.bin"
        )
        private val INTERNET_CHECK_URLS = listOf(
            "https://www.google.com/generate_204",
            "https://www.cloudflare.com/cdn-cgi/trace"
        )
    }

    private lateinit var connectivity: ConnectivityManager
    private val running = AtomicBoolean(false)
    private val workersStarted = AtomicBoolean(false)
    private val totalBytes = AtomicLong(0L)
    private val endpointCursor = AtomicLong(0L)
    @Volatile private var workerPool: java.util.concurrent.ExecutorService? = null
    @Volatile private var monitor: ScheduledExecutorService? = null
    @Volatile private var statusText = "Остановлено"
    @Volatile private var workerStatus = "Ожидание запуска"
    @Volatile private var diagnosticStatus = "Диагностика ещё не выполнялась"
    private val mainHandler = Handler(Looper.getMainLooper())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var sessionStartedAt = 0L
    private var previousSampleAt = 0L
    private var previousSampleBytes = 0L

    private val sampler = object : Runnable {
        override fun run() {
            if (!running.get()) return
            val now = System.currentTimeMillis()
            val current = totalBytes.get()
            val interval = (now - previousSampleAt).coerceAtLeast(1L)
            val speed = (((current - previousSampleBytes).coerceAtLeast(0L)) * 1000L) / interval
            previousSampleAt = now
            previousSampleBytes = current
            sendUpdate(speed)
            refreshNotification(speed)
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Мобильный интернет", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession()
            ACTION_STOP -> stopSession()
            ACTION_RESET -> resetCounter()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startSession() {
        if (!running.compareAndSet(false, true)) return
        totalBytes.set(0L)
        endpointCursor.set(0L)
        workersStarted.set(false)
        sessionStartedAt = System.currentTimeMillis()
        previousSampleAt = sessionStartedAt
        previousSampleBytes = 0L
        workerStatus = "Запуск потоков загрузки"
        diagnosticStatus = "Проверяю доступность интернета и серверов…"
        publishStatus()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, buildNotification(statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(statusText))
        }
        mainHandler.post(sampler)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = connectivity.getNetworkCapabilities(network)
                val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                workerStatus = if (vpn) "Android: активен VPN-маршрут" else "Android: сеть доступна"
                startWorkers()
                publishStatus()
            }
            override fun onLost(network: Network) {
                workerStatus = if (connectivity.activeNetwork == null) "Android: сеть потеряна" else "Android: смена сети"
                publishStatus()
            }
            override fun onUnavailable() {
                workerStatus = "Android: сеть недоступна"
                publishStatus()
            }
        }
        networkCallback = callback
        try {
            connectivity.registerDefaultNetworkCallback(callback)
            if (connectivity.activeNetwork != null) startWorkers()
        } catch (e: Exception) {
            workerStatus = "Ошибка мониторинга Android: ${errorName(e)}"
            publishStatus()
        }

        monitor = Executors.newSingleThreadScheduledExecutor()
        monitor?.scheduleWithFixedDelay({ runDiagnostics() }, 0, 30, TimeUnit.SECONDS)
    }

    private fun startWorkers() {
        if (!running.get() || !workersStarted.compareAndSet(false, true)) return
        workerStatus = "Загрузка: запускаю 4 потока"
        val pool = Executors.newFixedThreadPool(WORKERS)
        workerPool = pool
        repeat(WORKERS) { pool.execute { downloadLoop() } }
        publishStatus()
    }

    private fun downloadLoop() {
        var failures = 0
        while (running.get()) {
            var connection: HttpURLConnection? = null
            var host = "сервер"
            try {
                val index = Math.floorMod(endpointCursor.getAndIncrement(), DOWNLOAD_URLS.size.toLong()).toInt()
                val base = DOWNLOAD_URLS[index]
                host = URL(base).host
                val separator = if (base.contains("?")) "&" else "?"
                val url = URL(base + separator + "mtm=" + System.currentTimeMillis() + "-" + Thread.currentThread().id)
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 25000
                    useCaches = false
                    instanceFollowRedirects = true
                    setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                    setRequestProperty("Pragma", "no-cache")
                    setRequestProperty("User-Agent", "MobileTrafficMeter/1.3")
                    setRequestProperty("Accept-Encoding", "identity")
                }
                connection.connect()
                val code = connection.responseCode
                if (code !in 200..299) {
                    workerStatus = "Загрузка: $host вернул HTTP $code"
                    publishStatus()
                    failures++
                    sleepQuietly(backoff(failures))
                    continue
                }
                workerStatus = "Загрузка: данные идут с $host"
                publishStatus()
                failures = 0
                connection.inputStream.use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (running.get()) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) totalBytes.addAndGet(count.toLong())
                    }
                }
                if (running.get()) {
                    workerStatus = "Загрузка: $host завершил ответ, переподключаюсь"
                    publishStatus()
                }
            } catch (e: Exception) {
                failures++
                workerStatus = "Загрузка: $host — ${errorName(e)}"
                publishStatus()
                sleepQuietly(backoff(failures))
            } finally {
                connection?.disconnect()
            }
        }
    }

    // Small Range probes check hosts without downloading their large test files.
    private fun probe(urlText: String): String {
        var c: HttpURLConnection? = null
        try {
            c = (URL(urlText).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("Cache-Control", "no-cache, no-store")
                setRequestProperty("User-Agent", "MobileTrafficMeter-Diagnostic/1.3")
            }
            val code = c.responseCode
            return if (code in 200..299) "OK($code)" else "HTTP $code"
        } catch (e: Exception) {
            return errorName(e)
        } finally {
            c?.disconnect()
        }
    }

    private fun runDiagnostics() {
        if (!running.get()) return
        val hostResults = DOWNLOAD_URLS.map { url ->
            val host = URL(url).host
            "$host: ${probe(url)}"
        }
        val internetResults = INTERNET_CHECK_URLS.map { url ->
            val host = URL(url).host
            "$host: ${probe(url)}"
        }
        val hostOk = hostResults.count { it.contains(": OK(") }
        val internetOk = internetResults.count { it.contains(": OK(") }
        diagnosticStatus = when {
            hostOk > 0 -> "Проверка серверов: доступно $hostOk/3"
            internetOk > 0 -> "ВНИМАНИЕ: интернет есть, тестовые серверы недоступны"
            else -> "НЕТ СВЯЗИ: недоступны и тестовые серверы, и контрольные сайты"
        } + "\n" + hostResults.joinToString(" | ") +
            "\nКонтроль интернета: " + internetResults.joinToString(" | ")
        publishStatus()
    }

    private fun errorName(e: Exception): String {
        val message = e.localizedMessage?.take(90)
        return e.javaClass.simpleName + if (message.isNullOrBlank()) "" else ": $message"
    }

    private fun publishStatus() {
        statusText = diagnosticStatus + "\n" + workerStatus
        sendUpdate(0L)
    }

    private fun backoff(failures: Int): Long =
        (1000L * (1L shl failures.coerceAtMost(5))).coerceAtMost(30000L)

    private fun resetCounter() {
        totalBytes.set(0L)
        if (running.get()) {
            sessionStartedAt = System.currentTimeMillis()
            previousSampleAt = sessionStartedAt
            previousSampleBytes = 0L
        } else {
            sessionStartedAt = 0L
            statusText = "Остановлено"
        }
        sendUpdate(0L)
        if (!running.get()) stopSelf()
    }

    private fun stopSession() {
        if (!running.getAndSet(false)) {
            stopSelf()
            return
        }
        networkCallback?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        networkCallback = null
        mainHandler.removeCallbacks(sampler)
        monitor?.shutdownNow()
        monitor = null
        workerPool?.shutdownNow()
        workerPool = null
        workersStarted.set(false)
        statusText = "Остановлено"
        sendUpdate(0L)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendUpdate(bytesPerSecond: Long) {
        val elapsed = if (sessionStartedAt == 0L) 0L else System.currentTimeMillis() - sessionStartedAt
        sendBroadcast(Intent(ACTION_UPDATE).setPackage(packageName)
            .putExtra(EXTRA_BYTES, totalBytes.get())
            .putExtra(EXTRA_BPS, bytesPerSecond)
            .putExtra(EXTRA_ELAPSED, elapsed)
            .putExtra(EXTRA_STATUS, statusText))
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 2,
            Intent(this, TrafficService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
        return builder.setContentTitle("Mobile Traffic Meter")
            .setContentText(message.replace('\n', ' ').take(180))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "СТОП", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun refreshNotification(bytesPerSecond: Long) {
        val mbps = bytesPerSecond * 8.0 / 1_000_000.0
        val gb = totalBytes.get() / 1_000_000_000.0
        val message = String.format(Locale.US, "%.1f Мбит/с • %.3f ГБ", mbps, gb)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun sleepQuietly(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    override fun onDestroy() {
        running.set(false)
        networkCallback?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        networkCallback = null
        mainHandler.removeCallbacks(sampler)
        monitor?.shutdownNow()
        workerPool?.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
