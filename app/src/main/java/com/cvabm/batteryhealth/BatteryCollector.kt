package com.cvabm.batteryhealth

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File

class BatteryCollector(private val context: Context) {
    fun readLiveBattery(): LiveBattery {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val manager = context.getSystemService(BatteryManager::class.java)
        val level = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?: intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            ?: 0
        val temp = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val status = when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
            BatteryManager.BATTERY_STATUS_FULL -> "已充满"
            else -> "未知"
        }
        return LiveBattery(level, temp, voltage, status)
    }

    fun readDesignCapacityMAh(): Double? {
        return try {
            val clazz = Class.forName("com.android.internal.os.PowerProfile")
            val profile = clazz.getConstructor(Context::class.java).newInstance(context)
            val value = clazz.getMethod("getBatteryCapacity").invoke(profile) as Double
            if (value > 0) value else null
        } catch (_: Throwable) {
            null
        }
    }

    fun collect(onProgress: (String, Int) -> Unit): HealthResult {
        val live = readLiveBattery()
        if (!ShizukuShell.isAvailable()) {
            throw IllegalStateException("Shizuku 未运行。请先打开 Shizuku 并启动服务。")
        }
        if (!ShizukuShell.hasPermission()) {
            throw IllegalStateException("还没有 Shizuku 授权。请先点下方按钮授权。")
        }

        var sample = HealthSample()
        val sources = mutableListOf<String>()

        onProgress("正在读取电池服务…", 8)
        val batteryDump = ShizukuShell.exec("dumpsys battery")
        if (batteryDump.stdout.isNotBlank()) {
            sample = sample.merge(HealthParser.parseHealthText(batteryDump.stdout))
        }

        onProgress("正在读取健康服务…", 16)
        val halDump = ShizukuShell.exec("dumpsys android.hardware.health.IHealth/default")
        if (!halDump.text.contains("FAILED_TRANSACTION") && halDump.text.isNotBlank()) {
            val halSample = HealthParser.parseHealthText(halDump.text)
            if (halSample.hasFull || halSample.hasCycles) {
                sample = sample.merge(halSample)
                sources += "健康服务"
            }
        }

        onProgress("正在读取电池节点…", 24)
        val sysfs = HealthParser.parseSysfs(
            readSysfs("charge_full") ?: readSysfs("energy_full"),
            readSysfs("charge_full_design") ?: readSysfs("energy_full_design"),
            readSysfs("cycle_count"),
        )
        if (sysfs.hasFull || sysfs.hasCycles) {
            sample = sample.merge(sysfs)
            sources += "sysfs"
        }

        if (!sample.hasFull || !sample.hasCycles) {
            onProgress("普通接口读不到完整容量，开始抓取系统日志…", 30)
            val zip = File(context.cacheDir, "bugreport-battery.zip")
            captureBugreport(zip, onProgress)
            onProgress("正在解析系统日志…", 94)
            sample = sample.merge(HealthParser.parseBugreportZip(zip.absolutePath))
            sources += "系统日志"
        }

        if (!sample.hasDesign) {
            val designMAh = readDesignCapacityMAh()
            if (designMAh != null) {
                sample = sample.copy(
                    designUAh = (designMAh * 1000).toLong(),
                    hasDesign = true,
                )
                sources += "设计容量"
            }
        }

        if (!sample.hasFull) {
            throw IllegalStateException("没有读到满电容量。请确认 Shizuku 已授权后再试一次。")
        }

        val source = if (sources.isEmpty()) "dumpsys battery" else sources.joinToString(" + ")
        return HealthParser.buildResult(live, sample, source)
    }

    private fun readSysfs(name: String): String? {
        val result = ShizukuShell.exec("cat /sys/class/power_supply/battery/$name")
        val text = result.stdout.trim()
        if (!result.ok || text.isBlank() || text.contains("Permission denied") || text.contains("No such file")) {
            return null
        }
        return text
    }

    private fun captureBugreport(dest: File, onProgress: (String, Int) -> Unit) {
        dest.delete()
        onProgress("正在生成系统日志…", 35)
        val result = ShizukuShell.exec("bugreportz -p", 8 * 60_000) { line ->
            val progress = Regex("""PROGRESS[:\s]+(\d+)(?:/(\d+))?""", RegexOption.IGNORE_CASE).find(line)
            if (progress != null) {
                val current = progress.groupValues[1].toIntOrNull() ?: 0
                val total = progress.groupValues.getOrNull(2)?.toIntOrNull() ?: 100
                val reportPct = if (total > 0) (current * 100 / total).coerceIn(0, 100) else 0
                val pct = 35 + (reportPct * 50 / 100)
                onProgress("正在生成系统日志 $reportPct%", pct.coerceIn(35, 85))
            }
        }
        val output = result.text
        val okPath = Regex("""OK:(.+\.zip)""").find(output)?.groupValues?.getOrNull(1)?.trim()
        onProgress("系统日志已生成，正在拷贝…", 88)

        val sourcePath = okPath ?: findLatestBugreport()
        if (sourcePath.isNullOrBlank()) {
            throw IllegalStateException("系统日志生成失败：${output.ifBlank { "没有返回文件路径" }}")
        }

        ShizukuShell.copyRemoteFile(sourcePath, dest)
        if (!dest.exists() || dest.length() < 1024 * 1024) {
            throw IllegalStateException("系统日志拷贝失败，文件不完整。")
        }
        dest.inputStream().use { input ->
            val header = ByteArray(2)
            if (input.read(header) != 2 || header[0] != 'P'.code.toByte() || header[1] != 'K'.code.toByte()) {
                throw IllegalStateException("系统日志不是有效的 zip 文件。")
            }
        }
    }

    private fun findLatestBugreport(): String? {
        val listing = ShizukuShell.exec(
            "ls -t /data/user_de/0/com.android.shell/files/bugreports/bugreport-*.zip /bugreports/bugreport-*.zip /data/local/tmp/bugreport-*.zip 2>/dev/null | head -n 1"
        )
        return listing.stdout.lineSequence().map { it.trim() }.firstOrNull { it.endsWith(".zip") }
    }
}
