package com.pulsarnav.app.parser

import com.pulsarnav.app.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsNotificationParserTest {

    @Test
    fun parse_commaThousandsVsCommaDecimal() {
        val thousands = GoogleMapsNotificationParser.parse(
            title = "1,200 m",
            text = "Turn left onto Outer Ring Rd",
            subtext = "15 km • 25 min"
        )
        assertNotNull(thousands)
        assertEquals(1200, thousands!!.distanceMeters)
        assertEquals(Maneuver.TURN_LEFT, thousands.maneuver)

        val euroDecimal = GoogleMapsNotificationParser.parse(
            title = "1,2 km",
            text = "Keep right toward Airport",
            subtext = "8,5 km • 12 min"
        )
        assertNotNull(euroDecimal)
        assertEquals(1200, euroDecimal!!.distanceMeters)
        assertEquals(8500, euroDecimal.totalDistanceMeters)
        assertEquals(Maneuver.KEEP_RIGHT, euroDecimal.maneuver)
    }

    @Test
    fun parse_missingDistanceDoesNotTriggerFalseArrivalOnDestinationRoad() {
        val parsed = GoogleMapsNotificationParser.parse(
            title = "Outer Ring Rd",
            text = "Turn left onto Destination Rd",
            subtext = "5 km • 10 min"
        )
        assertNotNull(parsed)
        assertEquals(Maneuver.TURN_LEFT, parsed!!.maneuver)
        assertEquals(0, parsed.distanceMeters)

        val arrived = GoogleMapsNotificationParser.parse(
            title = "You have arrived",
            text = "Your destination is on the right",
            subtext = "0 m"
        )
        assertNotNull(arrived)
        assertEquals(Maneuver.DESTINATION_REACHED, arrived!!.maneuver)
    }

    @Test
    fun parse_roundaboutExitUnknownReturnsZeroAndExplicitReturnsExit() {
        val generic = GoogleMapsNotificationParser.parse(
            title = "200 m",
            text = "Enter the roundabout",
            subtext = "3 km"
        )
        assertNotNull(generic)
        assertEquals(0, generic!!.roundaboutExit)

        val secondExit = GoogleMapsNotificationParser.parse(
            title = "200 m",
            text = "At the roundabout, take the 2nd exit onto Link Rd",
            subtext = "3 km"
        )
        assertNotNull(secondExit)
        assertEquals(2, secondExit!!.roundaboutExit)
    }

    @Test
    fun parse_roadKeywordsInSubtextDoNotSpoofManeuver() {
        val parsed = GoogleMapsNotificationParser.parse(
            title = "300 m",
            text = "Continue straight",
            subtext = "Left Turn Lane · 5 km · 14 min"
        )
        assertNotNull(parsed)
        assertEquals(Maneuver.STRAIGHT, parsed!!.maneuver)
        assertEquals(300, parsed.distanceMeters)
    }

    @Test
    fun parse_reroutingReturnsNullAndAllowsUpTo31CharStreets() {
        assertNull(GoogleMapsNotificationParser.parse(title = "", text = "Rerouting...", subtext = ""))

        val street = GoogleMapsNotificationParser.parse(
            title = "400 m Turn right",
            text = "1234567890123456789012345678901",
            subtext = "2 km · 10:45 AM"
        )
        assertNotNull(street)
        assertEquals(Maneuver.TURN_RIGHT, street!!.maneuver)
        assertEquals(10, street.etaHour)
        assertEquals(45, street.etaMinute)
        assertEquals(true, street.etaIsAm)
        assertEquals(31, street.streetName.length)
    }

    @Test
    fun parse_transliteratesAccentedStreetNamesInsteadOfDroppingLetters() {
        val parsed = GoogleMapsNotificationParser.parse(
            title = "250 m Turn right",
            text = "onto Av. São José & Müller",
            subtext = "4 km • 8 min"
        )
        assertNotNull(parsed)
        assertEquals(Maneuver.TURN_RIGHT, parsed!!.maneuver)
        assertEquals("Av. Sao Jose Muller", parsed.streetName)
    }

    @Test
    fun parse_sharpLeftVariantsAndRoundaboutTemplatesMapAccurately() {
        val sharpTurnLeft = GoogleMapsNotificationParser.parse(
            title = "120 m",
            text = "Sharp turn left onto Hill View Rd",
            subtext = "2 km • 5 min"
        )
        assertEquals(Maneuver.TURN_SHARP_LEFT, sharpTurnLeft?.maneuver)

        val sharpHyphenLeft = GoogleMapsNotificationParser.parse(
            title = "80 m",
            text = "Sharp-left toward Bypass",
            subtext = "1 km • 2 min"
        )
        assertEquals(Maneuver.TURN_SHARP_LEFT, sharpHyphenLeft?.maneuver)

        assertEquals(
            Maneuver.ROUNDABOUT_LEFT,
            ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_cw_normal_left")
        )
        assertEquals(
            Maneuver.ROUNDABOUT_LEFT,
            ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_cw_sharp_left")
        )
        assertEquals(
            Maneuver.ROUNDABOUT_RIGHT,
            ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_ccw_normal_right")
        )
        assertEquals(
            Maneuver.TURN_SHARP_LEFT,
            ManeuverMatcher.maneuverFor("maneuver_turn_sharp_left")
        )
        assertEquals(
            Maneuver.TURN_SHARP_RIGHT,
            ManeuverMatcher.maneuverFor("maneuver_turn_sharp_right")
        )
    }

    @Test
    fun parse_rejectsInvalidEtaClockAndTripSummaryAsStepDistance() {
        val summaryOnly = GoogleMapsNotificationParser.parse(
            title = "Turn right onto Ring Rd",
            text = "14.2 km • 28 min",
            subtext = "99:85 PM"
        )
        assertNotNull(summaryOnly)
        assertEquals(0, summaryOnly!!.distanceMeters)
        assertEquals(Maneuver.TURN_RIGHT, summaryOnly.maneuver)
        assertTrue(summaryOnly.etaHour in 1..12)
        assertTrue(summaryOnly.etaMinute in 0..59)
    }

    @Test
    fun parse_handlesDottedPmRejectsZeroAmAndExtractsNonEtaTextDistance() {
        val dottedPm = GoogleMapsNotificationParser.parse(
            title = "Turn right onto MG Rd",
            text = "300 m • Turn right",
            subtext = "1:45 p.m."
        )
        assertNotNull(dottedPm)
        assertEquals(300, dottedPm!!.distanceMeters)
        assertEquals(1, dottedPm.etaHour)
        assertEquals(45, dottedPm.etaMinute)
        assertEquals(false, dottedPm.etaIsAm)

        val etaAndDist = GoogleMapsNotificationParser.parse(
            title = "MG Rd",
            text = "In 2 min, 400 m",
            subtext = "0:30 AM"
        )
        assertNotNull(etaAndDist)
        assertEquals(400, etaAndDist!!.distanceMeters)

        val noDistHeadToward = GoogleMapsNotificationParser.parse(
            title = "Head toward Your Destination",
            text = "12.5 km • 25 min",
            subtext = "1:23:45"
        )
        assertNotNull(noDistHeadToward)
        assertEquals(0, noDistHeadToward!!.distanceMeters)
        assertEquals(Maneuver.STRAIGHT, noDistHeadToward.maneuver)
        assertEquals("", noDistHeadToward.rawDistanceText)
    }

    @Test
    fun parse_uTurnAndRoundaboutCwCcwMatchOemBajajMapping() {
        val ambiguousUTurn = GoogleMapsNotificationParser.parse(
            title = "150 m",
            text = "Make a U-turn",
            subtext = "3 km • 7 min"
        )
        assertEquals(Maneuver.U_TURN_RIGHT, ambiguousUTurn?.maneuver)

        val spaceUTurnOnLeftSt = GoogleMapsNotificationParser.parse(
            title = "150 m",
            text = "Make a U turn onto Left Bank Rd",
            subtext = "3 km • 7 min"
        )
        assertEquals(Maneuver.U_TURN_RIGHT, spaceUTurnOnLeftSt?.maneuver)

        val explicitLeftUTurn = GoogleMapsNotificationParser.parse(
            title = "100 m",
            text = "Make a left U-turn",
            subtext = "2 km • 5 min"
        )
        assertEquals(Maneuver.U_TURN_LEFT, explicitLeftUTurn?.maneuver)

        val explicitRightUTurn = GoogleMapsNotificationParser.parse(
            title = "100 m",
            text = "Make a U-turn right at Junction",
            subtext = "2 km • 5 min"
        )
        assertEquals(Maneuver.U_TURN_RIGHT, explicitRightUTurn?.maneuver)

        assertEquals(Maneuver.ROUNDABOUT_LEFT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_cw"))
        assertEquals(Maneuver.ROUNDABOUT_RIGHT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_ccw"))
        assertEquals(Maneuver.ROUNDABOUT_LEFT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_cw_straight"))
        assertEquals(Maneuver.ROUNDABOUT_RIGHT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_ccw_straight"))
        assertEquals(Maneuver.U_TURN_RIGHT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_cw_u_turn"))
        assertEquals(Maneuver.U_TURN_LEFT, ManeuverMatcher.maneuverFor("maneuver_roundabout_enter_and_exit_ccw_u_turn"))
        assertEquals(Maneuver.U_TURN_LEFT, ManeuverMatcher.maneuverFor("maneuver_u_turn_left"))
        assertEquals(Maneuver.U_TURN_RIGHT, ManeuverMatcher.maneuverFor("maneuver_u_turn_right"))
    }
}
