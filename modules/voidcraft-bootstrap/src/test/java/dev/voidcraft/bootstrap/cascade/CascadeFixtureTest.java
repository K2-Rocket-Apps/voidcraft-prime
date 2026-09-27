package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The canonical cascade ship's own preconditions.
 *
 * <p>Issue #31's explicit non-goal is a scenario "tuned so narrowly that broken topology/authority
 * behaviour still passes". Every assertion the cascade makes later is only meaningful if the
 * fixture starts in the state it claims to: six decks as separate compartments, Deck 6 split in
 * two, both halves pressurised, and the starboard half fed through exactly one conduit. This suite is
 * what fails first if the geometry drifts, so a cascade failure is never ambiguous about whether
 * the ship or the chain was wrong.
 */
class CascadeFixtureTest {

    private CascadeHarness harness;

    @BeforeEach
    void setUp() {
        harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
    }

    @Test
    @DisplayName("the hull derives six decks, with Deck 6 split into a starboard and a port room")
    void theHullDerivesSixDecksAndSevenCompartments() {
        CompartmentPublishedView view = harness.driver.published(harness.ship).orElseThrow();

        assertEquals(7, view.compartments().size(),
                "five whole decks plus Deck 6's two halves; got " + view.compartments().keySet());
        CompartmentId starboard = harness.compartmentAt(CascadeShip.DECK_6_STARBOARD_SAMPLE).orElseThrow();
        CompartmentId port =
                harness.compartmentAt(CascadeShip.DECK_6_PORT_SAMPLE).orElseThrow();
        assertNotEquals(starboard, port,
                "the closed blast door must leave Deck 6's halves as two compartments");
        assertNotEquals(starboard, harness.compartmentAt(CascadeShip.DECK_1_SAMPLE).orElseThrow(),
                "a floor must separate Deck 6 from Deck 1");
    }

    @Test
    @DisplayName("no compartment starts open to vacuum")
    void noCompartmentStartsBreached() {
        CompartmentPublishedView view = harness.driver.published(harness.ship).orElseThrow();

        assertTrue(view.connections().values().stream().noneMatch(connection -> connection.vacuum()),
                "an intact hull must publish no vacuum connection: " + view.connections().values());
        assertEquals(0, harness.atmosphere.breachCells(harness.ship).size());
    }

    @Test
    @DisplayName("both halves of Deck 6 start pressurised and breathable")
    void bothHalvesOfDeckSixStartPressurised() {
        assertTrue(harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE) > 90_000.0,
                "Deck 6 starboard should hold about an atmosphere, got "
                        + harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE));
        assertTrue(harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE) > 90_000.0,
                "Deck 6 port should hold about an atmosphere, got "
                        + harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE));
    }

    @Test
    @DisplayName("discovery authors the critical conduit, both life-support units, and the blast door")
    void discoveryAuthorsTheComponentsTheCascadeDependsOn() {
        assertTrue(harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL).isPresent(),
                "the single Deck 6 starboard feed must be a discovered conduit component");
        assertTrue(harness.componentAt(AtmosphereTypes.LIFE_SUPPORT, CascadeShip.STARBOARD_LIFE_SUPPORT_CELL)
                        .isPresent(),
                "Deck 6 starboard's life-support unit must be discovered from its block");
        assertTrue(harness.componentAt(AtmosphereTypes.DOOR, CascadeShip.BULKHEAD_CELL).isPresent(),
                "the blast door must be discovered from its block");
    }

    @Test
    @DisplayName("both thrusters draw and receive their watts, and a nominal room asks life support for none")
    void everyConsumerIsPoweredBeforeTheHit() {
        harness.run(8);

        assertEquals(8, harness.demandedWatts(harness.starboardThruster),
                "the starboard thruster must declare a real transient demand");
        assertEquals(8, harness.deliveredWatts(harness.starboardThruster),
                "and the trunk must actually deliver it before the breach");
        assertEquals(8, harness.deliveredWatts(harness.portThruster),
                "the port thruster is served from the other trunk");

        // A sealed, fully pressurised, fully oxygenated room gives life support nothing to do, so
        // ADR-0034 D3's watts-are-the-whole-gate rule means it draws nothing. That is the honest
        // precondition: the port unit's starvation after the breach is caused by the severed
        // conduit, and is only visible because the unit has real work to do by then.
        CompartmentId starboard = harness.compartmentAt(CascadeShip.DECK_6_STARBOARD_SAMPLE).orElseThrow();
        CompartmentAtmosphereStatus status = harness.gas.statuses(harness.ship).get(starboard);
        assertEquals(1, status.lifeSupportUnits(), "Deck 6 starboard must be served by exactly one unit");
        assertEquals(0, status.lifeSupportDemandWatts(),
                "an intact room must not burn watts keeping air it has not lost");
    }

    @Test
    @DisplayName("every cell this gate names is the same cell Issue #107's live rig reports")
    void theNamedCellsAreTheLiveRigs() {
        // CascadeShip.blocks() delegates to DevCascadeHull.blocks(), so the geometry cannot drift;
        // the names this suite asserts against are kept beside it and could. The live smoke reads
        // the rig's own names, so a drift here would have the two runs asserting about different
        // cells. Each named cell must also hold the block its name promises.
        assertEquals(dev.voidcraft.domain.power.PowerTypes.CONDUIT_BLOCK,
                CascadeShip.blocks().get(CascadeShip.CRITICAL_CONDUIT_CELL));
        assertEquals(AtmosphereTypes.BLAST_DOOR, CascadeShip.blocks().get(CascadeShip.BULKHEAD_CELL));
        assertEquals(CascadeShip.ARMOUR, CascadeShip.blocks().get(CascadeShip.IMPACT_ARMOUR_CELL));
        assertEquals(DevCascadeHull.IMPACT_ARMOUR_CELL, CascadeShip.IMPACT_ARMOUR_CELL);
        assertEquals(DevCascadeHull.CRITICAL_CONDUIT_CELL, CascadeShip.CRITICAL_CONDUIT_CELL);
        assertEquals(DevCascadeHull.DOWNSTREAM_CONDUIT_CELL, CascadeShip.DOWNSTREAM_CONDUIT_CELL);
        assertEquals(DevCascadeHull.STARBOARD_THRUSTER_CELL, CascadeShip.STARBOARD_THRUSTER_CELL);
        assertEquals(DevCascadeHull.PORT_THRUSTER_CELL, CascadeShip.PORT_THRUSTER_CELL);
        assertEquals(DevCascadeHull.STARBOARD_LIFE_SUPPORT_CELL, CascadeShip.STARBOARD_LIFE_SUPPORT_CELL);
        assertEquals(DevCascadeHull.BULKHEAD_CELL, CascadeShip.BULKHEAD_CELL);
        assertEquals(DevCascadeHull.DECK_6_STARBOARD_SAMPLE, CascadeShip.DECK_6_STARBOARD_SAMPLE);
        assertEquals(DevCascadeHull.DECK_6_PORT_SAMPLE, CascadeShip.DECK_6_PORT_SAMPLE);
    }
}
