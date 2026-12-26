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
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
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
        private const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=10000000"
        private const val WORKERS = 4
    }

    private lateinit var connectivity: ConnectivityManager
    private val running = AtomicBoolean(false)
    private val workersStarted = AtomicBoolean(false)
    private val totalBytes = AtomicLong(0L)
    private val executor: ExecutorService = Executors.newFixedThreadPool(WORKERS)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var cellularNetwork: Network? = null
    @Volatile private var statusText = "Остановлено"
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
            val speed = ((current - previousSampleBytes) * 1000L) / interval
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
        sessionStartedAt = System.currentTimeMillis()
        previousSampleAt = sessionStartedAt
        previousSampleBytes = 0L
        statusText = "Ожидание мобильной сети"
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, buildNotification(statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(statusText))
        }
        mainHandler.post(sampler)

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = connectivity.getNetworkCapabilities(network)
                if (running.get() && caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) {
                    cellularNetwork = network
                    statusText = "Мобильная сеть подключена — загрузка идёт"
                    if (workersStarted.compareAndSet(false, true)) {
                        repeat(WORKERS) { executor.execute { downloadLoop() } }
                    }
                    sendUpdate(0L)
                }
            }

            override fun onLost(network: Network) {
                if (cellularNetwork == network) {
                    cellularNetwork = null
                    statusText = "Мобильная сеть потеряна — ожидание"
                    sendUpdate(0L)
                }
            }

            override fun onUnavailable() {
                statusText = "Мобильная сеть недоступна"
                sendUpdate(0L)
            }
        }
        networkCallback = callback
        try {
            connectivity.requestNetwork(request, callback)
        } catch (e: Exception) {
            statusText = "Ошибка подключения: " + (e.localizedMessage ?: "неизвестно")
            sendUpdate(0L)
        }
    }

    private fun downloadLoop() {
        while (running.get()) {
            val network = cellularNetwork
            if (network == null) {
                sleepQuietly(400L)
                continue
            }
            var connection: HttpURLConnection? = null
            try {
                connection = network.openConnection(URL(DOWNLOAD_URL)) as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 5000
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store")
                connection.setRequestProperty("Pragma", "no-cache")
                connection.setRequestProperty("User-Agent", "MobileTrafficMeter/1.0")
                connection.connect()
                if (connection.responseCode in 200..299) {
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (running.get() && cellularNetwork == network) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) totalBytes.addAndGet(count.toLong())
                        }
                    }
                } else {
                    sleepQuietly(700L)
                }
            } catch (_: Exception) {
                sleepQuietly(700L)
            } finally {
                connection?.disconnect()
            }
        }
    }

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
        cellularNetwork = null
        networkCallback?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        networkCallback = null
        mainHandler.removeCallbacks(sampler)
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
            .setContentText(message)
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
        try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    }

    override fun onDestroy() {
        running.set(false)
        cellularNetwork = null
        networkCallback?.let { try { connectivity.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        networkCallback = null
        mainHandler.removeCallbacks(sampler)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
