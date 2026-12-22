package com.cvabm.batteryhealth

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var collector: BatteryCollector

    private lateinit var deviceText: TextView
    private lateinit var healthValue: TextView
    private lateinit var formulaText: TextView
    private lateinit var adviceText: TextView
    private lateinit var sourceText: TextView
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var checkButton: Button
    private lateinit var shizukuButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var checking = false
    private var checkStartedAt = 0L
    private var lastStatusMessage = ""
    private val elapsedTick = object : Runnable {
        override fun run() {
            if (!checking) return
            statusText.text = "$lastStatusMessage  ·  已用时 ${formatDuration(System.currentTimeMillis() - checkStartedAt)}"
            handler.postDelayed(this, 1000)
        }
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == ShizukuShell.REQUEST_CODE) {
                runOnUiThread {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        statusText.text = "Shizuku 已授权，可以开始检测。"
                    } else {
                        statusText.text = "Shizuku 授权被拒绝。"
                    }
                    refreshShizukuState()
                }
            }
        }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshShizukuState() }
    }

    private val deadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshShizukuState() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        collector = BatteryCollector(this)

        deviceText = findViewById(R.id.deviceText)
        healthValue = findViewById(R.id.healthValue)
        formulaText = findViewById(R.id.formulaText)
        adviceText = findViewById(R.id.adviceText)
        sourceText = findViewById(R.id.sourceText)
        statusText = findViewById(R.id.statusText)
        progressBar = findViewById(R.id.progressBar)
        checkButton = findViewById(R.id.checkButton)
        shizukuButton = findViewById(R.id.shizukuButton)

        bindMetric(R.id.fullMetric, getString(R.string.label_full), "--")
        bindMetric(R.id.designMetric, getString(R.string.label_design), "--")
        bindMetric(R.id.cycleMetric, getString(R.string.label_cycles), "--")
        bindMetric(R.id.levelMetric, getString(R.string.label_level), "--")
        bindMetric(R.id.tempMetric, getString(R.string.label_temp), "--")
        bindMetric(R.id.voltageMetric, getString(R.string.label_voltage), "--")
        bindMetric(R.id.statusMetric, getString(R.string.label_status), "--")

        deviceText.text = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        showLive(collector.readLiveBattery())

        checkButton.setOnClickListener { startCheck() }
        shizukuButton.setOnClickListener { requestShizuku() }

        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        refreshShizukuState()
    }

    override fun onResume() {
        super.onResume()
        showLive(collector.readLiveBattery())
        refreshShizukuState()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        checking = false
        handler.removeCallbacks(elapsedTick)
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun startCheck() {
        if (!ShizukuShell.isAvailable()) {
            statusText.text = "Shizuku 未运行。请先打开 Shizuku 并启动服务。"
            return
        }
        if (!ShizukuShell.hasPermission()) {
            requestShizuku()
            return
        }
        checkButton.isEnabled = false
        checkButton.text = getString(R.string.checking)
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        checking = true
        checkStartedAt = System.currentTimeMillis()
        lastStatusMessage = "正在检测…"
        statusText.text = "$lastStatusMessage  ·  已用时 0 秒"
        handler.removeCallbacks(elapsedTick)
        handler.postDelayed(elapsedTick, 1000)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        executor.execute {
            try {
                val result = collector.collect { message, pct ->
                    runOnUiThread {
                        lastStatusMessage = message
                        statusText.text = "$message  ·  已用时 ${formatDuration(System.currentTimeMillis() - checkStartedAt)}"
                        progressBar.progress = pct
                    }
                }
                runOnUiThread { showResult(result) }
            } catch (e: Exception) {
                runOnUiThread {
                    val elapsed = formatDuration(System.currentTimeMillis() - checkStartedAt)
                    statusText.text = "${e.message ?: "检测失败"}  ·  用时 $elapsed"
                    adviceText.text = e.message ?: "检测失败"
                }
            } finally {
                runOnUiThread {
                    checking = false
                    handler.removeCallbacks(elapsedTick)
                    checkButton.isEnabled = true
                    checkButton.text = getString(R.string.check)
                    progressBar.visibility = View.GONE
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    private fun requestShizuku() {
        if (!ShizukuShell.isAvailable()) {
            statusText.text = "Shizuku 未运行。请先打开 Shizuku 并启动服务。"
            return
        }
        if (ShizukuShell.hasPermission()) {
            statusText.text = "Shizuku 已授权。"
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            statusText.text = "请在弹出的窗口里允许本应用使用 Shizuku。"
        }
        ShizukuShell.requestPermission()
    }

    private fun refreshShizukuState() {
        shizukuButton.visibility = if (ShizukuShell.isAvailable() && ShizukuShell.hasPermission()) {
            View.GONE
        } else {
            View.VISIBLE
        }
        statusText.text = when {
            !ShizukuShell.isAvailable() -> "Shizuku 未运行。打开 Shizuku 并启动后即可检测。"
            !ShizukuShell.hasPermission() -> "需要先授权 Shizuku，才能读取电池健康数据。"
            statusText.text.isNullOrBlank() -> "Shizuku 已就绪。"
            else -> statusText.text
        }
    }

    private fun showLive(live: LiveBattery) {
        bindMetric(R.id.levelMetric, getString(R.string.label_level), "${live.level}%")
        bindMetric(R.id.tempMetric, getString(R.string.label_temp), if (live.temperature > 0) "${"%.1f".format(live.temperature)}℃" else "--")
        bindMetric(R.id.voltageMetric, getString(R.string.label_voltage), if (live.voltageMv > 0) "${live.voltageMv} mV" else "--")
        bindMetric(R.id.statusMetric, getString(R.string.label_status), live.status)
    }

    private fun showResult(result: HealthResult) {
        showLive(result.live)
        healthValue.text = if (result.hasHealth) "%.1f".format(result.healthPct) else "--"
        healthValue.setTextColor(
            ContextCompat.getColor(
                this,
                when (result.adviceLevel) {
                    "good", "ok" -> R.color.accent
                    "warn" -> R.color.warn
                    "bad" -> R.color.bad
                    else -> R.color.text
                },
            ),
        )
        formulaText.text = result.formula
        adviceText.text = result.advice
        sourceText.text = "${getString(R.string.label_source)}：${result.source}"
        bindMetric(R.id.fullMetric, getString(R.string.label_full), if (result.hasFull) "${result.fullMAh.roundToInt()} mAh" else "--")
        bindMetric(R.id.designMetric, getString(R.string.label_design), if (result.hasDesign) "${result.designMAh.roundToInt()} mAh" else "--")
        bindMetric(R.id.cycleMetric, getString(R.string.label_cycles), if (result.hasCycles) result.cycles.toString() else "--")
        statusText.text = "检测完成，用时 ${formatDuration(System.currentTimeMillis() - checkStartedAt)}"
        progressBar.progress = 100
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000).toInt().coerceAtLeast(0)
        val min = totalSec / 60
        val sec = totalSec % 60
        return if (min > 0) "${min} 分 ${sec} 秒" else "${sec} 秒"
    }

    private fun bindMetric(includeId: Int, label: String, value: String) {
        val root = findViewById<LinearLayout>(includeId)
        root.findViewById<TextView>(R.id.metricValue).text = value
        root.findViewById<TextView>(R.id.metricLabel).text = label
    }
}
