package dev.voidcraft.domain.hazard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.hazard.CombustionConditions;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HazardSystemTest {

    private static final ShipKey SHIP = new ShipKey(71L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(2L));

    @Test
    @DisplayName("only a committed blast on an active ship creates a bounded causal fire task")
    void committedBlastCreatesCausalTask() {
        HazardSystem hazards = active(new HazardTuning(4, 2, 0.1));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(3, 4, 5))), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));

        var view = hazards.last(SHIP).orElseThrow();
        assertEquals(1, view.hazards().size());
        assertEquals(0.8, view.hazards().get(0).severity(), 1.0e-9);
        assertEquals("weapon:impact:7", view.hazards().get(0).causeRef());
        assertEquals(DamageControlTaskKind.SUPPRESS_HAZARD, view.tasks().get(0).kind());
        assertEquals(new BlockCell(3, 4, 5), view.tasks().get(0).cell());
    }

    @Test
    void contactDoesNotUseWeaponIgnitionOrCountAsIncomingFire() {
        HazardSystem hazards = active(new HazardTuning(4, 2, 0.1));
        var hostility = new dev.voidcraft.domain.drone.RecentHostility(ship -> Optional.empty());
        var patch = plan(DamageKind.CONTACT, List.of(new BlockCell(3, 4, 5)));
        var now = new TickStamp(3);
        hazards.onDamageCommitted(patch, now);
        hostility.onDamageCommitted(patch, now);
        hazards.solve(SHIP, now);

        assertTrue(hazards.last(SHIP).orElseThrow().hazards().isEmpty());
        assertFalse(hostility.hostileEvidence(SHIP, now));
    }

    @Test
    @DisplayName("repeated ignition is capped and inactive ships retain but cannot gain fire")
    void repeatedIgnitionCapsAndLifecycleFenceClears() {
        HazardSystem hazards = active(new HazardTuning(1, 8, 0.1));
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(new BlockCell(1, 1, 1))), new TickStamp(3L));
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(new BlockCell(1, 1, 1))), new TickStamp(4L));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(2, 2, 2))), new TickStamp(5L));
        hazards.solve(SHIP, new TickStamp(6L));

        var capped = hazards.last(SHIP).orElseThrow();
        assertEquals(1, capped.hazards().size());
        assertTrue(capped.activeBudgetExhausted());
        assertEquals(0.8, capped.hazards().get(0).severity(), 1.0e-9);

        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                HANDLE,
                new ShipHandle(SHIP, new ShipEpoch(3L)),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(7L)));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(9, 9, 9))), new TickStamp(8L));

        assertTrue(hazards.last(SHIP).isPresent());
        assertEquals(1, hazards.last(SHIP).orElseThrow().hazards().size());
        assertFalse(hazards.last(SHIP).orElseThrow().hazards().stream()
                .anyMatch(hazard -> hazard.cell().equals(new BlockCell(9, 9, 9))));
    }

    @Test
    @DisplayName("vacuum extinguishes faster and only the server suppression hook closes its task")
    void vacuumAndSuppressionCloseTheTask() {
        AtomicBoolean vacuum = new AtomicBoolean();
        HazardSystem hazards = active(
                new HazardTuning(4, 2, 0.1, 0.3, 0.12, 20_000.0),
                (ship, cell) -> vacuum.get()
                        ? new CombustionConditions(true, 0.0, 0.0)
                        : new CombustionConditions(true, 0.21, 101_325.0));
        BlockCell cell = new BlockCell(2, 3, 4);
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(3L));

        vacuum.set(true);
        hazards.solve(SHIP, new TickStamp(4L));
        assertEquals(0.6, hazards.last(SHIP).orElseThrow().hazards().get(0).severity(), 1.0e-9);

        assertTrue(hazards.suppress(SHIP, cell));
        assertFalse(hazards.suppress(SHIP, cell));
        hazards.solve(SHIP, new TickStamp(5L));
        assertTrue(hazards.last(SHIP).orElseThrow().tasks().isEmpty());
    }

    @Test
    @DisplayName("vacuum and a rejected configured material cannot ignite a new fire")
    void ignitionRequiresAtmosphereAndConfiguredFuel() {
        BlockCell cell = new BlockCell(2, 3, 4);
        HazardSystem vacuum = active(
                new HazardTuning(4, 2, 0.1),
                (ship, ignored) -> new CombustionConditions(true, 0.0, 0.0),
                (ship, ignored, limit) -> List.of());
        vacuum.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(3L));
        vacuum.solve(SHIP, new TickStamp(4L));
        assertTrue(vacuum.last(SHIP).orElseThrow().hazards().isEmpty());

        HazardSpreadPort nonFuel = new HazardSpreadPort() {
            @Override
            public List<BlockCell> targets(ShipHandle ship, BlockCell source, int limit) {
                return List.of();
            }

            @Override
            public boolean ignitable(ShipHandle ship, BlockCell ignored) {
                return false;
            }
        };
        HazardSystem unfuelled = active(new HazardTuning(4, 2, 0.1),
                (ship, ignored) -> new CombustionConditions(true, 0.21, 101_325.0), nonFuel);
        unfuelled.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(5L));
        unfuelled.solve(SHIP, new TickStamp(6L));
        assertTrue(unfuelled.last(SHIP).orElseThrow().hazards().isEmpty());
    }

    @Test
    @DisplayName("a dense committed event retains only the configured fire budget")
    void denseIgnitionIsBounded() {
        HazardSystem hazards = active(new HazardTuning(64, 64, 0.01));
        List<BlockCell> cells = IntStream.range(0, 256)
                .mapToObj(index -> new BlockCell(index, 0, 0))
                .toList();

        long started = System.nanoTime();
        hazards.onDamageCommitted(plan(DamageKind.BLAST, cells), new TickStamp(3L));
        hazards.solve(SHIP, new TickStamp(4L));
        long elapsed = System.nanoTime() - started;

        assertEquals(64, hazards.last(SHIP).orElseThrow().hazards().size());
        System.out.println("issue-32 hazard-density submitted=256 retained=64 elapsedNs=" + elapsed);
    }

    @Test
    @DisplayName("same-cell tasks coalesce, close on suppression, and reopen only on a new committed cause")
    void taskLifecycleIsCausal() {
        HazardSystem hazards = active(new HazardTuning(4, 4, 0.1));
        BlockCell cell = new BlockCell(7, 8, 9);
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(cell)), new TickStamp(3L));
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(cell)), new TickStamp(4L));
        hazards.solve(SHIP, new TickStamp(5L));

        assertEquals(1, hazards.last(SHIP).orElseThrow().tasks().size());
        assertEquals("weapon:impact:7", hazards.last(SHIP).orElseThrow().tasks().get(0).context().causeRef());
        assertTrue(hazards.suppress(SHIP, cell));
        hazards.solve(SHIP, new TickStamp(6L));
        assertTrue(hazards.last(SHIP).orElseThrow().tasks().isEmpty());

        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(7L));
        hazards.solve(SHIP, new TickStamp(8L));
        assertEquals(1, hazards.last(SHIP).orElseThrow().tasks().size());
        assertEquals("weapon:impact:7", hazards.last(SHIP).orElseThrow().tasks().get(0).context().causeRef());
    }

    @Test
    @DisplayName("configured fuel targets spread in deterministic order under the per-tick cap")
    void configuredFuelSpreadsUnderBudget() {
        BlockCell source = new BlockCell(1, 1, 1);
        BlockCell first = new BlockCell(1, 1, 2);
        BlockCell second = new BlockCell(2, 1, 1);
        HazardSystem hazards = active(
                new HazardTuning(4, 2, 0.1, 0.2, 0.12, 20_000.0, 1, 0.25, 0.6),
                (ship, cell) -> new CombustionConditions(true, 0.21, 101_325.0),
                (ship, cell, limit) -> List.of(second, first));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(source)), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));

        var view = hazards.last(SHIP).orElseThrow();
        assertEquals(2, view.hazards().size());
        assertEquals(first, view.hazards().get(1).cell());
        assertEquals(0.25, view.hazards().get(1).severity(), 1.0e-9);
    }

    @Test
    @DisplayName("a severe fire stages bounded component damage for P8 and refuses stale revisions")
    void fireStagesComponentDamageAtP8() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        BlockCell cell = new BlockCell(3, 4, 5);
        ComponentRecord component = registry.register(
                SHIP,
                ProbeTypes.MARKER,
                new ComponentPlacement(cell, new ModelVector(0, 1, 0)),
                new ComponentHealth(2, 2),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(2L)).orElseThrow();
        HazardSystem hazards = active(
                new HazardTuning(4, 2, 0.1, 0.2, 0.12, 20_000.0, 0, 0.25, 0.6, 1),
                (ship, ignored) -> new CombustionConditions(true, 0.21, 101_325.0),
                (ship, ignored, limit) -> List.of(),
                registry);
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));
        registry.update(
                component.key(), SHIP, component.revision(), component.health(),
                ComponentOperatingState.DEGRADED, component.extension(), ComponentCause.FIXTURE,
                new TickStamp(5L)).orElseThrow();
        assertEquals(0, hazards.commitComponentDamage(SHIP, new TickStamp(5L)),
                "the revision observed in P6 must not overwrite an intervening mutation");

        hazards.solve(SHIP, new TickStamp(6L));
        assertEquals(1, hazards.commitComponentDamage(SHIP, new TickStamp(7L)));
        ComponentRecord damaged = registry.get(component.key()).orElseThrow();
        assertEquals(1, damaged.health().current());
        assertEquals(ComponentOperatingState.DEGRADED, damaged.operatingState());
    }

    @Test
    @DisplayName("severe fire stages only bounded hull consequences for P8")
    void fireStagesBlockDamageAtP8() {
        java.util.concurrent.atomic.AtomicReference<List<BlockCell>> burned =
                new java.util.concurrent.atomic.AtomicReference<>(List.of());
        HazardSystem hazards = new HazardSystem(
                new HazardTuning(4, 2, 0.1, 0.2, 0.12, 20_000.0, 0, 0.25, 0.6, 1),
                (ship, ignored) -> new CombustionConditions(true, 0.21, 101_325.0),
                (ship, ignored, limit) -> List.of(),
                Optional.empty(),
                Optional.of((handle, cells) -> {
                    burned.set(List.copyOf(cells));
                    return cells.size();
                }));
        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, ShipEpoch.INITIAL), HANDLE,
                ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(1L)));
        BlockCell cell = new BlockCell(3, 4, 5);
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));
        assertEquals(1, hazards.commitBlockDamage(SHIP));
        assertEquals(List.of(cell), burned.get());
    }

    private static HazardSystem active(HazardTuning tuning) {
        return active(tuning, (ship, cell) -> new CombustionConditions(true, 1.0, 100_000.0));
    }

    private static HazardSystem active(HazardTuning tuning, HazardEnvironment environment) {
        return active(tuning, environment, (ship, cell, limit) -> List.of());
    }

    private static HazardSystem active(
            HazardTuning tuning, HazardEnvironment environment, HazardSpreadPort spread) {
        return active(tuning, environment, spread, null);
    }

    private static HazardSystem active(
            HazardTuning tuning,
            HazardEnvironment environment,
            HazardSpreadPort spread,
            ComponentRegistry registry) {
        HazardSystem hazards = new HazardSystem(
                tuning, environment, spread, Optional.ofNullable(registry));
        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                HANDLE,
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                new TickStamp(1L)));
        return hazards;
    }

    private static DamagePlan plan(DamageKind kind, List<BlockCell> cells) {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                HANDLE,
                7L,
                7L,
                kind,
                "weapon:impact:7",
                List.of(),
                List.of(),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                cells,
                List.of(),
                false);
    }
}
