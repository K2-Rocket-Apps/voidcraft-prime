package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0063 D13: the crew's shield colour, its stable ids, and the command that carries it. */
class ShieldColourTest {

    @Test
    @DisplayName("every colour keeps the id saves and packets already carry for it")
    void wireIdsAreStable() {
        // A save file written today must load as the same colour after any reordering of the enum,
        // so the ids are asserted by value, not derived from the declaration order.
        assertEquals(0, ShieldColour.BLUE.wireId());
        assertEquals(1, ShieldColour.GREEN.wireId());
        assertEquals(2, ShieldColour.AMBER.wireId());
        assertEquals(3, ShieldColour.VIOLET.wireId());
        for (ShieldColour colour : ShieldColour.values()) {
            assertEquals(colour, ShieldColour.fromWire(colour.wireId()).orElseThrow());
        }
    }

    @Test
    @DisplayName("an id this build does not know names no colour")
    void unknownIdsNameNothing() {
        assertTrue(ShieldColour.fromWire(-1).isEmpty());
        assertTrue(ShieldColour.fromWire(ShieldColour.values().length).isEmpty());
        assertTrue(ShieldColour.fromWire(Integer.MAX_VALUE).isEmpty());
    }

    @Test
    @DisplayName("ships start blue, and cycling visits every colour once before coming back")
    void blueByDefaultAndCyclingVisitsEveryColour() {
        assertEquals(ShieldColour.BLUE, ShieldColour.DEFAULT);
        assertEquals(ShieldColour.GREEN, ShieldColour.BLUE.next());
        assertEquals(ShieldColour.AMBER, ShieldColour.GREEN.next());
        assertEquals(ShieldColour.VIOLET, ShieldColour.AMBER.next());
        assertEquals(ShieldColour.BLUE, ShieldColour.VIOLET.next());
        Set<ShieldColour> seen = EnumSet.noneOf(ShieldColour.class);
        ShieldColour colour = ShieldColour.DEFAULT;
        for (int step = 0; step < ShieldColour.values().length; step++) {
            assertTrue(seen.add(colour), "cycling revisited " + colour);
            colour = colour.next();
        }
        assertEquals(ShieldColour.DEFAULT, colour);
    }

    @Test
    @DisplayName("a bank built without a colour is blue, and a bank carries the colour it is given")
    void banksCarryTheirColour() {
        ShieldBankSnapshot fresh = ShieldBankSnapshot.charged(new ShipKey(4L), 10.0);
        assertEquals(ShieldColour.BLUE, fresh.colour());
        ShieldBankSnapshot green = new ShieldBankSnapshot(
                fresh.ship(), 1L, fresh.geometry(), fresh.regions(), ShieldColour.GREEN);
        assertEquals(ShieldColour.GREEN, green.colour());
        assertThrows(NullPointerException.class, () -> new ShieldBankSnapshot(
                fresh.ship(), 1L, fresh.geometry(), fresh.regions(), null));
    }

    @Test
    @DisplayName("the colour command is Tactical's desired state in the SHIELDS domain, and registered")
    void theCommandIsARegisteredShieldsDesiredState() {
        assertEquals("voidcraft:shield.set_colour", StationCommandKinds.SHIELD_SET_COLOUR.id());
        assertEquals(CommandDomain.SHIELDS, StationCommandKinds.SHIELD_SET_COLOUR.domain());
        assertEquals(CommandDisposition.DESIRED_STATE, StationCommandKinds.SHIELD_SET_COLOUR.disposition());
        assertTrue(StationCommandKinds.registered().contains(StationCommandKinds.SHIELD_SET_COLOUR));
        assertEquals(ShieldColour.AMBER, new CommandPayload.ShieldColourPayload(ShieldColour.AMBER).colour());
        assertThrows(NullPointerException.class, () -> new CommandPayload.ShieldColourPayload(null));
    }
}
