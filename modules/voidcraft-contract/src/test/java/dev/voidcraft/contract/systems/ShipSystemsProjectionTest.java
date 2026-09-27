package dev.voidcraft.contract.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: the ship systems projection refuses every shape a projector must never build. */
class ShipSystemsProjectionTest {

    @Test
    @DisplayName("a row naming a type the table does not hold is refused")
    void rowOutsideTheTableRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ShipSystemsProjection(
                List.of("voidcraft:power/conduit"),
                List.of(new SystemsComponentRow(1, ShipSystemsFixtures.at(0, 0, 0), 1_000,
                        ComponentOperatingState.OPERATIONAL, Optional.empty())),
                0, List.of(), SystemsPowerSummary.unavailable(), List.of(), 0, List.of(), 0, List.of(), 0,
                List.of(), 0));
    }

    @Test
    @DisplayName("type ids must be distinct namespace:path strings")
    void typeTableRefusesDuplicatesAndBareNames() {
        assertThrows(IllegalArgumentException.class, () -> withTypes(List.of("voidcraft:a", "voidcraft:a")));
        assertThrows(IllegalArgumentException.class, () -> withTypes(List.of("conduit")));
        assertThrows(IllegalArgumentException.class, () -> withTypes(List.of("voidcraft:")));
    }

    @Test
    @DisplayName("only a type id the wire can carry back unchanged is accepted: printable ASCII, one colon, bounded")
    void typeIdsTheWireCanCarry() {
        assertTrue(ShipSystemsProjection.acceptsTypeId("voidcraft:weapon/beam_mount"));
        assertFalse(ShipSystemsProjection.acceptsTypeId("voidcraft:a b"), "a space is refused");
        assertFalse(ShipSystemsProjection.acceptsTypeId("voidcraft:\u00e9t\u00e9"), "non-ASCII is refused");
        assertFalse(ShipSystemsProjection.acceptsTypeId("a:b:c"));
        String tooLong = "voidcraft:" + "x".repeat(ShipSystemsProjection.MAXIMUM_TYPE_LENGTH);
        assertFalse(ShipSystemsProjection.acceptsTypeId(tooLong));
        assertThrows(IllegalArgumentException.class, () -> withTypes(List.of("voidcraft:a b")));
    }

    @Test
    @DisplayName("a shield bank reports all six faces in region order, or none")
    void shieldFacesAreAllOrNothing() {
        List<SystemsShieldFace> five = new ArrayList<>(ShipSystemsFixtures.faces(500));
        five.remove(5);
        assertThrows(IllegalArgumentException.class, () -> withShields(five));
        List<SystemsShieldFace> swapped = new ArrayList<>(ShipSystemsFixtures.faces(500));
        swapped.set(0, ShipSystemsFixtures.faces(500).get(1));
        assertThrows(IllegalArgumentException.class, () -> withShields(swapped));
        assertEquals(ShieldRegion.values().length, withShields(ShipSystemsFixtures.faces(500)).shields().size());
    }

    @Test
    @DisplayName("fewer damage rows than damaged blocks is a bound; more is a contradiction")
    void damagedBlocksCountsAtLeastTheRows() {
        ShipSystemsProjection frigate = ShipSystemsFixtures.frigate();
        assertThrows(IllegalArgumentException.class, () -> new ShipSystemsProjection(
                frigate.types(), frigate.components(), 0, frigate.shields(), frigate.power(), frigate.reactors(), 0,
                frigate.compartments(), 0, frigate.breaches(), 0, frigate.damage(), 1));
    }

    @Test
    @DisplayName("a compartment or breach list only omits rows once it is full")
    void omissionOnlyWhenFull() {
        ShipSystemsProjection frigate = ShipSystemsFixtures.frigate();
        assertThrows(IllegalArgumentException.class, () -> new ShipSystemsProjection(
                frigate.types(), frigate.components(), 0, frigate.shields(), frigate.power(), frigate.reactors(), 0,
                frigate.compartments(), 3, frigate.breaches(), 0, frigate.damage(), 17));
        assertThrows(IllegalArgumentException.class, () -> new ShipSystemsProjection(
                frigate.types(), frigate.components(), 0, frigate.shields(), frigate.power(), frigate.reactors(), 0,
                frigate.compartments(), 0, frigate.breaches(), 2, frigate.damage(), 17));
    }

    @Test
    @DisplayName("an unavailable power summary carries nothing")
    void unavailablePowerCarriesNothing() {
        assertThrows(IllegalArgumentException.class,
                () -> new SystemsPowerSummary(false, 1, 0, 0, 0, 0, 0, 0, 0));
    }

    @Test
    @DisplayName("a face holds only when raised, standing and charged; a feed is fed only in full")
    void derivedReadings() {
        assertTrue(new SystemsShieldFace(ShieldRegion.values()[0], 20, 10, true, false, 1).holding());
        assertFalse(new SystemsShieldFace(ShieldRegion.values()[0], 0, 10, true, false, 1).holding());
        assertFalse(new SystemsShieldFace(ShieldRegion.values()[0], 900, 10, true, true, 1).holding());
        assertFalse(new SystemsShieldFace(ShieldRegion.values()[0], 900, 10, false, false, 1).holding());
        assertTrue(new SystemsPowerFeed(10, 1_000, PowerShedReason.NONE).fed());
        assertFalse(new SystemsPowerFeed(10, 980, PowerShedReason.values()[1]).fed());
    }

    @Test
    @DisplayName("a hull block at full integrity or at none is not a damage row")
    void damageRowsArePartial() {
        assertThrows(IllegalArgumentException.class,
                () -> new SystemsHullDamage(ShipSystemsFixtures.at(0, 0, 0), 1_000));
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDamage(ShipSystemsFixtures.at(0, 0, 0), 0));
    }

    private static ShipSystemsProjection withTypes(List<String> types) {
        return new ShipSystemsProjection(types, List.of(), 0, List.of(), SystemsPowerSummary.unavailable(),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
    }

    private static ShipSystemsProjection withShields(List<SystemsShieldFace> shields) {
        return new ShipSystemsProjection(List.of(), List.of(), 0, shields, SystemsPowerSummary.unavailable(),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
    }
}
