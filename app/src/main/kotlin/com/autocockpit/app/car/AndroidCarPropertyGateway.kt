package com.autocockpit.app.car

import android.car.Car
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyConfig
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.autocockpit.app.clock.Clock
import com.autocockpit.core.domain.SampleStatus
import com.autocockpit.core.domain.SignalSample
import com.autocockpit.core.domain.VehicleSignal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Real CarPropertyManager binding. Only this class references android.car, so the rest of the app
 * (and every JVM test) runs without it. Construction throws when the car service is absent;
 * [CarPropertyGatewayFactory] catches that and falls back to the fake feed.
 *
 * A property the app may not read has no config. [start] skips it and picks it up when called again
 * after the permission was granted.
 */
class AndroidCarPropertyGateway(
    context: Context,
    private val clock: Clock,
) : CarPropertyGateway {

    private val handler = Handler(Looper.getMainLooper())
    private val car: Car = Car.createCar(context.applicationContext, handler)
        ?: throw IllegalStateException("Car.createCar returned null")
    private val manager: CarPropertyManager = car.getCarManager(Car.PROPERTY_SERVICE) as? CarPropertyManager
        ?: throw IllegalStateException("CarPropertyManager unavailable")

    private val _signals = MutableStateFlow<Map<VehicleSignal, SignalSample>>(emptyMap())
    override val signals: StateFlow<Map<VehicleSignal, SignalSample>> = _signals.asStateFlow()

    override val info: GatewayInfo = GatewayInfo(
        available = true,
        implementation = "AndroidCarPropertyGateway",
        fallbackReason = null,
    )

    private class Subscription(
        val signal: VehicleSignal,
        val propertyId: Int,
        /** Zone to show. Temperature has one per seat group; the others are global. */
        val areaId: Int,
        val onChangeOnly: Boolean,
    )

    @Volatile
    private var subscriptions: List<Subscription> = emptyList()

    @Volatile
    private var batteryCapacityWh: Float? = null

    private val callback = object : CarPropertyManager.CarPropertyEventCallback {
        override fun onChangeEvent(value: CarPropertyValue<*>) {
            subscriptions.firstOrNull { it.propertyId == value.propertyId && it.areaId == value.areaId }
                ?.let { emit(it.signal, value) }
        }

        override fun onErrorEvent(propertyId: Int, zone: Int) {
            subscriptions.firstOrNull { it.propertyId == propertyId }
                ?.let { emit(it.signal, null, SampleStatus.ERROR, clock.nowMillis()) }
        }
    }

    /**
     * Properties such as the charge port are only reported when they change. Reading them once a
     * second tells an unchanged value apart from a car service that stopped answering.
     */
    private val poll = object : Runnable {
        override fun run() {
            subscriptions.filter { it.onChangeOnly }.forEach { read(it, seenNow = true) }
            handler.postDelayed(this, POLL_MILLIS)
        }
    }

    override fun supportedSignals(): Set<VehicleSignal> = subscriptions.map { it.signal }.toSet()

    override fun start() {
        batteryCapacityWh = batteryCapacityWh ?: runCatching {
            manager.getFloatProperty(VehiclePropertyIds.INFO_EV_BATTERY_CAPACITY, 0)
        }.getOrNull()
        val active = supportedSignals()
        PROPERTY_IDS.filterKeys { it !in active }.forEach { (signal, id) ->
            val config = configOf(id)
            if (config == null) {
                Log.i(TAG, "$signal is not available to this app")
                return@forEach
            }
            val subscription = Subscription(
                signal = signal,
                propertyId = id,
                areaId = config.areaIds.firstOrNull() ?: 0,
                onChangeOnly = config.changeMode != CarPropertyConfig.VEHICLE_PROPERTY_CHANGE_MODE_CONTINUOUS,
            )
            subscriptions = subscriptions + subscription
            read(subscription, seenNow = false)
            runCatching { manager.registerCallback(callback, id, RATE_HZ) }
                .onFailure { Log.w(TAG, "registerCallback failed for $signal: ${it.message}") }
        }
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, POLL_MILLIS)
    }

    override fun stop() {
        handler.removeCallbacks(poll)
        runCatching { manager.unregisterCallback(callback) }
        subscriptions = emptyList()
    }

    override fun writeHvac(tempCelsius: Double): WriteResult {
        val config = configOf(VehiclePropertyIds.HVAC_TEMPERATURE_SET)
            ?: return WriteResult.Rejected("Cabin temperature can only be set by a system app")
        return runCatching {
            config.areaIds.forEach { area ->
                manager.setProperty(
                    Float::class.javaObjectType,
                    VehiclePropertyIds.HVAC_TEMPERATURE_SET,
                    area,
                    tempCelsius.toFloat(),
                )
            }
            WriteResult.Accepted as WriteResult
        }.getOrElse { WriteResult.Rejected(it.message ?: it.javaClass.simpleName) }
    }

    /** Null when the car does not have the property or the app may not read it. */
    private fun configOf(propertyId: Int): CarPropertyConfig<*>? =
        runCatching { manager.getCarPropertyConfig(propertyId) }.getOrNull()

    private fun read(subscription: Subscription, seenNow: Boolean) {
        runCatching { manager.getProperty<Any>(subscription.propertyId, subscription.areaId) }
            .onSuccess { value ->
                if (value != null) {
                    emit(subscription.signal, value, if (seenNow) clock.nowMillis() else null)
                }
            }
            .onFailure { Log.w(TAG, "cannot read ${subscription.signal}: ${it.message}") }
    }

    private fun emit(signal: VehicleSignal, value: CarPropertyValue<*>, atMillis: Long? = null) {
        val converted = CarReading.convert(signal, value.value, batteryCapacityWh)
        val status = when (value.status) {
            CarPropertyValue.STATUS_AVAILABLE ->
                if (converted == null) SampleStatus.UNAVAILABLE else SampleStatus.AVAILABLE
            CarPropertyValue.STATUS_UNAVAILABLE -> SampleStatus.UNAVAILABLE
            else -> SampleStatus.ERROR
        }
        val timestamp = atMillis
            ?: CarReading.wallClockMillis(value.timestamp, clock.elapsedRealtimeMillis(), clock.nowMillis())
        emit(signal, converted, status, timestamp)
    }

    private fun emit(signal: VehicleSignal, value: Double?, status: SampleStatus, timestampMillis: Long) {
        _signals.update { samples ->
            val shown = value ?: samples[signal]?.value ?: 0.0
            samples + (signal to SignalSample(signal, shown, timestampMillis, status))
        }
    }

    companion object {
        private const val TAG = "CarPropertyGateway"
        private const val RATE_HZ = 10f
        private const val POLL_MILLIS = 1_000L

        private val PROPERTY_IDS: Map<VehicleSignal, Int> = linkedMapOf(
            VehicleSignal.Speed to VehiclePropertyIds.PERF_VEHICLE_SPEED,
            VehicleSignal.BatteryLevel to VehiclePropertyIds.EV_BATTERY_LEVEL,
            VehicleSignal.RangeKm to VehiclePropertyIds.RANGE_REMAINING,
            VehicleSignal.HvacTemp to VehiclePropertyIds.HVAC_TEMPERATURE_SET,
            VehicleSignal.ChargePortOpen to VehiclePropertyIds.EV_CHARGE_PORT_OPEN,
        )
    }
}
