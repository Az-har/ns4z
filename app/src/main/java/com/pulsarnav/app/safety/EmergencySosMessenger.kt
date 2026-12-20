package com.pulsarnav.app.safety

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.pulsarnav.app.data.AppSettings
import com.pulsarnav.app.debug.DebugLogRepository
import com.pulsarnav.app.maintenance.MaintenanceManager
import java.util.Locale

sealed class SosDispatchResult {
    data class SentDirect(
        val destinationPhone: String,
        val message: String,
        val hasLocationFix: Boolean
    ) : SosDispatchResult()

    data class FallbackComposerOpened(
        val destinationPhone: String,
        val reason: String
    ) : SosDispatchResult()

    data class Failed(val reason: String) : SosDispatchResult()
}

/**
 * Safe ICE Emergency SOS SMS builder and dispatcher with GPS pin attachment,
 * debounce guard, phone validation, and SMS-composer fallback.
 */
object EmergencySosMessenger {

    private const val SOS_DEBOUNCE_MS = 3_000L
    private const val MAX_NOTES_LENGTH = 80
    private val PUBLIC_EMERGENCY_SHORTCODES = setOf(
        "100", "101", "102", "108", "112", "123", "911", "999", "10111", "10177"
    )

    private val smsLock = Any()
    @Volatile
    private var lastSentElapsedMs: Long = 0L
    private var isSendingSms: Boolean = false

    fun normalizePhoneNumber(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        val sb = StringBuilder(trimmed.length)
        trimmed.forEachIndexed { idx, ch ->
            when {
                ch.isDigit() -> sb.append(ch)
                ch == '+' && idx == 0 -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun isValidIceRecipient(
        rawPhone: String?,
        countrySosNumber: String = "",
        extraShortcodes: Set<String> = emptySet()
    ): Boolean {
        val clean = normalizePhoneNumber(rawPhone)
        val digitsOnly = clean.filter { it.isDigit() }
        if (digitsOnly.length < 5) return false
        val cleanCountrySos = normalizePhoneNumber(countrySosNumber).filter { it.isDigit() }
        if (cleanCountrySos.isNotEmpty() && digitsOnly == cleanCountrySos) return false
        if (digitsOnly in PUBLIC_EMERGENCY_SHORTCODES) return false
        if (extraShortcodes.any { sc ->
                val d = normalizePhoneNumber(sc).filter { it.isDigit() }
                d.isNotEmpty() && digitsOnly == d
            }
        ) return false
        return true
    }

    fun formatCoordinatesSummary(lat: Double?, lng: Double?): String? {
        if (lat == null || lng == null || !com.pulsarnav.app.navigation.NavigationIntentLauncher.hasValidCoordinates(lat, lng)) return null
        return String.format(Locale.US, "%.5f, %.5f", lat, lng)
    }

    fun isDebounced(previousSentMs: Long, nowMs: Long): Boolean {
        if (previousSentMs <= 0L || nowMs < previousSentMs) return false
        return (nowMs - previousSentMs) < SOS_DEBOUNCE_MS
    }

    fun buildSosMessage(
        riderName: String,
        bikeName: String,
        bikeRegNumber: String,
        bloodGroup: String,
        medicalNotes: String,
        lat: Double?,
        lng: Double?,
        accuracyMeters: Float? = null,
        odometerKm: Double? = null,
        locationAgeMinutes: Long? = null
    ): String {
        val who = riderName.trim().ifBlank { "NS4Z Rider" }
        val lines = mutableListOf<String>()
        lines.add("SOS ALERT! $who needs help.")

        if (lat != null && lng != null && com.pulsarnav.app.navigation.NavigationIntentLauncher.hasValidCoordinates(lat, lng)) {
            val accTag = accuracyMeters?.takeIf { it > 0f && it <= 5000f }
                ?.let { " (~${it.toInt()}m)" }
                ?: ""
            val ageTag = locationAgeMinutes?.takeIf { it >= 15L }
                ?.let { " [${it}m old]" }
                ?: ""
            lines.add(
                String.format(
                    Locale.US,
                    "Location%s%s: https://maps.google.com/?q=%.6f,%.6f",
                    accTag,
                    ageTag,
                    lat,
                    lng
                )
            )
        } else {
            lines.add("Location: GPS fix unavailable right now")
        }

        val infoParts = mutableListOf<String>()
        val cleanBike = bikeName.trim()
        val cleanReg = bikeRegNumber.trim()
        if (cleanBike.isNotBlank()) {
            infoParts.add(
                if (cleanReg.isNotBlank()) "Bike: $cleanBike ($cleanReg)" else "Bike: $cleanBike"
            )
        }
        val cleanBlood = bloodGroup.trim()
        if (cleanBlood.isNotBlank() && !cleanBlood.equals("Not Specified", ignoreCase = true)) {
            infoParts.add("Blood: $cleanBlood")
        }
        val cleanNotes = medicalNotes.trim()
        if (cleanNotes.isNotBlank() && !cleanNotes.equals("No known allergies", ignoreCase = true)) {
            val clipped = if (cleanNotes.length > MAX_NOTES_LENGTH) {
                cleanNotes.take(MAX_NOTES_LENGTH - 1).trimEnd() + "…"
            } else {
                cleanNotes
            }
            infoParts.add("Med: $clipped")
        }
        if (odometerKm != null && odometerKm > 0.0) {
            infoParts.add(String.format(Locale.US, "ODO: %.0f km", odometerKm))
        }
        if (infoParts.isNotEmpty()) {
            lines.add(infoParts.joinToString(" | "))
        }
        return lines.joinToString("\n")
    }

    fun hasSendSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun resolveBestLastKnownLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (provider in providers) {
            val loc = try {
                lm.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            } ?: continue
            if (!com.pulsarnav.app.navigation.NavigationIntentLauncher.hasValidCoordinates(loc.latitude, loc.longitude)) continue
            val currentBest = best
            if (currentBest == null) {
                best = loc
                continue
            }
            val locNanos = loc.elapsedRealtimeNanos
            val bestNanos = currentBest.elapsedRealtimeNanos
            val locAcc = if (loc.hasAccuracy()) loc.accuracy else Float.POSITIVE_INFINITY
            val bestAcc = if (currentBest.hasAccuracy()) currentBest.accuracy else Float.POSITIVE_INFINITY
            val isNewer = if (locNanos > 0L && bestNanos > 0L) {
                locNanos > bestNanos + 5_000_000_000L ||
                    (kotlin.math.abs(locNanos - bestNanos) <= 5_000_000_000L && locAcc < bestAcc)
            } else {
                loc.time > currentBest.time + 5_000L ||
                    (kotlin.math.abs(loc.time - currentBest.time) <= 5_000L && locAcc < bestAcc)
            }
            if (isNewer) {
                best = loc
            }
        }
        return best
    }

    fun buildSosMessageFromAppState(context: Context, settings: AppSettings): Pair<String, Boolean> {
        val loc = resolveBestLastKnownLocation(context)
        val odoKm = try {
            MaintenanceManager.getInstance(context).status.value.totalOdometerKm
        } catch (_: Exception) {
            0.0
        }
        val ageMinutes = loc?.let {
            val nowNanos = SystemClock.elapsedRealtimeNanos()
            when {
                it.elapsedRealtimeNanos > 0L && nowNanos >= it.elapsedRealtimeNanos ->
                    (nowNanos - it.elapsedRealtimeNanos) / 60_000_000_000L
                it.time > 0L -> ((System.currentTimeMillis() - it.time) / 60_000L).coerceAtLeast(0L)
                else -> null
            }
        }
        val msg = buildSosMessage(
            riderName = settings.riderName,
            bikeName = settings.bikeName,
            bikeRegNumber = settings.bikeRegNumber,
            bloodGroup = settings.riderBloodGroup,
            medicalNotes = settings.medicalNotes,
            lat = loc?.latitude,
            lng = loc?.longitude,
            accuracyMeters = loc?.takeIf { it.hasAccuracy() }?.accuracy,
            odometerKm = odoKm,
            locationAgeMinutes = ageMinutes
        )
        return msg to (loc != null)
    }

    fun sendSosToIce(
        context: Context,
        settings: AppSettings,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): SosDispatchResult {
        val country = settings.getActiveCountryProfile()
        val extraCodes = setOf(country.ambulanceNumber, country.policeNumber, country.roadsideAssistance)
        val cleanPhone = normalizePhoneNumber(settings.emergencyContactPhone)
        if (!isValidIceRecipient(cleanPhone, country.sosNumber, extraCodes)) {
            return SosDispatchResult.Failed("Configure a personal ICE phone number first.")
        }

        synchronized(smsLock) {
            if (isSendingSms) {
                return SosDispatchResult.Failed("SOS alert is already being sent...")
            }
            if (isDebounced(lastSentElapsedMs, nowElapsedMs)) {
                return SosDispatchResult.Failed("SOS alert was just dispatched — wait a moment before resending.")
            }
            isSendingSms = true
        }

        val appCtx = context.applicationContext
        var sentReceiver: android.content.BroadcastReceiver? = null
        try {
            val (message, hasFix) = buildSosMessageFromAppState(appCtx, settings)
            val masked = DebugLogRepository.maskPhoneNumber(cleanPhone)

            if (!hasSendSmsPermission(appCtx)) {
                return if (openSmsComposer(appCtx, cleanPhone, message)) {
                    SosDispatchResult.FallbackComposerOpened(cleanPhone, "SMS permission disabled — opened Messages draft for $masked")
                } else {
                    SosDispatchResult.Failed("SEND_SMS permission is required to send SOS SMS.")
                }
            }

            return try {
                val smsManager = resolveDefaultSmsManager(appCtx)
                if (smsManager == null) {
                    return if (openSmsComposer(appCtx, cleanPhone, message)) {
                        SosDispatchResult.FallbackComposerOpened(cleanPhone, "Direct SMS service unavailable — opened Messages draft")
                    } else {
                        SosDispatchResult.Failed("SMS service unavailable on this device.")
                    }
                }
                val parts = smsManager.divideMessage(message)
                val partCount = parts.size.coerceAtLeast(1)
                val sentAction = "${appCtx.packageName}.SOS_SMS_SENT_${SystemClock.elapsedRealtimeNanos()}"
                val latch = java.util.concurrent.CountDownLatch(partCount)
                val anyError = java.util.concurrent.atomic.AtomicBoolean(false)
                val firstErrorCode = java.util.concurrent.atomic.AtomicInteger(android.app.Activity.RESULT_OK)
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context?, intent: Intent?) {
                        if (resultCode != android.app.Activity.RESULT_OK) {
                            anyError.set(true)
                            firstErrorCode.compareAndSet(android.app.Activity.RESULT_OK, resultCode)
                        }
                        latch.countDown()
                    }
                }
                sentReceiver = receiver
                ContextCompat.registerReceiver(
                    appCtx,
                    receiver,
                    android.content.IntentFilter(sentAction),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                val sentIntents = ArrayList<android.app.PendingIntent>(partCount)
                for (i in 0 until partCount) {
                    val pi = android.app.PendingIntent.getBroadcast(
                        appCtx,
                        i,
                        Intent(sentAction).setPackage(appCtx.packageName),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_ONE_SHOT
                    )
                    sentIntents.add(pi)
                }
                if (partCount > 1) {
                    smsManager.sendMultipartTextMessage(cleanPhone, null, parts, sentIntents, null)
                } else {
                    smsManager.sendTextMessage(cleanPhone, null, message, sentIntents[0], null)
                }
                val acked = try {
                    latch.await(4_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                if (acked && anyError.get()) {
                    val errCode = firstErrorCode.get()
                    DebugLogRepository.error("SOS", "SOS SMS carrier/radio failure (code=$errCode) for $masked")
                    return if (openSmsComposer(appCtx, cleanPhone, message)) {
                        SosDispatchResult.FallbackComposerOpened(cleanPhone, "SMS failed (code $errCode) — opened Messages draft")
                    } else {
                        SosDispatchResult.Failed("SMS failed to send (code $errCode). Check cellular signal/SIM.")
                    }
                }
                synchronized(smsLock) {
                    lastSentElapsedMs = SystemClock.elapsedRealtime()
                }
                DebugLogRepository.telephony("SOS", "Emergency SOS SMS dispatched to $masked (gpsFix=$hasFix, acked=$acked)")
                SosDispatchResult.SentDirect(cleanPhone, message, hasFix)
            } catch (e: Exception) {
                DebugLogRepository.error("SOS", "Direct SOS SMS failed for $masked: ${e.message}")
                if (openSmsComposer(appCtx, cleanPhone, message)) {
                    SosDispatchResult.FallbackComposerOpened(cleanPhone, "Direct SMS failed — opened Messages draft")
                } else {
                    SosDispatchResult.Failed("Failed to send SOS SMS: ${e.message ?: "unknown error"}")
                }
            }
        } finally {
            sentReceiver?.let {
                try { appCtx.unregisterReceiver(it) } catch (_: Exception) {}
            }
            synchronized(smsLock) {
                isSendingSms = false
            }
        }
    }

    fun openSmsComposer(context: Context, rawPhone: String, message: String): Boolean {
        val cleanPhone = normalizePhoneNumber(rawPhone)
        if (cleanPhone.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(cleanPhone)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveDefaultSmsManager(context: Context): SmsManager? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java)
            val defaultSubId = SubscriptionManager.getDefaultSmsSubscriptionId()
            if (base != null && defaultSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                return base.createForSubscriptionId(defaultSubId)
            }
            return base
        }
        val defaultSubId = SubscriptionManager.getDefaultSmsSubscriptionId()
        if (defaultSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            return SmsManager.getSmsManagerForSubscriptionId(defaultSubId)
        }
        return SmsManager.getDefault()
    }
}
