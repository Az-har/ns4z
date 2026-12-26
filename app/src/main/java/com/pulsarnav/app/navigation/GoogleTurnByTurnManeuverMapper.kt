package com.pulsarnav.app.navigation

import com.pulsarnav.app.model.Maneuver
import com.pulsarnav.app.parser.GoogleMapsNotificationParser
import com.pulsarnav.app.parser.ParsedNavigationStep
import java.util.Calendar

/**
 * Pure-Kotlin mapper from Google Maps Platform TurnByTurn `Maneuver` integer constants (0..65)
 * to NS400Z TFT / Bajaj `PrimaryTurns` opcodes (66..90), matching Bajaj Ride Connect 1.11.80
 * `TbtNavFrame.mapGoogleManeuver` byte-for-byte.
 */
object GoogleTurnByTurnManeuverMapper {

    fun mapGoogleManeuverCode(code: Int): Maneuver {
        return when (code) {
            0 -> Maneuver.STRAIGHT // UNKNOWN in TurnByTurn SDK 6.3.1 (avoid false Wrong Way banner)
            1 -> Maneuver.STRAIGHT // DEPART
            2, 3, 4 -> Maneuver.DESTINATION_REACHED // DESTINATION, DESTINATION_LEFT, DESTINATION_RIGHT
            5 -> Maneuver.STRAIGHT // STRAIGHT
            6 -> Maneuver.TURN_LEFT
            7 -> Maneuver.TURN_RIGHT
            8 -> Maneuver.KEEP_LEFT // TURN_KEEP_LEFT
            9 -> Maneuver.KEEP_RIGHT // TURN_KEEP_RIGHT
            10 -> Maneuver.TURN_SLIGHT_LEFT
            11 -> Maneuver.TURN_SLIGHT_RIGHT
            12 -> Maneuver.TURN_SHARP_LEFT
            13 -> Maneuver.TURN_SHARP_RIGHT
            14 -> Maneuver.U_TURN_RIGHT // TURN_U_TURN_CLOCKWISE
            15 -> Maneuver.U_TURN_LEFT // TURN_U_TURN_COUNTERCLOCKWISE
            16, 17, 18 -> Maneuver.MERGE // MERGE_UNSPECIFIED, MERGE_LEFT, MERGE_RIGHT
            19 -> Maneuver.FORK_LEFT
            20 -> Maneuver.FORK_RIGHT
            21 -> Maneuver.STRAIGHT // ON_RAMP_UNSPECIFIED
            22 -> Maneuver.TURN_LEFT // ON_RAMP_LEFT
            23 -> Maneuver.TURN_RIGHT // ON_RAMP_RIGHT
            24 -> Maneuver.KEEP_LEFT // ON_RAMP_KEEP_LEFT
            25 -> Maneuver.KEEP_RIGHT // ON_RAMP_KEEP_RIGHT
            26 -> Maneuver.TURN_SLIGHT_LEFT // ON_RAMP_SLIGHT_LEFT
            27 -> Maneuver.TURN_SLIGHT_RIGHT // ON_RAMP_SLIGHT_RIGHT
            28 -> Maneuver.TURN_SHARP_LEFT // ON_RAMP_SHARP_LEFT
            29 -> Maneuver.TURN_SHARP_RIGHT // ON_RAMP_SHARP_RIGHT
            30 -> Maneuver.U_TURN_RIGHT // ON_RAMP_U_TURN_CLOCKWISE
            31 -> Maneuver.U_TURN_LEFT // ON_RAMP_U_TURN_COUNTERCLOCKWISE
            32 -> Maneuver.STRAIGHT // OFF_RAMP_UNSPECIFIED
            33 -> Maneuver.TURN_LEFT // OFF_RAMP_LEFT
            34 -> Maneuver.TURN_RIGHT // OFF_RAMP_RIGHT
            35 -> Maneuver.KEEP_LEFT // OFF_RAMP_KEEP_LEFT
            36 -> Maneuver.KEEP_RIGHT // OFF_RAMP_KEEP_RIGHT
            37 -> Maneuver.TURN_SLIGHT_LEFT // OFF_RAMP_SLIGHT_LEFT
            38 -> Maneuver.TURN_SLIGHT_RIGHT // OFF_RAMP_SLIGHT_RIGHT
            39 -> Maneuver.TURN_SHARP_LEFT // OFF_RAMP_SHARP_LEFT
            40 -> Maneuver.TURN_SHARP_RIGHT // OFF_RAMP_SHARP_RIGHT
            41 -> Maneuver.U_TURN_RIGHT // OFF_RAMP_U_TURN_CLOCKWISE
            42 -> Maneuver.U_TURN_LEFT // OFF_RAMP_U_TURN_COUNTERCLOCKWISE
            43, 45, 47, 49, 51, 53, 55, 57, 59, 61 -> Maneuver.ROUNDABOUT_LEFT // CW roundabout (LHT)
            44, 46, 48, 50, 52, 54, 56, 58, 60, 62 -> Maneuver.ROUNDABOUT_RIGHT // CCW roundabout (RHT)
            63 -> Maneuver.FERRY // FERRY_BOAT
            64 -> Maneuver.FERRY_TRAIN
            65 -> Maneuver.STRAIGHT // NAME_CHANGE
            else -> Maneuver.STRAIGHT
        }
    }

    fun toParsedNavigationStep(
        googleManeuverCode: Int,
        stepDistanceMeters: Int,
        totalDistanceMeters: Int,
        timeToFinalDestinationSeconds: Int,
        instructionText: String?,
        roadName: String?,
        roundaboutTurnNumber: Int?,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ParsedNavigationStep {
        val mapped = mapGoogleManeuverCode(googleManeuverCode)
        val safeStepMeters = stepDistanceMeters.coerceAtLeast(0)
        val safeTotalMeters = totalDistanceMeters.coerceAtLeast(safeStepMeters)
        val safeEtaSeconds = timeToFinalDestinationSeconds.coerceAtLeast(0)

        val cal = Calendar.getInstance().apply {
            timeInMillis = nowEpochMs
            if (safeEtaSeconds > 0) add(Calendar.SECOND, safeEtaSeconds)
        }
        val etaIsAm = cal.get(Calendar.AM_PM) == Calendar.AM
        val etaHour = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val etaMinute = cal.get(Calendar.MINUTE)

        val exitNum = when {
            mapped != Maneuver.ROUNDABOUT_LEFT && mapped != Maneuver.ROUNDABOUT_RIGHT -> 0
            roundaboutTurnNumber != null && roundaboutTurnNumber in 1..8 -> roundaboutTurnNumber
            !instructionText.isNullOrBlank() -> GoogleMapsNotificationParser.parseRoundaboutExit(instructionText)
            else -> 0
        }

        val cleanStreet = roadName?.trim()?.takeIf { it.isNotBlank() }
            ?: instructionText?.trim()?.takeIf { it.isNotBlank() }
            ?: mapped.description

        val rawDistText = if (safeStepMeters >= 1000) {
            val tenths = safeStepMeters / 100
            "${tenths / 10}.${tenths % 10} km"
        } else {
            "$safeStepMeters m"
        }

        return ParsedNavigationStep(
            maneuver = mapped,
            distanceMeters = safeStepMeters,
            totalDistanceMeters = safeTotalMeters,
            streetName = cleanStreet.take(31),
            rawDistanceText = rawDistText,
            etaHour = etaHour,
            etaMinute = etaMinute,
            etaIsAm = etaIsAm,
            roundaboutExit = exitNum
        )
    }
}
