package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * An idle USS Cosco stays as she is (Issue #279). On the owner's laptop her Captain's display flashed
 * CAUTION and back to NOMINAL every few seconds after RUNNING, and the ship-alert channel raised and
 * cleared POWER_SUPPLY_LOW with it. Here she is built in-process to RUNNING and left alone for
 * {@value #IDLE} ticks, and her condition, as every surface reads it, must not move.
 *
 * <p>Nor may her blocks. The owner saw her blocks flicker: each block-state write re-meshes a chunk section
 * for every client that can see it. Voidcraft writes three block-state properties from simulation state,
 * each only when the state it shows changes: a console's alert light (the ship level her bridge alert view
 * gives, the same one on every console), a breaker's lever and a door's leaf. So an idle Cosco must change
 * none of the three. What each would write is counted by type, tick by tick.
 */
@Tag("capital")
class CoscoSteadyStateTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0c3");

    /** Idle ticks watched. */
    static final int IDLE = 2_000;

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void anIdleCapitalHullHoldsHerCondition(HullProfile profile) {
        CoscoSandbox.plan(profile).join();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(profile.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        ShipKey ship = run.context().ship(profile.shipKey()).key();

        AlertLevel last = null;
        Set<String> lastKinds = null;
        int transitions = 0;
        int supplyToggles = 0;
        boolean supplyLow = false;
        List<String> log = new ArrayList<>();
        Map<String, Integer> kindChanges = new TreeMap<>();
        long minPermille = Long.MAX_VALUE;
        int consoles = 0;
        for (var role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN)) {
            consoles += harness.systems.stations().stationsOf(ship, role).size();
        }
        Map<String, Integer> blockWrites = new TreeMap<>(Map.of("console alert_level", 0, "breaker open", 0,
                "door open", 0));
        Map<ComponentKey, Boolean> shown = projected(harness, ship);
        int light = harness.bridgeStatus.shipAlertLevel(ship);
        for (int i = 0; i < IDLE; i++) {
            harness.step(manager);
            int nextLight = harness.bridgeStatus.shipAlertLevel(ship);
            if (nextLight != light) {
                blockWrites.merge("console alert_level", consoles, Integer::sum);
                light = nextLight;
            }
            Map<ComponentKey, Boolean> now = projected(harness, ship);
            for (Map.Entry<ComponentKey, Boolean> entry : now.entrySet()) {
                if (!entry.getValue().equals(shown.get(entry.getKey()))) {
                    String type = harness.registry.get(entry.getKey(), ship).orElseThrow().typeId()
                            .equals(AtmosphereTypes.DOOR) ? "door open" : "breaker open";
                    blockWrites.merge(type, 1, Integer::sum);
                }
            }
            shown = now;
            ShipCondition condition = harness.shipConditions.current(ship);
            Set<String> kinds = new TreeSet<>();
            boolean low = false;
            for (ShipAlertCondition cause : condition.causes()) {
                kinds.add(cause.kind() + "/" + cause.level());
                low |= cause.kind() == ShipAlertKind.POWER_SUPPLY_LOW;
            }
            long permille = supplyPermille(harness, ship);
            minPermille = Math.min(minPermille, permille);
            if (last != null && condition.level() != last) {
                transitions++;
                if (log.size() < 40) {
                    log.add("tick " + i + ": " + last + " -> " + condition.level() + " " + kinds + " supply "
                            + permille + "‰ " + transients(harness, ship));
                }
            }
            if (low != supplyLow && i > 0) {
                supplyToggles++;
            }
            if (lastKinds != null && !kinds.equals(lastKinds)) {
                Set<String> changed = new TreeSet<>(kinds);
                changed.addAll(lastKinds);
                Set<String> both = new TreeSet<>(kinds);
                both.retainAll(lastKinds);
                changed.removeAll(both);
                changed.forEach(kind -> kindChanges.merge(kind, 1, Integer::sum));
            }
            supplyLow = low;
            last = condition.level();
            lastKinds = kinds;
        }
        var statuses = harness.atmosphereDriver.gas().orElseThrow().statuses(ship);
        long vacuum = statuses.values().stream().filter(s -> s.pressurePascals() < 95_000.0).count();
        System.out.println("STEADY " + IDLE + " idle ticks: level " + last + ", " + transitions
                + " condition transitions, " + supplyToggles + " POWER_SUPPLY_LOW toggles, lowest supply "
                + minPermille + "‰, causes " + lastKinds + ", cause changes " + kindChanges + "; " + vacuum
                + " of " + statuses.size() + " compartments below 95 kPa");
        log.forEach(line -> System.out.println("STEADY " + line));
        System.out.println("STEADY block-state writes over " + IDLE + " idle ticks, by type: " + blockWrites + " ("
                + consoles + " consoles lit " + AlertLevel.values()[light] + ", " + shown.size()
                + " doors and breakers)");
        assertEquals(0, transitions, "her condition holds: " + log);
        assertEquals(0, supplyToggles, "POWER_SUPPLY_LOW holds");
        assertEquals(Map.of("console alert_level", 0, "breaker open", 0, "door open", 0), blockWrites,
                "an idle " + profile.shipKey() + " writes no block state");

        // A player at three of her airlocks' boarding pads in turn, and away again: the keeper cycles each
        // lock out to him and back, and her condition must not move for it.
        var hull = CoscoSandbox.plan(profile).join();
        var cosco = run.context().ship(profile.shipKey());
        var frame = new ScenarioReadouts(harness.systems).frame(cosco).orElseThrow();
        for (int lockIndex = 0; lockIndex < 3; lockIndex++) {
            var lock = hull.layout().airlocks().get(lockIndex);
            var pad = cosco.local(lock.padStanding());
            stage.walk(PLAYER, frame.toWorld(new dev.voidcraft.model.space.ModelPoint(pad.x() + 0.5, pad.y(),
                    pad.z() + 0.5)));
            assertEquals(0, watch("at " + lock.name() + " pad", harness, manager, ship, 300),
                    "a lock cycling for a player is not a change in her condition");
            stage.walk(PLAYER, new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 400, 0.5));
            assertEquals(0, watch("away from " + lock.name(), harness, manager, ship, 300));
        }

        // The counter sees a real change: a crew member steps into one of her interior doorways, and the
        // door opens for him (ADR-0049 D8).
        var door = harness.registry.recordsOf(ship).stream()
                .filter(record -> record.extension().orElse(null) instanceof DoorExtension leaf
                        && leaf.controlMode() == dev.voidcraft.model.atmosphere.DoorControlMode.AUTOMATIC)
                .findFirst().orElseThrow();
        Map<ComponentKey, Boolean> before = projected(harness, ship);
        var cell = door.placement().cell();
        harness.crewAboard.put(ship, List.of(new dev.voidcraft.domain.atmosphere.CrewDoorSystem.Crew(PLAYER,
                new dev.voidcraft.model.space.ModelPoint(cell.x() + 0.5, cell.y(), cell.z() + 0.5))));
        harness.runUntil(manager, 20, () -> !before.equals(projected(harness, ship)));
        assertTrue(!before.equals(projected(harness, ship)), "the counter sees the door that opened for him");
        harness.crewAboard.clear();
    }

    /** Steps a phase and reports its condition transitions, lowest supply and rooms below 95 kPa. */
    private static int watch(String phase, ScenarioHarness harness, ScenarioManager manager, ShipKey ship,
            int ticks) {
        AlertLevel last = null;
        int transitions = 0;
        Map<String, Integer> kindChanges = new TreeMap<>();
        Set<String> lastKinds = null;
        long minPermille = Long.MAX_VALUE;
        List<String> log = new ArrayList<>();
        for (int i = 0; i < ticks; i++) {
            harness.step(manager);
            ShipCondition condition = harness.shipConditions.current(ship);
            Set<String> kinds = new TreeSet<>();
            for (ShipAlertCondition cause : condition.causes()) {
                kinds.add(cause.kind() + "/" + cause.level());
            }
            long permille = supplyPermille(harness, ship);
            minPermille = Math.min(minPermille, permille);
            if (last != null && condition.level() != last) {
                transitions++;
                if (log.size() < 8) {
                    log.add("tick " + i + ": " + last + " -> " + condition.level() + " " + kinds + " supply "
                            + permille + " " + transients(harness, ship));
                }
            }
            if (lastKinds != null && !kinds.equals(lastKinds)) {
                Set<String> changed = new TreeSet<>(kinds);
                changed.addAll(lastKinds);
                Set<String> both = new TreeSet<>(kinds);
                both.retainAll(lastKinds);
                changed.removeAll(both);
                changed.forEach(kind -> kindChanges.merge(kind, 1, Integer::sum));
            }
            last = condition.level();
            lastKinds = kinds;
        }
        var statuses = harness.atmosphereDriver.gas().orElseThrow().statuses(ship);
        long vacuum = statuses.values().stream().filter(s -> s.pressurePascals() < 95_000.0).count();
        System.out.println("STEADY " + phase + ": level " + last + ", " + transitions + " transitions, lowest supply "
                + minPermille + ", causes " + lastKinds + ", changes " + kindChanges + ", " + vacuum
                + " rooms below 95 kPa");
        log.forEach(line -> System.out.println("STEADY   " + line));
        return transitions;
    }

    /** What her door leaves and breaker levers show: each door's open and each breaker's closed flag. */
    private static Map<ComponentKey, Boolean> projected(ScenarioHarness harness, ShipKey ship) {
        Map<ComponentKey, Boolean> out = new java.util.HashMap<>();
        for (var record : harness.registry.recordsOf(ship)) {
            if (record.extension().orElse(null) instanceof DoorExtension door) {
                out.put(record.key(), door.open());
            } else if (record.typeId().equals(PowerTypes.BREAKER)
                    && record.extension().orElse(null) instanceof PowerLinkExtension link) {
                out.put(record.key(), link.closed());
            }
        }
        return out;
    }

    /** Her supply as ADR-0068 reads it: served over demanded, in permille. */
    private static long supplyPermille(ScenarioHarness harness, ShipKey ship) {
        var view = harness.allocation.last(ship).orElse(null);
        if (view == null) {
            return -1;
        }
        long demand = 0;
        long served = 0;
        for (PowerConsumerShare share : view.consumers().values()) {
            demand += share.demand();
            served += share.served();
        }
        for (PowerConsumerShare share : view.attached().values()) {
            demand += share.demand();
            served += share.served();
        }
        return demand == 0 ? 1_000 : served * 1_000 / demand;
    }

    /** The loads that were not fully served, by component type, and every network's flow. */
    private static String transients(ScenarioHarness harness, ShipKey ship) {
        var view = harness.allocation.last(ship).orElse(null);
        if (view == null) {
            return "";
        }
        Map<String, long[]> byType = new TreeMap<>();
        for (Map.Entry<ComponentKey, PowerConsumerShare> entry : view.attached().entrySet()) {
            tally(harness, ship, entry.getKey(), entry.getValue(), byType);
        }
        for (Map.Entry<PowerNodeId, PowerConsumerShare> entry : view.consumers().entrySet()) {
            tally(harness, ship, new ComponentKey(entry.getKey().value()), entry.getValue(), byType);
        }
        StringBuilder out = new StringBuilder();
        byType.forEach((type, t) -> out.append(type).append(" n").append(t[0]).append(" demand ").append(t[1])
                .append(" served ").append(t[2]).append("; "));
        view.flows().values().stream().filter(flow -> flow.generation() + flow.consumption() > 0)
                .forEach(flow -> out.append(flow).append("; "));
        return out.toString();
    }

    private static void tally(ScenarioHarness harness, ShipKey ship, ComponentKey key, PowerConsumerShare share,
            Map<String, long[]> byType) {
        String type = harness.registry.get(key, ship).isAvailable()
                ? harness.registry.get(key, ship).orElseThrow().typeId().path() : "?";
        long[] t = byType.computeIfAbsent(type, k -> new long[3]);
        t[0]++;
        t[1] += share.demand();
        t[2] += share.served();
    }
}
