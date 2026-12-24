package com.autocockpit.app

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autocockpit.app.car.AndroidCarPropertyGateway
import com.autocockpit.app.car.WriteResult
import com.autocockpit.app.ui.UiTags
import com.autocockpit.core.domain.VehicleSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Runs the app on the emulator's real car service; `cmd car_service` plays the vehicle. */
@RunWith(AndroidJUnit4::class)
class CarServiceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var lastSet: String? = null

    @Before
    fun launchOnTheRealCarService() {
        val packageName = instrumentation.targetContext.packageName
        listOf("CAR_SPEED", "CAR_ENERGY").forEach {
            instrumentation.uiAutomation.grantRuntimePermission(packageName, "android.car.permission.$it")
        }
        AppGraph.resetForTests()
        scenario = ActivityScenario.launch(InstrumentedRules.launchIntent())
        compose.onNodeWithTag(UiTags.NAV_SETTINGS).performClick()
    }

    @After
    fun close() {
        setProperty(CHARGE_PORT, "false")
        setProperty(RANGE, "50000")
        scenario.close()
        AppGraph.resetForTests()
    }

    @Test
    fun readsTheRealCarServiceInTheCockpitsUnits() {
        assertTrue(gateway() is AndroidCarPropertyGateway)
        assertNull(AppGraph.get(instrumentation.targetContext).gatewayFallbackReason)

        awaitRow("Speed", "0", "LIVE")
        awaitRow("BatteryLevel", "100", "LIVE") // 150,000 of 150,000 Wh
        setProperty(RANGE, "120000") // m
        awaitRow("RangeKm", "120", "LIVE")
    }

    /** The emulated car keeps driving at 0 m/s, so an injected event is visible only briefly. */
    @Test
    fun receivesInjectedVehicleEvents() {
        awaitSampleDuring(VehicleSignal.Speed, 90.0, "inject-vhal-event $SPEED 25.0") // m/s
        awaitSampleDuring(VehicleSignal.BatteryLevel, 50.0, "inject-vhal-event $BATTERY 75000") // Wh
    }

    @Test
    fun anUnchangedValueStaysLive() {
        setProperty(CHARGE_PORT, "true")
        awaitRow("ChargePortOpen", "Open", "LIVE")
        Thread.sleep(13_000) // longer than the 12 s after which a silent signal is dropped
        awaitRow("ChargePortOpen", "Open", "LIVE")
    }

    @Test
    fun cabinTemperatureIsRefusedToAnOrdinaryApp() {
        val gateway = gateway()
        assertFalse(VehicleSignal.HvacTemp in gateway.supportedSignals())
        assertEquals(
            WriteResult.Rejected("Cabin temperature can only be set by a system app"),
            gateway.writeHvac(21.0),
        )
        awaitRow("HvacTemp", "—", "UNAVAILABLE")
    }

    private fun gateway() = AppGraph.get(instrumentation.targetContext).gateway

    private fun setProperty(id: String, value: String) {
        lastSet = "set-property-value $id 0 $value"
        shell("cmd car_service $lastSet")
    }

    private fun awaitSampleDuring(signal: VehicleSignal, expected: Double, command: String) = runBlocking {
        withTimeout(10_000) {
            val seen = async(Dispatchers.Default) {
                gateway().signals.first { samples -> abs((samples[signal]?.value ?: -1.0) - expected) < 0.01 }
            }
            while (!seen.isCompleted) {
                shell("cmd car_service $command")
                delay(100)
            }
        }
        record(signal.toString(), expected.toString(), command)
    }

    /** Read back from logcat into results/car_service.jsonl. */
    private fun record(signal: String, seen: String, command: String? = lastSet) {
        val vehicle = command?.let { "\"vehicle\":\"cmd car_service $it\"," }.orEmpty()
        Log.i("AutoCockpitBenchmark", "AUTOCOCKPIT_CAR_JSON:{$vehicle\"signal\":\"$signal\",\"app\":\"$seen\"}")
    }

    private fun awaitRow(signal: String, value: String, tier: String) {
        val row = hasTestTag(UiTags.signalRow(signal)) and
            hasAnyDescendant(hasText(value, substring = true)) and
            hasAnyDescendant(hasText(tier, substring = true))
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty()) {
                record(signal, "$value $tier")
                return
            }
            Thread.sleep(50)
        }
        fail("$signal did not show $value $tier; samples: ${gateway().signals.value}")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private companion object {
        const val SPEED = "0x11600207"
        const val BATTERY = "0x11600309"
        const val RANGE = "0x11600308"
        const val CHARGE_PORT = "0x1120030a"
    }
}
