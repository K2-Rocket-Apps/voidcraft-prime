package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.model.combat.CombatStatusCause;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0121's developer commands: {@code inspect status} reads a ship's authoritative combat status and
 * {@code status reset} returns a status that should not stand to a fresh, operational record.
 */
class DevCombatStatusCommandsTest {

    @Test
    @DisplayName("inspect status reads a destroyed record and status reset gives her a fresh one counted from now")
    void inspectsAndResetsAWrongfulDestruction() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        ComponentConditionLedger ledger = new ComponentConditionLedger(harness.context().registry());
        int[] blocks = {10};
        ShipCombatStatusSystem combat = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                harness.context().registry(), ledger, ship -> Optional.empty(),
                (ship, cell) -> Optional.empty(), ship -> OptionalInt.of(blocks[0])));
        harness.context().attachCombatStatus(combat);
        DevCommandGatewayImpl gateway = new DevCommandGatewayImpl(
                harness.context(), DevScenarioControl.NONE, new SimulationClock());

        assertTrue(gateway.inspect("status", harness.handle()).get(0).contains("never derived"));

        // A hull a hand edit cut down to 10 of 200 blocks, saved DESTROYED and restored.
        combat.install(new ShipCombatRecord(harness.ship(), ShipCombatStatus.DESTROYED, 90L,
                new CombatStatusCause(Set.of(), Optional.of(DestructionKind.STRUCTURAL), 10, 200, List.of(), 0),
                Set.of(), 0, 200));
        combat.tick(harness.currentTick().tick(), List.of(harness.ship()));
        List<String> destroyed = gateway.inspect("status", harness.handle());
        assertTrue(destroyed.get(0).startsWith("combat status: DESTROYED since tick 90"), destroyed.toString());
        assertTrue(destroyed.get(0).contains("hull broken: 10 of 200 blocks left"), destroyed.toString());

        String answer = gateway.combatStatusReset(harness.handle());
        assertTrue(answer.contains("reset (was DESTROYED)"), answer);
        assertEquals(ShipCombatStatus.OPERATIONAL, combat.status(harness.ship()));

        // Her structure is counted again from what she holds now, so the same 10 blocks are her new peak.
        harness.advanceTick();
        combat.tick(harness.currentTick().tick(), List.of(harness.ship()));
        List<String> after = gateway.inspect("status", harness.handle());
        assertTrue(after.get(0).startsWith("combat status: OPERATIONAL"), after.toString());
        assertTrue(after.get(1).contains("peak blocks 10"), after.toString());
    }

    @Test
    @DisplayName("without a composed combat status both commands say so rather than inventing a status")
    void refusesWhenNotComposed() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevCommandGatewayImpl gateway = new DevCommandGatewayImpl(
                harness.context(), DevScenarioControl.NONE, new SimulationClock());
        assertThrows(DevCommandGatewayException.class, () -> gateway.inspect("status", harness.handle()));
        assertThrows(DevCommandGatewayException.class, () -> gateway.combatStatusReset(harness.handle()));
    }
}
