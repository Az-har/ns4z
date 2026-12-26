package com.pulsarnav.app.navigation

import com.pulsarnav.app.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTurnByTurnManeuverMapperTest {

    @Test
    fun mapGoogleManeuverCode_matchesAllCriticalOemBajajOpcodes() {
        assertEquals(Maneuver.STRAIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(0))
        assertEquals(Maneuver.STRAIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(1))
        assertEquals(Maneuver.DESTINATION_REACHED, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(2))
        assertEquals(Maneuver.DESTINATION_REACHED, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(3))
        assertEquals(Maneuver.DESTINATION_REACHED, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(4))
        assertEquals(Maneuver.TURN_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(6))
        assertEquals(Maneuver.TURN_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(7))
        assertEquals(Maneuver.KEEP_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(8))
        assertEquals(Maneuver.KEEP_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(9))
        assertEquals(Maneuver.TURN_SLIGHT_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(10))
        assertEquals(Maneuver.TURN_SLIGHT_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(11))
        assertEquals(Maneuver.TURN_SHARP_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(12))
        assertEquals(Maneuver.TURN_SHARP_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(13))
        // Clockwise U-turn (LHT India right U-turn) -> 80, CCW -> 79
        assertEquals(Maneuver.U_TURN_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(14))
        assertEquals(Maneuver.U_TURN_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(15))
        assertEquals(Maneuver.U_TURN_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(30))
        assertEquals(Maneuver.U_TURN_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(31))
        assertEquals(Maneuver.U_TURN_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(41))
        assertEquals(Maneuver.U_TURN_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(42))
        assertEquals(Maneuver.MERGE, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(16))
        assertEquals(Maneuver.FORK_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(19))
        assertEquals(Maneuver.FORK_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(20))
        assertEquals(Maneuver.ROUNDABOUT_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(43))
        assertEquals(Maneuver.ROUNDABOUT_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(44))
        assertEquals(Maneuver.ROUNDABOUT_LEFT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(61))
        assertEquals(Maneuver.ROUNDABOUT_RIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(62))
        assertEquals(Maneuver.FERRY, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(63))
        assertEquals(Maneuver.FERRY_TRAIN, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(64))
        assertEquals(Maneuver.STRAIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(65))
        assertEquals(Maneuver.STRAIGHT, GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(999))
    }

    @Test
    fun toParsedNavigationStep_extractsRoundaboutExitClampsStreetAndFormatsDistance() {
        val step = GoogleTurnByTurnManeuverMapper.toParsedNavigationStep(
            googleManeuverCode = 47,
            stepDistanceMeters = 1250,
            totalDistanceMeters = 800,
            timeToFinalDestinationSeconds = 600,
            instructionText = "At the roundabout, take the 3rd exit onto Outer Ring Road Extension",
            roadName = "Outer Ring Road Extension Chennai North",
            roundaboutTurnNumber = null,
            nowEpochMs = 1_700_000_000_000L
        )
        assertEquals(Maneuver.ROUNDABOUT_LEFT, step.maneuver)
        assertEquals(3, step.roundaboutExit)
        assertEquals(1250, step.distanceMeters)
        assertEquals(1250, step.totalDistanceMeters)
        assertEquals("1.2 km", step.rawDistanceText)
        assertTrue(step.streetName.length <= 31)
        assertTrue(step.etaHour in 1..12)
        assertTrue(step.etaMinute in 0..59)

        val uTurnStep = GoogleTurnByTurnManeuverMapper.toParsedNavigationStep(
            googleManeuverCode = 14,
            stepDistanceMeters = 120,
            totalDistanceMeters = 4500,
            timeToFinalDestinationSeconds = 900,
            instructionText = "Make a U-turn",
            roadName = "",
            roundaboutTurnNumber = 2
        )
        assertEquals(Maneuver.U_TURN_RIGHT, uTurnStep.maneuver)
        assertEquals(0, uTurnStep.roundaboutExit)
        assertEquals("120 m", uTurnStep.rawDistanceText)
        assertFalse(uTurnStep.streetName.isBlank())
    }
}
