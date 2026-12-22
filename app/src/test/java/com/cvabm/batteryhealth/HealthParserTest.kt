package com.cvabm.batteryhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HealthParserTest {
    @Test
    fun parseHealthHalDump() {
        val text = """
            DUMP OF SERVICE android.hardware.health.IHealth/default:
            cycle count: 1556
            Full charge: 3722000
            getHealthInfo -> HealthInfo{batteryCycleCount: 1556, batteryFullChargeUah: 3722000, batteryFullChargeDesignCapacityUah: 5000000}
            --------- 0.034s was the duration of dumpsys android.hardware.health.IHealth/default
        """.trimIndent()
        val sample = HealthParser.parseHealthText(text)
        assertTrue(sample.hasFull)
        assertEquals(3722000, sample.fullUAh)
        assertTrue(sample.hasDesign)
        assertEquals(5000000, sample.designUAh)
        assertTrue(sample.hasCycles)
        assertEquals(1556, sample.cycles)

        val result = HealthParser.buildResult(LiveBattery(), sample, "test")
        assertTrue(result.hasHealth)
        assertEquals(74.4, result.healthPct, 0.1)
        assertEquals("warn", result.adviceLevel)
    }

    @Test
    fun parseLiveBattery() {
        val text = """
            Current Battery Service state:
              AC powered: false
              USB powered: true
              status: 2
              health: 2
              level: 50
              voltage: 3818
              temperature: 285
        """.trimIndent()
        val live = HealthParser.parseLiveBatteryDump(text)
        assertEquals(50, live.level)
        assertEquals(3818, live.voltageMv)
        assertEquals(28.5, live.temperature, 0.01)
        assertEquals("充电中", live.status)
    }

    @Test
    fun parseBugreportZipWithDuplicateEntries() {
        val zip = File.createTempFile("bugreport-dup", ".zip")
        zip.deleteOnExit()
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("FS/data/anr/dup"))
            out.write("one".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("FS/data/anr/dup"))
            out.write("two".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("bugreport-vermeer-test.txt"))
            out.write(
                """
                DUMP OF SERVICE android.hardware.health.IHealth/default:
                cycle count: 1556
                Full charge: 3722000
                getHealthInfo -> HealthInfo{batteryCycleCount: 1556, batteryFullChargeUah: 3722000, batteryFullChargeDesignCapacityUah: 5000000}
                --------- 0.034s was the duration of dumpsys android.hardware.health.IHealth/default
                """.trimIndent().toByteArray(),
            )
            out.closeEntry()
        }

        val sample = HealthParser.parseBugreportZip(zip.absolutePath)
        assertTrue(sample.hasFull)
        assertEquals(3722000, sample.fullUAh)
        assertTrue(sample.hasDesign)
        assertEquals(5000000, sample.designUAh)
        assertTrue(sample.hasCycles)
        assertEquals(1556, sample.cycles)
    }
}
