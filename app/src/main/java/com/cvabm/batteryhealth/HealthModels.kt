package com.cvabm.batteryhealth

data class LiveBattery(
    val level: Int = 0,
    val temperature: Double = 0.0,
    val voltageMv: Int = 0,
    val status: String = "未知",
)

data class HealthSample(
    val fullUAh: Long = 0,
    val designUAh: Long = 0,
    val cycles: Int = 0,
    val hasFull: Boolean = false,
    val hasDesign: Boolean = false,
    val hasCycles: Boolean = false,
) {
    fun merge(other: HealthSample): HealthSample = HealthSample(
        fullUAh = if (hasFull) fullUAh else other.fullUAh,
        designUAh = if (hasDesign) designUAh else other.designUAh,
        cycles = if (hasCycles) cycles else other.cycles,
        hasFull = hasFull || other.hasFull,
        hasDesign = hasDesign || other.hasDesign,
        hasCycles = hasCycles || other.hasCycles,
    )
}

data class HealthResult(
    val live: LiveBattery,
    val fullMAh: Double = 0.0,
    val designMAh: Double = 0.0,
    val healthPct: Double = 0.0,
    val cycles: Int = 0,
    val hasFull: Boolean = false,
    val hasDesign: Boolean = false,
    val hasHealth: Boolean = false,
    val hasCycles: Boolean = false,
    val source: String = "",
    val advice: String = "",
    val adviceLevel: String = "unknown",
    val formula: String = "",
)
