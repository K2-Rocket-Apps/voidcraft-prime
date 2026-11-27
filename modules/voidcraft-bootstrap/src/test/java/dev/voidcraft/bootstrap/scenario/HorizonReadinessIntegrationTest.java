package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Fresh {@code ship spawn horizon} / sandbox Horizon readiness: discovery alone is not enough —
 * attached loads must sit on a generating network, shields must charge, and condition must not
 * report wholesale SYSTEMS_UNPOWERED on an untouched hull.
 */
class HorizonReadinessIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a574");

    @Test
    void aFreshHorizonIsFedChargedAndCombatReady() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.HORIZON.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure().toString());

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip horizon = ctx.ship(HorizonHull.SHIP_NAME);
        ShipKey ship = horizon.key();

        assertEquals(8, read.components(ship, WeaponTypes.PHASER_ARRAY).size(), "eight STANDARD phasers");
        assertEquals(4, read.components(ship, WeaponTypes.BEAM_MOUNT).size(), "four beam mounts");
        assertEquals(12, read.components(ship, dev.voidcraft.domain.hullfield.HullFieldTypes.EMITTER).size());
        assertEquals(2, read.components(ship, WeaponTypes.NULLSTAR_MOUNT).size());
        assertEquals(4, read.components(ship, WeaponTypes.FLAK_MOUNT).size());
        assertEquals(2, read.components(ship, dev.voidcraft.domain.launcher.LauncherTypes.LAUNCHER_MOUNT).size());
        assertEquals(4, read.components(ship, dev.voidcraft.domain.pointdefense.PointDefenseTypes.MOUNT).size());
        assertEquals(16, read.generators(ship).size());
        read.generators(ship).forEach(core -> assertEquals(dev.voidcraft.model.component.ComponentGrade.STANDARD,
                core.grade(), "every reactor is STANDARD"));
        assertEquals(2, read.components(ship, SensorTypes.SURVEY_ARRAY).size()
                + read.components(ship, SensorTypes.SEARCH_ARRAY).size(), "both sensor arrays");
        assertEquals(8, read.components(ship, ShieldEmitterTypes.EMITTER).size(), "eight face emitters");

        // Settle plant + shield charge the way a healthy Endeavour does before condition is read.
        harness.runUntil(manager, 3_200, () -> read.shields(ship).map(bank -> bank.regions().values().stream()
                .filter(state -> !state.emitters().isEmpty())
                .allMatch(state -> state.charge() >= 0.5 * state.capacity())).orElse(false));
        harness.runUntil(manager, 40, () -> false);

        assertTrue(read.allocationReadable(ship), "allocation published");
        List<String> isolated = new ArrayList<>();
        List<String> shorted = new ArrayList<>();
        for (ComponentTypeId type : List.of(WeaponTypes.PHASER_ARRAY, WeaponTypes.BEAM_MOUNT,
                SensorTypes.SURVEY_ARRAY, SensorTypes.SEARCH_ARRAY, ShieldEmitterTypes.EMITTER,
                dev.voidcraft.domain.hullfield.HullFieldTypes.EMITTER, WeaponTypes.FLAK_MOUNT,
                WeaponTypes.NULLSTAR_MOUNT)) {
            for (ComponentRecord record : read.components(ship, type)) {
                Optional<PowerConsumerShare> share = read.share(ship, record.key());
                if (share.isEmpty()) {
                    // Idle this tick (e.g. full capacitor) — not evidence of isolation.
                    continue;
                }
                PowerConsumerShare held = share.get();
                if (held.reason() == PowerShedReason.ISOLATED || held.reason() == PowerShedReason.DEGRADED) {
                    isolated.add(type + "#" + record.key().value() + " " + held.reason()
                            + " demand=" + held.demand() + " served=" + held.served()
                            + " at " + record.placement().cell());
                } else if (held.demand() > 0 && held.served() <= 0) {
                    shorted.add(type + "#" + record.key().value() + " " + held.reason()
                            + " demand=" + held.demand() + " at " + record.placement().cell());
                }
            }
        }
        assertTrue(isolated.isEmpty(), "isolated / degraded combat loads:\n  " + String.join("\n  ", isolated));
        assertTrue(shorted.isEmpty(), "combat loads demanding but served nothing:\n  "
                + String.join("\n  ", shorted));

        var bank = read.shields(ship).orElseThrow();
        List<String> darkFaces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.regions().get(region);
            if (state == null || state.emitters().isEmpty()) {
                darkFaces.add(region + " missing emitter");
            } else if (state.charge() < 0.25 * state.capacity()) {
                darkFaces.add(region + " charge=" + state.charge() + "/" + state.capacity());
            }
        }
        assertTrue(darkFaces.isEmpty(), "shield faces not ready:\n  " + String.join("\n  ", darkFaces));

        ShipCondition condition = harness.shipConditions.current(ship);
        // WARNING SYSTEMS_UNPOWERED means ISOLATED/DEGRADED cut-off. CAUTION is priority/capacity
        // shedding under load — still report it, but combat readiness above is the hard gate.
        assertFalse(condition.causes().stream().anyMatch(c -> c.kind() == ShipAlertKind.SYSTEMS_UNPOWERED
                        && c.level() == AlertLevel.WARNING),
                "fresh Horizon must not have ISOLATED systems: " + condition.causes());
        assertTrue(condition.level().ordinal() <= AlertLevel.WARNING.ordinal(),
                "fresh Horizon condition should not be CRITICAL, was " + condition.level()
                        + ": " + condition.causes());
        System.out.println("Horizon readiness condition: " + condition.level() + " " + condition.causes());
        // ADR-0136 (the Lumen computer fit-out): her core on the plant's deck conduit is served and her Computer
        // Station is bound.
        ShipComputerFit.assertFitted(harness, ship, "the Horizon", 1, 1);

        ComponentKey beam = read.components(ship, WeaponTypes.BEAM_MOUNT).get(0).key();
        harness.runUntil(manager, 400, () -> read.weaponReady(ship, beam));
        assertTrue(read.weaponReady(ship, beam), "bow beam charged: " + read.weaponState(ship, beam));
    }
}
