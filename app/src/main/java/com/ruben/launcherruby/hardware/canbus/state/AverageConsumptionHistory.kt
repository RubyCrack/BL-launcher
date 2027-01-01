package com.ruben.launcherruby.hardware.canbus.state

import android.content.Context
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.getSafeNullableString
import org.json.JSONObject

/** Covered moving intervals only: this is not a whole-trip or idle-inclusive average. */
internal class FuelAverageAccumulator(var distanceKm: Double = 0.0, var liters: Double = 0.0) {
    private var previous: Sample? = null
    private data class Sample(val time: Long, val speed: Double, val consumption: Double)
    val average: Float? get() = (100.0 * liters / distanceKm).takeIf { distanceKm > 0 && it.isFinite() }?.toFloat()
    fun pause() { previous = null }
    fun sample(time: Long, speed: Double?, consumption: Double?): Boolean {
        if (time <= 0 || speed == null || !speed.isFinite() || speed !in 0.0..300.0 ||
            consumption == null || !consumption.isFinite() || consumption !in 0.0..6553.4) {
            pause(); return false
        }
        val next = Sample(time, speed, consumption)
        val old = previous
        previous = next
        if (old == null || time - old.time !in 1..5000) return false
        val hours = (time - old.time) / 3_600_000.0
        val distance = (old.speed + speed) * 0.5 * hours
        if (distance <= 0) return false
        distanceKm += distance
        liters += (old.consumption * old.speed + consumption * speed) * 0.5 * hours / 100.0
        return true
    }
}

data class AverageConsumptionReading(
    val litersPer100Km: Float,
    val source: ConsumptionSource,
    val estimated: Boolean,
    val historical: Boolean,
    val recordedAtMs: Long
)

/** Called on IO; one atomic preference value stores the vehicle history, shared by profiles. */
internal class AverageConsumptionHistory(context: Context) {
    private val context = context.applicationContext
    @Volatile var reading: AverageConsumptionReading? = null
        private set
    @Volatile var readingElapsedMs = 0L
        private set

    private val sampleLock = Any()
    @Volatile var sampleEpoch = 0L
        private set

    fun diagnosticSnapshot(): String = synchronized(sampleLock) {
        val current = reading
        "average=${current?.litersPer100Km ?: "--"} historical=${readingElapsedMs == 0L || current?.historical != false} " +
            "distanceKm=${accumulator.distanceKm} fuelLiters=${accumulator.liters} epoch=$sampleEpoch"
    }

    fun isStale(nowMs: Long, maxAgeMs: Long = 5_000L): Boolean {
        val elapsed = readingElapsedMs
        return elapsed == 0L || nowMs - elapsed !in 0..maxAgeMs
    }

    fun pause() = synchronized(sampleLock) {
        sampleEpoch++
        accumulator.pause()
        readingElapsedMs = 0L
    }

    private var loaded = false
    private var accumulator = FuelAverageAccumulator()
    private var previousSource: ConsumptionSource? = null
    private var lastSavedAt = 0L
    private var lastSampleAt = 0L
    private val prefs get() = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    @Synchronized fun update(
        now: Long,
        wallTime: Long,
        instant: InstantConsumptionReading?,
        speed: Double?,
        epoch: Long = sampleEpoch
    ) {
        val stored = if (loaded) null else prefs.getSafeNullableString(Prefs.Key.FUEL_AVERAGE_HISTORY)
        val checkpoint = synchronized(sampleLock) {
            if (epoch != sampleEpoch || now <= lastSampleAt) return
            if (!loaded) {
                loaded = true
                if (stored != null) restore(stored)
            }
            lastSampleAt = now
            if (instant?.source != previousSource) accumulator.pause()
            previousSource = instant?.source
            val fresh = if (instant?.source == ConsumptionSource.RAISE_PSA) {
                if (accumulator.sample(now, speed, instant.litersPer100Km.toDouble())) {
                    accumulator.average?.let { AverageConsumptionReading(it, instant.source, true, false, wallTime) }
                } else null
            } else {
                accumulator.pause()
                null
            }
            readingElapsedMs = if (fresh != null) now else 0L
            reading = fresh ?: reading?.let { if (it.historical) it else it.copy(historical = true) }
            // shortcut: checkpoint at most every 30 s; abrupt power loss can lose the latest 30 s.
            if (fresh == null || (lastSavedAt != 0L && now - lastSavedAt < 30_000)) return
            JSONObject().put("value", fresh.litersPer100Km.toDouble()).put("unit", "L/100km")
                .put("source", fresh.source.name).put("estimated", fresh.estimated).put("at", fresh.recordedAtMs)
                .put("distance", accumulator.distanceKm).put("liters", accumulator.liters)
                .toString()
        }
        if (prefs.edit().putString(Prefs.Key.FUEL_AVERAGE_HISTORY, checkpoint).commit()) {
            lastSavedAt = now
        }
    }

    private fun restore(stored: String) {
        try {
            val json = JSONObject(stored)
            val value = json.getDouble("value")
            // Legacy values without totals can be displayed but cannot seed a moving average.
            val hasTotals = json.has("distance") || json.has("liters")
            val distance = if (hasTotals) json.getDouble("distance") else 0.0
            val liters = if (hasTotals) json.getDouble("liters") else 0.0
            val restored = FuelAverageAccumulator(distance, liters)
            if ((distance != 0.0 || liters != 0.0) && restored.average != value.toFloat()) return
            val source = ConsumptionSource.valueOf(json.getString("source"))
            val at = json.getLong("at")
            if (source == ConsumptionSource.RAISE_PSA && json.getString("unit") == "L/100km" &&
                value.isFinite() && value in 0.0..6553.4 && at > 0 &&
                distance.isFinite() && distance >= 0 && liters.isFinite() && liters >= 0
            ) {
                reading = AverageConsumptionReading(value.toFloat(), source, json.getBoolean("estimated"), true, at)
                accumulator = restored
                previousSource = source
            }
        } catch (_: org.json.JSONException) {
            // Corrupt history must never become a live reading.
        } catch (_: IllegalArgumentException) {
            // A source from a newer build is not a supported reading.
        }
    }
}
