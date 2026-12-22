package com.cvabm.batteryhealth

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

object HealthParser {
    private val reCycleLine = Regex("""(?i)cycle count:\s*(\d+)""")
    private val reFullLine = Regex("""(?i)(?:^|\s)Full charge:\s*(\d+)""")
    private val reCycleInfo = Regex("""batteryCycleCount:\s*(\d+)""")
    private val reFullUAh = Regex("""batteryFullChargeUah:\s*(\d+)""")
    private val reDesignUAh = Regex("""batteryFullChargeDesignCapacityUah:\s*(\d+)""")
    private val reLearnedMAh = Regex("""Last learned battery capacity:\s*([0-9.]+)\s*mAh""")
    private val reBatteryLine = Regex("""(?m)^\s*([A-Za-z ]+):\s*(.+)\s*$""")
    private val reSysfsNumber = Regex("""(-?\d+)""")

    fun parseHealthText(text: String): HealthSample {
        var fullUAh = 0L
        var designUAh = 0L
        var cycles = 0
        var hasFull = false
        var hasDesign = false
        var hasCycles = false

        reDesignUAh.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            if (it > 0) {
                designUAh = it
                hasDesign = true
            }
        }
        reFullUAh.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            if (it > 0) {
                fullUAh = it
                hasFull = true
            }
        }
        if (!hasFull) {
            reFullLine.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
                if (it > 0) {
                    fullUAh = it
                    hasFull = true
                }
            }
        }
        if (!hasFull) {
            reLearnedMAh.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let {
                if (it > 0) {
                    fullUAh = (it * 1000).toLong()
                    hasFull = true
                }
            }
        }
        reCycleInfo.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            cycles = it
            hasCycles = true
        }
        if (!hasCycles) {
            reCycleLine.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                cycles = it
                hasCycles = true
            }
        }
        return HealthSample(fullUAh, designUAh, cycles, hasFull, hasDesign, hasCycles)
    }

    fun parseSysfs(chargeFull: String?, chargeFullDesign: String?, cycleCount: String?): HealthSample {
        val full = parseSysfsCapacity(chargeFull)
        val design = parseSysfsCapacity(chargeFullDesign)
        val cycles = cycleCount?.let { reSysfsNumber.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
        return HealthSample(
            fullUAh = full ?: 0,
            designUAh = design ?: 0,
            cycles = cycles ?: 0,
            hasFull = full != null && full > 0,
            hasDesign = design != null && design > 0,
            hasCycles = cycles != null && cycles >= 0,
        )
    }

    fun parseLiveBatteryDump(text: String): LiveBattery {
        val kv = mutableMapOf<String, String>()
        reBatteryLine.findAll(text).forEach { match ->
            kv[match.groupValues[1].trim()] = match.groupValues[2].trim()
        }
        val tempRaw = kv["temperature"]?.toIntOrNull() ?: 0
        val usb = kv["USB powered"] == "true"
        val ac = kv["AC powered"] == "true"
        val status = when (kv["status"]) {
            "2" -> "充电中"
            "3" -> "放电中"
            "4" -> "未充电"
            "5" -> "已充满"
            else -> if (usb || ac) "充电中" else "使用中"
        }
        return LiveBattery(
            level = kv["level"]?.toIntOrNull() ?: 0,
            temperature = if (tempRaw != 0) tempRaw / 10.0 else 0.0,
            voltageMv = kv["voltage"]?.toIntOrNull() ?: 0,
            status = status,
        )
    }

    fun parseBugreportZip(path: String): HealthSample {
        // Xiaomi bugreports can contain duplicate zip entries. ZipFile rejects those.
        ZipInputStream(File(path).inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val base = entry.name.replace('\\', '/').substringAfterLast('/')
                if (base.startsWith("bugreport-") && base.endsWith(".txt")) {
                    return parseHealthReader(BufferedReader(InputStreamReader(zip)))
                }
            }
        }
        throw IllegalStateException("bugreport 里没有找到主报告文本")
    }

    fun parseHealthReader(reader: BufferedReader): HealthSample {
        val collected = StringBuilder()
        val hal = StringBuilder()
        var inHal = false
        var halSample: HealthSample? = null
        reader.forEachLine { line ->
            if (halSample != null) return@forEachLine
            if (line.contains("DUMP OF SERVICE android.hardware.health.IHealth/default")) {
                inHal = true
                hal.setLength(0)
            }
            if (inHal) {
                hal.append(line).append('\n')
                if (line.contains("was the duration of dumpsys android.hardware.health.IHealth/default")) {
                    val sample = parseHealthText(hal.toString())
                    if (sample.hasFull) {
                        halSample = sample
                    }
                    inHal = false
                }
                return@forEachLine
            }
            if (line.contains("batteryFullChargeUah:") ||
                line.contains("Full charge:") ||
                line.contains("cycle count:") ||
                line.contains("Last learned battery capacity:") ||
                line.contains("batteryFullChargeDesignCapacityUah:")
            ) {
                collected.append(line).append('\n')
            }
        }
        halSample?.let { return it }
        val sample = parseHealthText(collected.toString())
        if (!sample.hasFull) {
            throw IllegalStateException("报告里没有读到满电容量")
        }
        return sample
    }

    fun uahToMAh(uah: Long): Double {
        if (uah <= 0) return 0.0
        return if (uah > 20000) uah / 1000.0 else uah.toDouble()
    }

    fun buildResult(live: LiveBattery, sample: HealthSample, source: String): HealthResult {
        val full = if (sample.hasFull) uahToMAh(sample.fullUAh) else 0.0
        val design = if (sample.hasDesign) uahToMAh(sample.designUAh) else 0.0
        val hasHealth = sample.hasFull && sample.hasDesign && design > 0
        val pct = if (hasHealth) full / design * 100 else 0.0
        val formula = if (hasHealth) {
            "${full.roundToInt()} ÷ ${design.roundToInt()} = ${"%.1f".format(pct)}%"
        } else {
            ""
        }
        val (advice, level) = adviceFor(hasHealth, pct)
        return HealthResult(
            live = live,
            fullMAh = full,
            designMAh = design,
            healthPct = pct,
            cycles = sample.cycles,
            hasFull = sample.hasFull,
            hasDesign = sample.hasDesign,
            hasHealth = hasHealth,
            hasCycles = sample.hasCycles,
            source = source,
            advice = advice,
            adviceLevel = level,
            formula = formula,
        )
    }

    fun adviceFor(hasHealth: Boolean, pct: Double): Pair<String, String> {
        if (!hasHealth) {
            return "已经读到部分电池数据，但还算不出健康度百分比。" to "unknown"
        }
        return when {
            pct >= 90 -> "健康状况很好，暂时不用换电池。" to "good"
            pct >= 80 -> "有正常老化，还能继续用，先观察续航即可。" to "ok"
            pct >= 70 -> "容量偏低，建议更换电池。" to "warn"
            else -> "容量明显不足，建议尽快更换电池。" to "bad"
        }
    }

    private fun parseSysfsCapacity(raw: String?): Long? {
        val value = raw?.let { reSysfsNumber.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() } ?: return null
        if (value <= 0) return null
        // sysfs is usually µAh; some kernels already report mAh.
        return value
    }
}
