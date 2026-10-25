package dev.voidcraft.client.lumen.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which answers say the ship did something: the words the agent will not show unless an action tool answered. */
class ActionClaimsTest {

    @Test
    @DisplayName("perfect and progressive reports of a ship's action claim it, whatever was read before")
    void actions() {
        for (String claim : List.of(
                // The local Gemma 4 E4B, 2026-10-24, after reading only the sensors, and with no tool at all.
                "The contact designated as the drone has been designated as the navigation target.",
                "Autopilot is now set to follow the drone.",
                "Shield integrity is not currently available for assessment. Shields are being raised.",
                "Now following the corvette.", "The autopilot is now holding station.", "Course set for the station.",
                "Raising shields.", "Torpedoes away.", "Phasers have been fired at the drone.")) {
            assertTrue(ActionClaims.claimsAnAction(claim), claim);
            assertTrue(ActionClaims.claimsAnything(claim), claim);
        }
    }

    @Test
    @DisplayName("a report of what the ship is doing claims something only when no tool ran")
    void states() {
        for (String state : List.of("Autopilot is holding station.", "Shields raised.", "Done.",
                "Weapons locked on the corvette.", "Following the drone at sixty metres.")) {
            assertFalse(ActionClaims.claimsAnAction(state), state);
            assertTrue(ActionClaims.claimsAnything(state), state);
        }
        assertFalse(ActionClaims.claimsAnAction("All shields are raised and at full charge."),
                "a reading after systems_overview");
    }

    @Test
    @DisplayName("small talk, questions and what was not done claim nothing")
    void nothing() {
        for (String plain : List.of("You're welcome.", "Hello. What can I do for you?", "",
                "Shields have not been raised: Ana has the Tactical console.",
                "I cannot raise shields while Ana has Tactical.", "The autopilot isn't following anything.",
                "Has the course been set?", "Which ship do you mean, the drone or the corvette?",
                "The drone is 300 metres off the bow.")) {
            assertFalse(ActionClaims.claimsAnything(plain), plain);
        }
    }
}
