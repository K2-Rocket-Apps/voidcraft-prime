package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.match.MatchShipRecords;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;

/**
 * The in-process stand-in for Voidcraft's durable per-ship records (Issue #315): each production per-ship store
 * persists a domain system's state for a ship, and prunes it when the ship is retired, so a record is "left" here
 * while the harness's own system still holds state for a ship. It reads the systems the match's ships most surely
 * fill: components, power, shields and combat status.
 */
final class HarnessShipRecords implements MatchShipRecords {

    private final ScenarioHarness harness;

    HarnessShipRecords(ScenarioHarness harness) {
        this.harness = harness;
    }

    @Override
    public List<String> recordsOf(ShipKey ship) {
        List<String> held = new ArrayList<>();
        if (!harness.registry.recordsOf(ship).isEmpty()) {
            held.add("components");
        }
        if (harness.power.graph(ship).isPresent()) {
            held.add("power");
        }
        if (harness.shields.snapshot(ship).isAvailable()) {
            held.add("shields");
        }
        if (harness.combatStatus.record(ship).isPresent()) {
            held.add("combat-status");
        }
        return held;
    }

    @Override
    public int delete(ShipKey ship) {
        return 0;
    }
}
