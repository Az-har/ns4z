package com.pulsarnav.app.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.pulsarnav.app.data.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Trip(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceKm: Double,
    val durationSec: Long,
    val topSpeedKmh: Double,
    val avgSpeedKmh: Double,
    val routeTitle: String
) {
    val formattedDate: String
        get() = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(startTimeMs))
}

data class LiveRideSnapshot(
    val isTracking: Boolean,
    val currentSpeedKmh: Float,
    val distanceKm: Double,
    val lifetimeTrips: Int
)

class RideTracker private constructor(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("pulsarnav_trips", Context.MODE_PRIVATE)
    private val persistenceDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ride-tracker-persist").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(persistenceDispatcher)

    companion object {
        private const val KEY_TRIP_LIST = "saved_trip_list"

        @Volatile
        @SuppressLint("StaticFieldLeak")
        private var instance: RideTracker? = null

        fun getInstance(context: Context): RideTracker {
            return instance ?: synchronized(this) {
                instance ?: RideTracker(context.applicationContext).also { instance = it }
            }
        }
    }

    private val _tripHistory = MutableStateFlow<List<Trip>>(loadTrips())
    val tripHistory: StateFlow<List<Trip>> = _tripHistory.asStateFlow()

    // Live ride state (guarded by stateLock across Binder/Main/BLE threads)
    private val stateLock = Any()
    private var isTracking = false
    private var rideStartTimeMs: Long = 0
    private var rideDistanceMeters: Double = 0.0
    private var topSpeedMps: Float = 0f
    private var lastLocation: Location? = null

    fun getLiveRideSnapshot(): LiveRideSnapshot {
        return synchronized(stateLock) {
            val speedKmh = if (isTracking && lastLocation?.hasSpeed() == true) {
                ((lastLocation?.speed ?: 0f) * 3.6f).coerceAtLeast(0f)
            } else {
                0f
            }
            LiveRideSnapshot(
                isTracking = isTracking,
                currentSpeedKmh = speedKmh,
                distanceKm = rideDistanceMeters / 1000.0,
                lifetimeTrips = _tripHistory.value.size
            )
        }
    }

    private var rideStartElapsedMs = 0L

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (location.hasAccuracy() && location.accuracy > 50f) return
            synchronized(stateLock) {
                if (!isTracking) return
                val last = lastLocation
                if (last != null) {
                    val stepDist = last.distanceTo(location)
                    val dtSec = ((location.elapsedRealtimeNanos - last.elapsedRealtimeNanos) / 1_000_000_000.0)
                        .takeIf { it > 0.05 }
                        ?: ((location.time - last.time) / 1000.0)
                    val impliedSpeedMps = if (dtSec > 0.05) stepDist / dtSec else 0.0
                    if (stepDist > 1.0 && (dtSec <= 0.05 || impliedSpeedMps <= 90.0)) { // filter GPS jitter and tunnel/cell jumps
                        rideDistanceMeters += stepDist
                    } else if (impliedSpeedMps > 90.0) {
                        return
                    }
                }
                if (location.hasSpeed() && location.speed in 0f..90f && location.speed > topSpeedMps) {
                    topSpeedMps = location.speed
                }
                lastLocation = location
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    fun onBikeConnected() {
        if (!AppSettings.getInstance(context).isRideTrackingEnabled) return
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        synchronized(stateLock) {
            if (isTracking) return

            isTracking = true
            rideStartTimeMs = System.currentTimeMillis()
            rideStartElapsedMs = android.os.SystemClock.elapsedRealtime()
            rideDistanceMeters = 0.0
            topSpeedMps = 0f
            lastLocation = null
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: run {
            synchronized(stateLock) { isTracking = false }
            return
        }
        try {
            val mainLooper = android.os.Looper.getMainLooper()
            if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 5f, locationListener, mainLooper)
            } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 5f, locationListener, mainLooper)
            } else {
                synchronized(stateLock) { isTracking = false }
            }
        } catch (_: Exception) {
            synchronized(stateLock) { isTracking = false }
        }
    }

    fun onBikeDisconnected(): Trip? {
        val distanceKm: Double
        val startTime: Long
        val startElapsed: Long
        val endTime = System.currentTimeMillis()
        val endElapsed = android.os.SystemClock.elapsedRealtime()
        val topSpeedKmh: Double
        synchronized(stateLock) {
            if (!isTracking) return null
            isTracking = false
            startTime = rideStartTimeMs
            startElapsed = rideStartElapsedMs
            distanceKm = rideDistanceMeters / 1000.0
            topSpeedKmh = (topSpeedMps * 3.6).coerceAtLeast(0.0)
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        try {
            lm?.removeUpdates(locationListener)
        } catch (_: Exception) {}

        val elapsedMs = if (startElapsed > 0L && endElapsed >= startElapsed) endElapsed - startElapsed else (endTime - startTime)
        val durationSec = (elapsedMs / 1000L).coerceAtLeast(1L)
        val avgSpeedKmh = if (durationSec > 0) (distanceKm / (durationSec / 3600.0)) else 0.0

        if (distanceKm < 0.05) return null // Ignore negligible ignition flickers

        val trip = Trip(
            id = UUID.randomUUID().toString(),
            startTimeMs = startTime,
            endTimeMs = endTime,
            distanceKm = distanceKm,
            durationSec = durationSec,
            topSpeedKmh = topSpeedKmh,
            avgSpeedKmh = avgSpeedKmh,
            routeTitle = "Pulsar Ride"
        )

        saveTrip(trip)
        return trip
    }

    /**
     * Imports an external list of trips (e.g. from Data Vault),
     * preventing duplicates by ID and updating lifetime statistics.
     */
    fun importTrips(importedTrips: List<Trip>): Int {
        val sorted: List<Trip>
        val addedCount: Int
        synchronized(stateLock) {
            val current = _tripHistory.value.toMutableList()
            val existingIds = current.map { it.id }.toSet()
            var added = 0
            for (t in importedTrips) {
                if (t.id !in existingIds) {
                    current.add(t)
                    added++
                }
            }
            addedCount = added
            if (added == 0) return 0
            sorted = current.sortedByDescending { it.startTimeMs }
            _tripHistory.value = sorted
            saveTrips(sorted)
        }
        return addedCount
    }

    private fun saveTrip(trip: Trip) {
        synchronized(stateLock) {
            val current = _tripHistory.value.toMutableList()
            current.add(0, trip)
            _tripHistory.value = current
            saveTrips(current)
        }
    }

    private fun saveTrips(trips: List<Trip>) {
        val snapshot = trips.toList()
        scope.launch {
            val jsonArray = JSONArray()
            for (t in snapshot) {
                val obj = JSONObject().apply {
                    put("id", t.id)
                    put("startTimeMs", t.startTimeMs)
                    put("endTimeMs", t.endTimeMs)
                    put("distanceKm", t.distanceKm)
                    put("durationSec", t.durationSec)
                    put("topSpeedKmh", t.topSpeedKmh)
                    put("avgSpeedKmh", t.avgSpeedKmh)
                    put("routeTitle", t.routeTitle)
                }
                jsonArray.put(obj)
            }
            prefs.edit().putString(KEY_TRIP_LIST, jsonArray.toString()).apply()
        }
    }

    private fun loadTrips(): List<Trip> {
        val raw = prefs.getString(KEY_TRIP_LIST, null) ?: return emptyList()
        val list = mutableListOf<Trip>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                try {
                    val obj = array.getJSONObject(i)
                    list.add(
                        Trip(
                            id = obj.getString("id"),
                            startTimeMs = obj.getLong("startTimeMs"),
                            endTimeMs = obj.getLong("endTimeMs"),
                            distanceKm = obj.getDouble("distanceKm"),
                            durationSec = obj.getLong("durationSec"),
                            topSpeedKmh = obj.getDouble("topSpeedKmh"),
                            avgSpeedKmh = obj.getDouble("avgSpeedKmh"),
                            routeTitle = obj.optString("routeTitle", "Pulsar Ride")
                        )
                    )
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        return list
    }
}
