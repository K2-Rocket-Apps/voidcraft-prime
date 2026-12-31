package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorDocks;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Every {@link TractorFaultCode} produced by name, by a real {@link dev.voidcraft.domain.tractor.TractorSystem}
 * against two (or three) fake hulls (ADR-0072 D6, issue #275's acceptance criterion "each fault code is
 * asserted by name").
 *
 * <p>Each scenario drives the world into the one state that code names and returns the code the system
 * reported — the refusal a command answered, or the last {@code REFUSED}/{@code ENDED} event it told
 * its hooks — and the factory asserts it is exactly that code. {@link #everyCodeHasAScenario} fails when
 * a code is added without one, so the list cannot quietly fall behind the enum.
 *
 * <p>The designated-engage codes a seat's knowledge decides ({@code NO_DESIGNATION}, {@code NO_LOCK}) are
 * produced here through a {@link TractorDesignations} answer; {@code TractorAuthorityTest} produces them
 * from a real seat's knowledge, designation and lock.
 */
class TractorFaultTest {

    private static final double SHIP_Y = 100.0;
    private static final WorldPoint TARGET_CELL_CENTRE = new WorldPoint(30.5, SHIP_Y + 1.5, 2.5);

    @TestFactory
    @DisplayName("each fault code is produced by name")
    Stream<DynamicTest> eachFaultCodeIsProducedByName() {
        return scenarios().entrySet().stream().map(entry -> DynamicTest.dynamicTest(entry.getKey().name(),
                () -> assertEquals(entry.getKey(), entry.getValue().get(), "the scenario for " + entry.getKey())));
    }

    @Test
    @DisplayName("every fault code has a scenario, so the list cannot fall behind the enum")
    void everyCodeHasAScenario() {
        assertEquals(EnumSet.allOf(TractorFaultCode.class), scenarios().keySet());
    }

    @Test
    @DisplayName("a refusal and a break are kept on the emitter for inspect tractor, with their tick")
    void theLastFaultIsKeptForInspection() {
        TractorWorld rig = new TractorWorld();
        ComponentKey sideways = rig.installEmitter(rig.source, new BlockCell(2, 1, 4), new ModelVector(0, 0, 1));
        rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), sideways, TractorMode.HOLD,
                TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick());
        rig.tick();
        long refusedAt = rig.world.tick().tick() - 1;
        rig.ticks(3);
        TractorViews.Emitter view = rig.tractors.emittersOf(rig.source).stream()
                .filter(emitter -> emitter.emitter().equals(sideways)).findFirst().orElseThrow();
        assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), view.lastFault(), "an idle cold emitter keeps it");
        assertTrue(view.lastFaultTick() >= refusedAt, "stamped with the tick it was refused on: " + view);
    }

    private static Map<TractorFaultCode, Supplier<TractorFaultCode>> scenarios() {
        Map<TractorFaultCode, Supplier<TractorFaultCode>> scenarios = new EnumMap<>(TractorFaultCode.class);
        scenarios.put(TractorFaultCode.UNAUTHORIZED_ORIGIN, () -> {
            TractorWorld rig = new TractorWorld();
            TractorCommandResult mode = rig.tractors.requestMode(TractorCommandOrigin.CLIENT, rig.handle(rig.source),
                    rig.emitter, TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(),
                    rig.world.tick());
            TractorCommandResult strength = rig.tractors.setStrength(
                    TractorCommandOrigin.CLIENT, rig.handle(rig.source), rig.emitter, 500, rig.world.tick());
            assertEquals(mode.refusal(), strength.refusal(), "strength is refused to a client the same way");
            return mode.refusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.NO_EMITTER, () -> {
            TractorWorld rig = new TractorWorld();
            return rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                    new ComponentKey(987_654L), TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(),
                    Optional.empty(), rig.world.tick()).refusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.EMITTER_OFFLINE, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            ComponentRecord record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
            rig.registry.update(record.key(), rig.source, record.revision(), record.health(),
                    ComponentOperatingState.INOPERATIVE, record.extension(), ComponentCause.EXPLICIT_MUTATION,
                    rig.world.tick()).orElseThrow();
            return endedWithin(rig, 3);
        });
        scenarios.put(TractorFaultCode.EMITTER_DESTROYED, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            ComponentRecord record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
            rig.registry.remove(record.key(), rig.source, record.revision(), ComponentCause.EXPLICIT_MUTATION,
                    rig.world.tick()).orElseThrow();
            return endedWithin(rig, 3);
        });
        scenarios.put(TractorFaultCode.NO_DESIGNATION, () -> {
            // A designated engage from a seat that holds no knowledge at all never gets past P3.
            TractorWorld rig = new TractorWorld();
            return rig.command(TractorMode.HOLD, TractorAim.DESIGNATED).refusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.NO_LOCK, () -> designated(
                (observer, source, tick) -> TractorDesignations.Resolution.refused(TractorFaultCode.NO_LOCK)));
        scenarios.put(TractorFaultCode.SELF_TARGET, () -> {
            // A designation whose believed position is the emitter itself: nothing to reach.
            TractorWorld rig = new TractorWorld();
            WorldPoint emitter = rig.world.frameOf(rig.source).toWorld(TractorWorld.EMITTER_CELL.centreInModel());
            return designated(rig, (observer, source, tick) -> TractorDesignations.Resolution.of(rig.target, emitter));
        });
        scenarios.put(TractorFaultCode.LINK_CAP, () -> {
            // Twelve links per ship (tractor v2; eight before): the thirteenth emitter at the same hull is refused.
            TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
            rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source,
                    dev.voidcraft.model.tractor.TractorAutoLevel.MANUAL);
            List<ComponentKey> emitters = new ArrayList<>();
            for (BlockCell cell : capCells(13)) {
                emitters.add(rig.installEmitter(rig.source, cell, TractorWorld.PLUS_X));
            }
            for (ComponentKey emitter : emitters) {
                assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), emitter,
                        TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                        .isApplied());
            }
            // Tractor v2: eight acquire and charge (a charging emitter counts against the cap), then latch.
            rig.ticks(70);
            assertEquals(12, rig.tractors.linkCount(), "twelve latched");
            return lastRefusal(rig);
        });
        scenarios.put(TractorFaultCode.OUT_OF_RANGE, () -> {
            TractorWorld rig = new TractorWorld();
            return designated(rig, (observer, source, tick) ->
                    TractorDesignations.Resolution.of(rig.target, new WorldPoint(4.5 + 200.0, SHIP_Y + 1.5, 2.5)));
        });
        scenarios.put(TractorFaultCode.OUT_OF_ARC, () -> {
            TractorWorld rig = new TractorWorld();
            return designated(rig, (observer, source, tick) ->
                    TractorDesignations.Resolution.of(rig.target, new WorldPoint(4.5, SHIP_Y + 1.5, 32.5)));
        });
        scenarios.put(TractorFaultCode.OWN_HULL_OCCLUDED, () -> {
            TractorWorld rig = new TractorWorld();
            commit(rig, rig.source, new BlockMutation.SetBlock(new BlockCell(6, 1, 2), TractorWorld.STONE));
            return boresightRefusal(rig);
        });
        scenarios.put(TractorFaultCode.LINE_OCCLUDED, () -> {
            // A third hull between the emitter and the designated target: a beam never grabs a bystander.
            TractorWorld rig = new TractorWorld();
            rig.addShip(15.0, TractorWorld.box(1, 3, 5), 10_000.0);
            return designated(rig, (observer, source, tick) ->
                    TractorDesignations.Resolution.of(rig.target, TARGET_CELL_CENTRE));
        });
        scenarios.put(TractorFaultCode.TARGET_SHIELDED, () -> {
            ShipKey[] target = new ShipKey[1];
            TractorWorld rig = new TractorWorld(ship -> ship.equals(target[0])
                    ? Optional.of(holdingField(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(4, 1, 4))))
                    : Optional.empty());
            target[0] = rig.target;
            return boresightRefusal(rig);
        });
        scenarios.put(TractorFaultCode.NO_HULL_ON_LINE, () -> {
            TractorWorld rig = new TractorWorld();
            rig.emitter = rig.installEmitter(rig.source, new BlockCell(2, 1, 4), new ModelVector(0, 0, 1));
            return boresightRefusal(rig);
        });
        scenarios.put(TractorFaultCode.TARGET_PROTECTED, () -> {
            TractorWorld rig = new TractorWorld();
            rig.useProtection((source, target, principal) -> Optional.of("CLAIM_DENIED"));
            return boresightRefusal(rig);
        });
        scenarios.put(TractorFaultCode.OVERSTRAINED, () -> {
            // Something pulls against the beam far harder than it can hold, tick after tick.
            TractorWorld rig = latched(TractorMode.HOLD);
            for (int tick = 0; tick < 40 && ended(rig).isEmpty(); tick++) {
                rig.world.setVelocities(rig.target, new WorldVector(40.0, 0, 0), WorldVector.ZERO);
                rig.tick();
            }
            return ended(rig).orElseThrow();
        });
        scenarios.put(TractorFaultCode.CANT_HOLD, () -> {
            // Tractor v2: torn off, the warm beam re-latches the same hull by itself (HOLD), and is torn off again
            // within the window: the second break is "can't hold her".
            TractorWorld rig = latched(TractorMode.HOLD);
            ShipFrame start = rig.world.frameOf(rig.target);
            ShipFrame home = rig.world.frameOf(rig.source);
            long ends = 0;
            for (int tick = 0; tick < 200 && ends < 2; tick++) {
                boolean held = rig.tractors.linkCount() > 0;
                if (!held) {
                    // Torn free, both hulls are put back where they were, the hull in the warm beam's reach.
                    rig.world.reposition(rig.target, start.worldAnchor(), start.rotation());
                    rig.world.reposition(rig.source, home.worldAnchor(), home.rotation());
                    rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
                }
                rig.world.setVelocities(rig.target, held ? new WorldVector(40.0, 0, 0) : WorldVector.ZERO,
                        WorldVector.ZERO);
                rig.tick();
                ends = rig.events.stream().filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).count();
            }
            assertEquals(2, ends, rig.events.toString());
            return ended(rig).orElseThrow();
        });
        scenarios.put(TractorFaultCode.HANDOVER, () -> {
            // Tractor v2's heat rotation: a beam past 600 with a free emitter beside it hands over and lets go.
            TractorWorld rig = new TractorWorld();
            rig.installEmitter(rig.source, new BlockCell(4, 0, 1), TractorWorld.PLUS_X);
            ComponentRecord record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
            TractorEmitterExtension hot =
                    ((TractorEmitterExtension) record.extension().orElseThrow()).withHeat(700, false);
            rig.registry.update(record.key(), rig.source, record.revision(), record.health(), record.operatingState(),
                    Optional.of(hot), ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow();
            rig.press(TractorMode.HOLD);
            return endedWithin(rig, 120);
        });
        scenarios.put(TractorFaultCode.CATCH_CONSENT, () -> {
            // Tractor v2's auto catch: a listed ship of another crew is never caught by herself.
            TractorWorld rig = new TractorWorld();
            rig.tractors.useCatchConsent(dev.voidcraft.domain.tractor.TractorCatchConsent.NONE);
            rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source,
                    dev.voidcraft.model.tractor.TractorAutoLevel.AUTO_CATCH);
            rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target, Optional.of(TractorMode.HOLD));
            rig.ticks(3);
            return rig.tractors.catchesOf(rig.source).get(0).lastRefusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.CATCH_LIST_FULL, () -> {
            TractorWorld rig = new TractorWorld();
            for (int index = 0; index < dev.voidcraft.model.tractor.TractorShipSettings.MAXIMUM_CATCHES; index++) {
                rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source,
                        new dev.voidcraft.model.ship.ShipKey(500 + index), Optional.of(TractorMode.PULL));
            }
            return rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target,
                    Optional.of(TractorMode.PULL)).refusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.POWER_LOST, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            rig.power.fraction = 0.1;
            return endedWithin(rig, 40);
        });
        scenarios.put(TractorFaultCode.EMITTER_OVERHEATED, () -> {
            // Tripped, and not yet cooled below its warning: it will not engage.
            TractorWorld rig = new TractorWorld();
            ComponentRecord record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
            TractorEmitterExtension hot =
                    ((TractorEmitterExtension) record.extension().orElseThrow()).withHeat(950, true);
            rig.registry.update(record.key(), rig.source, record.revision(), record.health(), record.operatingState(),
                    Optional.of(hot), ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow();
            return rig.command(TractorMode.HOLD).refusal().orElseThrow();
        });
        scenarios.put(TractorFaultCode.ATTACHMENT_LOST, () -> {
            // The latched cell and everything within the re-latch radius behind it is gone.
            TractorWorld rig = latched(TractorMode.HOLD);
            BlockCell latchedCell = link(rig).attachmentCell();
            commit(rig, rig.target, new BlockMutation.RemoveBlock(latchedCell),
                    new BlockMutation.RemoveBlock(latchedCell.offset(1, 0, 0)),
                    new BlockMutation.RemoveBlock(latchedCell.offset(2, 0, 0)));
            return endedWithin(rig, 20);
        });
        scenarios.put(TractorFaultCode.TARGET_GONE, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            rig.world.suspend(rig.target);
            return endedWithin(rig, 2);
        });
        scenarios.put(TractorFaultCode.SOURCE_LIFECYCLE, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            rig.world.suspend(rig.source);
            return endedWithin(rig, 2);
        });
        scenarios.put(TractorFaultCode.VIEW_LOST, () -> {
            // The target stays active but its physics view stops answering.
            TractorWorld rig = latched(TractorMode.HOLD);
            ShipStatePort real = rig.world.state();
            rig.pinned = withheld(real, rig.target, kinematics -> Optional.empty());
            return endedWithin(rig, 20);
        });
        scenarios.put(TractorFaultCode.NUMERIC_FAULT, () -> {
            // A velocity so large the spring's damping term overflows: the link is dropped, never solved.
            TractorWorld rig = latched(TractorMode.HOLD);
            ShipStatePort real = rig.world.state();
            rig.pinned = withheld(real, rig.target, kinematics -> Optional.of(new ShipKinematics(
                    kinematics.ship(), kinematics.frame(), kinematics.mass(), kinematics.momentOfInertia(),
                    new WorldVector(1.0e308, 0, 0), kinematics.angularVelocityRadiansPerSecond(),
                    kinematics.sourceTick(), kinematics.physTickIndex())));
            return endedWithin(rig, 3);
        });
        scenarios.put(TractorFaultCode.RELEASED_BY_CREW, () -> {
            TractorWorld rig = latched(TractorMode.HOLD);
            assertTrue(rig.command(TractorMode.RELEASE).isApplied());
            return endedWithin(rig, 2);
        });
        scenarios.put(TractorFaultCode.PUSHED_CLEAR, () -> {
            TractorWorld rig = latched(TractorMode.PUSH);
            return endedWithin(rig, 3_000);
        });
        scenarios.put(TractorFaultCode.NO_DOCK_POINT, () -> {
            // A held link asked to DOCK on a ship with no dock point: refused, and the hold stands.
            TractorWorld rig = latched(TractorMode.HOLD);
            TractorFaultCode refused = rig.command(TractorMode.DOCK).refusal().orElseThrow();
            assertEquals(TractorMode.HOLD, link(rig).mode(), "the refused DOCK leaves the hold as it was");
            return refused;
        });
        scenarios.put(TractorFaultCode.DOCK_UNFIT, () -> {
            // A DOCK engage at a hull the carrier's dock cannot take: refused when it would latch.
            TractorWorld rig = new TractorWorld();
            rig.tractors.useDocks((source, emitter, target) -> TractorDocks.Resolution.refused(
                    TractorFaultCode.DOCK_UNFIT, "the hull is wider than the bay"));
            assertTrue(rig.command(TractorMode.DOCK).isApplied(), "an engage is accepted in P3 and decided in P7");
            rig.ticks(2);
            assertTrue(rig.tractors.linkCount() == 0, "nothing latched");
            return lastRefusal(rig);
        });
        return scenarios;
    }

    // ------------------------------------------------------------------ scenario helpers

    /** A rig whose fixture emitter has latched the target in boresight, in the given mode. */
    /**
     * Cells on the source with a clear line along +X to the hull 30 m off: the deck column x = 4 (y 0 and 1), then
     * x = 3 above the deck.
     */
    static List<BlockCell> capCells(int count) {
        List<BlockCell> cells = new ArrayList<>();
        for (int x = 4; x >= 3 && cells.size() < count; x--) {
            for (int y = x == 4 ? 0 : 1; y <= 1 && cells.size() < count; y++) {
                for (int z = 0; z <= 4 && cells.size() < count; z++) {
                    cells.add(new BlockCell(x, y, z));
                }
            }
        }
        return cells;
    }

    private static TractorWorld latched(TractorMode mode) {
        TractorWorld rig = new TractorWorld();
        assertTrue(rig.press(mode).isApplied());
        rig.tick();
        link(rig);
        return rig;
    }

    private static TractorViews.Link link(TractorWorld rig) {
        TractorViews.Emitter emitter = rig.tractors.emittersOf(rig.source).stream()
                .filter(view -> view.emitter().equals(rig.emitter)).findFirst().orElseThrow();
        return emitter.link().orElseThrow(() -> new AssertionError("no latch: " + emitter.lastFault()));
    }

    private static TractorFaultCode boresightRefusal(TractorWorld rig) {
        assertTrue(rig.command(TractorMode.HOLD).isApplied(), "an engage is accepted in P3 and decided in P7");
        rig.ticks(2);
        return lastRefusal(rig);
    }

    private static TractorFaultCode designated(TractorDesignations answer) {
        return designated(new TractorWorld(), answer);
    }

    private static TractorFaultCode designated(TractorWorld rig, TractorDesignations answer) {
        rig.useDesignations(answer);
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), rig.emitter,
                TractorMode.HOLD, TractorAim.DESIGNATED, Optional.of(new ObserverId(5L)), Optional.empty(),
                rig.world.tick()).isApplied());
        rig.ticks(2);
        return lastRefusal(rig);
    }

    private static TractorFaultCode lastRefusal(TractorWorld rig) {
        List<TractorLinkHook.Event> refused = rig.events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.REFUSED).toList();
        assertTrue(!refused.isEmpty(), "nothing was refused; events: " + rig.events);
        return refused.get(refused.size() - 1).code().orElseThrow();
    }

    private static Optional<TractorFaultCode> ended(TractorWorld rig) {
        return rig.events.stream().filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .map(event -> event.code().orElseThrow()).reduce((first, second) -> second);
    }

    private static TractorFaultCode endedWithin(TractorWorld rig, int ticks) {
        for (int tick = 0; tick < ticks && ended(rig).isEmpty(); tick++) {
            rig.tick();
        }
        return ended(rig).orElseThrow(() -> new AssertionError("no link ended within " + ticks + " ticks"));
    }

    private static void commit(TractorWorld rig, ShipKey ship, BlockMutation... mutations) {
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(ship), new PlanId(4_000L + mutations.length),
                List.of(mutations))).orElseThrow();
    }

    private static ShieldFieldLookup.Field holdingField(BlockRegion hull) {
        return new ShieldFieldLookup.Field(ShieldFieldGeometry.fittedTo(hull, ShieldFieldGeometry.standard()),
                Set.of(ShieldRegion.values()));
    }

    /** The real pinned view, except for one ship's kinematics, which {@code bend} rewrites or withholds. */
    private static ShipStatePort withheld(ShipStatePort real, ShipKey ship,
            java.util.function.Function<ShipKinematics, Optional<ShipKinematics>> bend) {
        return new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
                return real.frameOf(handle);
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
                ShipResult<ShipKinematics> answer = real.kinematicsOf(handle);
                if (!handle.ship().equals(ship) || !answer.isAvailable()) {
                    return answer;
                }
                return bend.apply(answer.orElseThrow()).map(ShipResult::of)
                        .orElseGet(() -> ShipResult.unavailable(FaultCode.PHYSICS_VIEW_UNAVAILABLE));
            }
        };
    }
}
