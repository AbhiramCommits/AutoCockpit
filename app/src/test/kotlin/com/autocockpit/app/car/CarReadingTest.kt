package com.autocockpit.app.car

import com.autocockpit.core.domain.VehicleSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarReadingTest {

    @Test
    fun convertsTheCarsUnitsToTheCockpits() {
        assertEquals(90.0, CarReading.convert(VehicleSignal.Speed, 25f, null)!!, 1e-6)
        assertEquals(50.0, CarReading.convert(VehicleSignal.BatteryLevel, 75_000f, 150_000f)!!, 1e-6)
        assertEquals(120.0, CarReading.convert(VehicleSignal.RangeKm, 120_000f, null)!!, 1e-6)
        assertEquals(21.5, CarReading.convert(VehicleSignal.HvacTemp, 21.5f, null)!!, 1e-6)
        assertEquals(1.0, CarReading.convert(VehicleSignal.ChargePortOpen, true, null)!!, 1e-6)
    }

    @Test
    fun hasNoBatteryPercentageWithoutACapacity() {
        assertNull(CarReading.convert(VehicleSignal.BatteryLevel, 75_000f, null))
        assertNull(CarReading.convert(VehicleSignal.BatteryLevel, 75_000f, 0f))
    }

    @Test
    fun ignoresValuesOfAnUnexpectedType() {
        assertNull(CarReading.convert(VehicleSignal.Speed, "fast", null))
        assertNull(CarReading.convert(VehicleSignal.Speed, null, null))
    }

    @Test
    fun movesNanosecondsSinceBootToTheWallClock() {
        // The event is 2 s older than now.
        assertEquals(998_000L, CarReading.wallClockMillis(8_000_000_000L, 10_000L, 1_000_000L))
        // An event from the near future counts as now.
        assertEquals(1_000_000L, CarReading.wallClockMillis(10_500_000_000L, 10_000L, 1_000_000L))
    }
}
