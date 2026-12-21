/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.annotation.RequiresPermission
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Where the daylight is calculated for. [city] is null for the user's own location. */
data class Place(val location: GeoLocation, val city: String?)

enum class LocateResult { FOUND, LOCATION_OFF, UNAVAILABLE }

/**
 * Knows where the user is, roughly. By default, that's the main city of the phone's time zone,
 * which needs no permission. The user can choose to use the phone's location instead.
 */
class LocationStore(private val context: Context) {
    private val preferences = context.getSharedPreferences("location", Context.MODE_PRIVATE)
    private val _saved = MutableStateFlow(loadSaved())

    /** The location that the user chose, or null to use the time zone. */
    val saved: StateFlow<GeoLocation?> = _saved.asStateFlow()

    private val _prefersTimeZone = MutableStateFlow(preferences.getBoolean(KEY_PREFERS_TIME_ZONE, false))

    /** Whether the user chose not to use the location, even though the app may have the permission. */
    val prefersTimeZone: StateFlow<Boolean> = _prefersTimeZone.asStateFlow()

    private val manager = context.getSystemService(LocationManager::class.java)

    private val zones by lazy { loadZones() }

    fun current(): Place = _saved.value?.let { Place(it, city = null) } ?: timeZonePlace()

    /**
     * Asks the phone where it is and stores that, rounded to about 10 km, which is more than
     * precise enough for the daylight. The location is only needed once, so it can be turned off
     * again afterwards.
     */
    @RequiresPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
    suspend fun locate(): LocateResult {
        if (!isLocationEnabled()) return LocateResult.LOCATION_OFF
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { manager.isProviderEnabled(it) } ?: return LocateResult.UNAVAILABLE
        val location = withTimeoutOrNull(LOCATE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { continuation.resume(it) }
            }
        } ?: manager.getLastKnownLocation(provider) ?: return LocateResult.UNAVAILABLE
        val rounded = GeoLocation(location.latitude.roundTo(1), location.longitude.roundTo(1))
        preferences.edit {
            putFloat(KEY_LATITUDE, rounded.latitude.toFloat())
            putFloat(KEY_LONGITUDE, rounded.longitude.toFloat())
            putBoolean(KEY_PREFERS_TIME_ZONE, false)
        }
        _saved.value = rounded
        _prefersTimeZone.value = false
        return LocateResult.FOUND
    }

    fun isLocationEnabled(): Boolean = manager.isLocationEnabled

    /** Uses the location as soon as [locate] finds it, and the time zone until then. */
    fun useLocation() {
        preferences.edit { putBoolean(KEY_PREFERS_TIME_ZONE, false) }
        _prefersTimeZone.value = false
    }

    fun useTimeZone() {
        preferences.edit {
            remove(KEY_LATITUDE)
            remove(KEY_LONGITUDE)
            putBoolean(KEY_PREFERS_TIME_ZONE, true)
        }
        _saved.value = null
        _prefersTimeZone.value = true
    }

    private fun loadSaved(): GeoLocation? {
        if (!preferences.contains(KEY_LATITUDE)) return null
        return GeoLocation(
            preferences.getFloat(KEY_LATITUDE, 0f).toDouble(),
            preferences.getFloat(KEY_LONGITUDE, 0f).toDouble(),
        )
    }

    private fun timeZonePlace(): Place {
        val zone = ZoneId.systemDefault()
        val city = zone.id.substringAfterLast('/').replace('_', ' ')
        zones[zone.id]?.let { return Place(it, city) }
        // A time zone without a city, like "UTC": at least the longitude fits roughly.
        val offsetHours = zone.rules.getStandardOffset(java.time.Instant.now()).totalSeconds / 3600.0
        return Place(GeoLocation(DEFAULT_LATITUDE, offsetHours * 15), city)
    }

    /** Reads the coordinates of each time zone's main city from the tz database's zone.tab. */
    private fun loadZones(): Map<String, GeoLocation> =
        context.assets.open("zone.tab").bufferedReader().useLines { lines ->
            lines.filter { !it.startsWith("#") }
                .mapNotNull { line ->
                    val columns = line.split('\t')
                    if (columns.size < 3) return@mapNotNull null
                    parseCoordinates(columns[1])?.let { columns[2] to it }
                }
                .toMap()
        }

    companion object {
        private const val KEY_LATITUDE = "latitude"
        private const val KEY_LONGITUDE = "longitude"
        private const val KEY_PREFERS_TIME_ZONE = "prefers_time_zone"
        private const val LOCATE_TIMEOUT_MS = 30_000L
        private const val DEFAULT_LATITUDE = 45.0

        /** Parses ISO 6709 coordinates like "+5230+01322" or "+404251-0740023". */
        fun parseCoordinates(value: String): GeoLocation? {
            val split = value.indexOfAny(charArrayOf('+', '-'), startIndex = 1)
            if (split < 0) return null
            val latitude = parseAngle(value.substring(0, split), degreeDigits = 2) ?: return null
            val longitude = parseAngle(value.substring(split), degreeDigits = 3) ?: return null
            return GeoLocation(latitude, longitude)
        }

        private fun parseAngle(value: String, degreeDigits: Int): Double? {
            val sign = if (value.startsWith('-')) -1 else 1
            val digits = value.substring(1)
            if (!digits.all { it.isDigit() } || digits.length < degreeDigits + 2) return null
            val degrees = digits.substring(0, degreeDigits).toInt()
            val minutes = digits.substring(degreeDigits, degreeDigits + 2).toInt()
            val seconds = digits.substring(degreeDigits + 2).toIntOrNull() ?: 0
            return sign * (degrees + minutes / 60.0 + seconds / 3600.0)
        }

        private fun Double.roundTo(decimals: Int): Double {
            var factor = 1.0
            repeat(decimals) { factor *= 10 }
            return (this * factor).roundToInt() / factor
        }
    }
}
