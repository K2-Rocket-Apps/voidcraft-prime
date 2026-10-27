package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRoles;

/**
 * What the Lumen computer fit-out promises of a built-in hull (ADR-0136 D2, D3), asserted on a ship a scenario built
 * in-process from her blocks: every core she carries discovered, intact and served by the last power allocation, so
 * {@code ShipComputers} answers {@code OPERATIONAL}, and a Computer Station bound exactly where her layout has one.
 *
 * <p>Read through the same {@code ShipComputers} the live server composes ({@link ScenarioHarness#computers}), over
 * the production discovery, topology and allocation, so a core no conduit reaches, or one shed by its network, fails
 * here as {@code UNPOWERED}.
 */
final class ShipComputerFit {

    private ShipComputerFit() {
    }

    /**
     * A fitted hull's computer.
     *
     * @param harness the composed systems
     * @param ship the ship
     * @param name her name, for the message
     * @param cores how many cores her blueprint places
     * @param stations how many Computer Stations her blueprint places
     * @return her computer's status
     */
    static ComputerStatus assertFitted(ScenarioHarness harness, ShipKey ship, String name, int cores, int stations) {
        ComputerStatus status = harness.computers.statusOf(ship);
        assertEquals(cores, harness.registry.byCapability(ship, ComputerCoreTypes.CORE_CAPABILITY).size(),
                name + ": computer cores discovered");
        assertEquals(ComputerAvailability.OPERATIONAL, status.availability(), name + "'s computer: " + status);
        assertEquals(cores, status.served(), name + ": every core served, not only one: " + status);
        assertEquals(stations, harness.stations.stationsOf(ship, StationRoles.COMPUTER).size(),
                name + ": Computer Stations bound");
        return status;
    }

    /**
     * A hull the fit-out leaves without a computer: a target drone, an escape pod.
     *
     * @param harness the composed systems
     * @param ship the ship
     * @param name her name, for the message
     */
    static void assertNone(ScenarioHarness harness, ShipKey ship, String name) {
        assertEquals(ComputerStatus.NO_CORE, harness.computers.statusOf(ship), name + " carries no computer core");
        assertEquals(0, harness.stations.stationsOf(ship, StationRoles.COMPUTER).size(),
                name + " carries no Computer Station");
    }
}
