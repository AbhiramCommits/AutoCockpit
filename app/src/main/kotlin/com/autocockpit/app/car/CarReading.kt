package com.autocockpit.app.car

import com.autocockpit.core.domain.VehicleSignal

/** Converts what CarPropertyManager reports into the units and the clock the cockpit uses. */
internal object CarReading {

    /**
     * The car reports speed in m/s, battery charge in Wh and range in m. Returns null when the value
     * cannot be converted, for example a battery charge without a known capacity.
     */
    fun convert(signal: VehicleSignal, raw: Any?, batteryCapacityWh: Float?): Double? {
        val value = when (raw) {
            is Float -> raw.toDouble()
            is Int -> raw.toDouble()
            is Boolean -> if (raw) 1.0 else 0.0
            else -> return null
        }
        return when (signal) {
            is VehicleSignal.Speed -> value * SECONDS_PER_HOUR / METRES_PER_KM
            is VehicleSignal.BatteryLevel ->
                batteryCapacityWh?.takeIf { it > 0f }?.let { (value / it * 100.0).coerceIn(0.0, 100.0) }
            is VehicleSignal.RangeKm -> value / METRES_PER_KM
            is VehicleSignal.HvacTemp, is VehicleSignal.ChargePortOpen -> value
        }
    }

    /** Car timestamps are nanoseconds since boot; samples use wall-clock milliseconds. */
    fun wallClockMillis(eventNanos: Long, bootMillis: Long, nowMillis: Long): Long =
        nowMillis - (bootMillis - eventNanos / NANOS_PER_MILLI).coerceAtLeast(0L)

    private const val SECONDS_PER_HOUR = 3600.0
    private const val METRES_PER_KM = 1000.0
    private const val NANOS_PER_MILLI = 1_000_000L
}
