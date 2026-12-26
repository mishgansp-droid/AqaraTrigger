package ru.mishgansp.mobiletrafficmeter

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var speedView: TextView
    private lateinit var totalView: TextView
    private lateinit var timeView: TextView
    private lateinit var statusView: TextView

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TrafficService.ACTION_UPDATE) return
            val bytes = intent.getLongExtra(TrafficService.EXTRA_BYTES, 0L)
            val bps = intent.getLongExtra(TrafficService.EXTRA_BPS, 0L)
            val elapsedMs = intent.getLongExtra(TrafficService.EXTRA_ELAPSED, 0L)
            totalView.text = String.format(Locale.US, "%.3f ГБ", bytes / 1_000_000_000.0)
            speedView.text = String.format(Locale.US, "%.2f Мбит/с", bps * 8.0 / 1_000_000.0)
            val seconds = elapsedMs / 1000L
            timeView.text = String.format(Locale.US, "%02d:%02d:%02d",
                seconds / 3600, (seconds % 3600) / 60, seconds % 60)
            statusView.text = intent.getStringExtra(TrafficService.EXTRA_STATUS) ?: "—"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val filter = IntentFilter(TrafficService.ACTION_UPDATE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
        buildScreen()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 36, 28, 24)
        }
        fun addText(value: String, size: Float, color: Int = 0xFF202124.toInt()): TextView {
            val view = TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
                setPadding(0, 9, 0, 9)
            }
            root.addView(view)
            return view
        }
        addText("MOBILE TRAFFIC METER", 22f)
        statusView = addText("Остановлено", 15f, 0xFF666666.toInt())
        addText("ТЕКУЩАЯ СКОРОСТЬ", 13f, 0xFF666666.toInt())
        speedView = addText("0,00 Мбит/с", 34f, 0xFF16834A.toInt())
        addText("СКАЧАНО ЗА СЕССИЮ", 13f, 0xFF666666.toInt())
        totalView = addText("0,000 ГБ", 30f)
        addText("ВРЕМЯ СЕССИИ", 13f, 0xFF666666.toInt())
        timeView = addText("00:00:00", 23f)
        addButton(root, "СТАРТ", TrafficService.ACTION_START)
        addButton(root, "СТОП", TrafficService.ACTION_STOP)
        addButton(root, "СБРОС", TrafficService.ACTION_RESET)
        addText("Текущее подключение Android, включая VPN. Диагностика серверов обновляется каждые 30 секунд.", 13f, 0xFF666666.toInt())
        addText("Следите за остатком пакета и условиями тарифа оператора.", 12f, 0xFFB3261E.toInt())
        setContentView(root)
    }

    private fun addButton(root: LinearLayout, caption: String, action: String) {
        val button = Button(this).apply {
            text = caption
            setOnClickListener {
                val serviceIntent = Intent(this@MainActivity, TrafficService::class.java).setAction(action)
                if (Build.VERSION.SDK_INT >= 26 && action == TrafficService.ACTION_START) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            }
        }
        root.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 5 })
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}
