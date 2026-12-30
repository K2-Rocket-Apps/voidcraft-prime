package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import dev.voidcraft.replication.tractor.TractorBeamCoordinator;
import dev.voidcraft.replication.tractor.TractorBeamProjector;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #278's performance requirement: 64 held links across 16 ships, on every system the server
 * composes ({@link ScenarioHarness}), for thirty seconds of simulation.
 *
 * <p>Eight tugs, each with eight placed emitters on its bow and a reactor core behind them, each hold
 * a stone hull 25 m off their bow with all eight beams — 64 links, 16 ships, the per-ship link cap on
 * every tug. Asserted: every link is still held at the end; no tick walks more than the server-wide
 * {@code lineChecksPerTick} lines; and what the beam channel would send one observer who can see all
 * eight tugs stays inside what {@code TractorBeamBandwidthTest} allows (ADR-0073 D2). Reported, not
 * asserted: the milliseconds a whole server tick takes (every system, not tractors alone) and the bytes
 * it allocates, until a reference server exists to hold numbers to (#234).
 *
 * <p>Not measured here: graph visits. The tractor system reads the power allocation's served watts
 * through its port and never walks a power graph or scans components per tick by construction; nothing
 * in this fixture counts that.
 */
class TractorBudgetTest {

    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final UUID CREW = UUID.fromString("00000000-0000-0000-0000-000000000064");
    private static final int TUGS = 8;
    private static final int EMITTERS_PER_TUG = 8;
    private static final int MEASURED_TICKS = 600;
    private static final int STRENGTH_PERMILLE = 100;
    private static final int CORE_CAP_WATTS = 450;
    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;

    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();
    private int plates;

    @Test
    @DisplayName("64 links across 16 ships hold for 30 s inside the line-check and per-observer byte budgets")
    void sixtyFourLinksAcrossSixteenShips() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        harness.blockInertia = true;
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        List<ShipKey> tugs = new ArrayList<>();
        for (int index = 0; index < TUGS; index++) {
            tugs.add(tug(harness, index * 200.0));
            target(harness, index * 200.0 + 25.0);
        }
        harness.runUntil(null, 60, () -> tugs.stream()
                .allMatch(tug -> harness.tractors.emittersOf(tug).size() == EMITTERS_PER_TUG));
        for (ShipKey tug : tugs) {
            assertEquals(EMITTERS_PER_TUG, harness.tractors.emittersOf(tug).size(), "discovery authored every emitter");
            for (var core : new ScenarioReadouts(harness.systems).generators(tug)) {
                assertTrue(harness.reactors.setTarget(harness.world.handleOf(tug), core.key(), CORE_CAP_WATTS)
                        .isAvailable());
            }
            for (TractorViews.Emitter emitter : harness.tractors.emittersOf(tug)) {
                assertTrue(harness.tractors.setStrength(TractorCommandOrigin.SERVER, harness.world.handleOf(tug),
                        emitter.emitter(), STRENGTH_PERMILLE, harness.tick()).isApplied());
                // A principal, as a station handler mints one: the protection policy refuses an
                // anonymous attacker even on an unclaimed hull.
                assertTrue(harness.tractors.requestMode(TractorCommandOrigin.SERVER, harness.world.handleOf(tug),
                        emitter.emitter(), TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(),
                        Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(CREW), tug)),
                        harness.tick()).isApplied());
            }
        }

        // The engages spend the line budget eight a tick, so 64 of them take eight ticks of walks, plus the
        // pipeline's own ticks from a request to its P7 resolution, and tractor v2's cold start (boot and charge).
        int coldStart = TractorTuning.STANDARD.cycle().coldStartTicks();
        int latchTicks = harness.runUntil(null, 40 + coldStart,
                () -> harness.tractors.linkCount() == TUGS * EMITTERS_PER_TUG);
        assertEquals(TUGS * EMITTERS_PER_TUG, harness.tractors.linkCount(),
                "every engage latched: " + events.stream().filter(e -> e.kind() != TractorLinkHook.Kind.LATCHED)
                        .toList());
        assertTrue(latchTicks <= TUGS * EMITTERS_PER_TUG / BEHAVIOUR.lineChecksPerTick() + 4 + coldStart,
                "the budget, not the fixture, set how long latching took: " + latchTicks + " ticks");

        TractorBeamCoordinator coordinator = new TractorBeamCoordinator();
        harness.tractors.addLinkHook(coordinator);
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().getId();
        long[] tickNanos = new long[MEASURED_TICKS];
        long[] tickBytes = new long[MEASURED_TICKS];
        long wireBytes = 0;
        int peakLineChecks = 0;
        int peakBeams = 0;
        for (int tick = 0; tick < MEASURED_TICKS; tick++) {
            long allocatedBefore = threads.getThreadAllocatedBytes(thread);
            long started = System.nanoTime();
            harness.step(null);
            tickNanos[tick] = System.nanoTime() - started;
            tickBytes[tick] = threads.getThreadAllocatedBytes(thread) - allocatedBefore;
            peakLineChecks = Math.max(peakLineChecks, harness.tractors.lineChecksLastTick());
            long[] sent = {0};
            int[] widest = {0};
            coordinator.publish(harness.tractors.linkSources(), harness.tick().tick(),
                    ship -> TractorBeamProjector.project(harness.tractors.emittersOf(ship)),
                    (ship, beams) -> {
                        sent[0] += TractorBeamPacket.wireBytes(beams.size());
                        widest[0] = Math.max(widest[0], beams.size());
                        return true;
                    });
            wireBytes += sent[0];
            peakBeams = Math.max(peakBeams, widest[0]);
        }

        assertEquals(TUGS * EMITTERS_PER_TUG, harness.tractors.linkCount(), "every link held for the whole run: "
                + events.stream().filter(e -> e.kind() == TractorLinkHook.Kind.ENDED).toList());
        assertTrue(peakLineChecks <= BEHAVIOUR.lineChecksPerTick(), "peak line checks " + peakLineChecks);
        assertTrue(peakLineChecks > 0, "held links are re-checked at all");
        assertEquals(Math.min(8, TractorWire.MAX_BEAMS_PER_SHIP), peakBeams,
                "a tug holding eight beams shows all eight: tractor v2 raised the per-ship cap to twelve");
        double kibPerSecond = wireBytes / 1024.0 / (MEASURED_TICKS / 20.0);
        assertTrue(kibPerSecond <= 24.0 * 0.35 * 0.5,
                "one observer of all eight tugs is sent " + kibPerSecond + " KiB/s");

        long[] sortedNanos = tickNanos.clone();
        Arrays.sort(sortedNanos);
        long[] sortedBytes = tickBytes.clone();
        Arrays.sort(sortedBytes);
        System.out.printf("TractorBudgetTest: %d links, %d ships; whole-server tick p50 %.2f ms, p95 %.2f ms,"
                        + " max %.2f ms;"
                        + " allocated per tick p50 %d B, p95 %d B (first 100 ticks mean %d B, last 100 mean %d B);"
                        + " peak line checks %d/tick; beam channel %.3f KiB/s to one observer of all eight tugs%n",
                harness.tractors.linkCount(), 2 * TUGS, sortedNanos[MEASURED_TICKS / 2] / 1e6,
                sortedNanos[MEASURED_TICKS * 95 / 100] / 1e6, sortedNanos[MEASURED_TICKS - 1] / 1e6,
                sortedBytes[MEASURED_TICKS / 2], sortedBytes[MEASURED_TICKS * 95 / 100],
                mean(tickBytes, 0, 100), mean(tickBytes, MEASURED_TICKS - 100, MEASURED_TICKS), peakLineChecks,
                kibPerSecond);
    }

    private static long mean(long[] values, int from, int to) {
        long sum = 0;
        for (int index = from; index < to; index++) {
            sum += values[index];
        }
        return sum / (to - from);
    }

    /**
     * A tug: a conduit spine fed by one reactor core, and eight emitters facing +X on a conduit wall at
     * its bow, each fed by the conduit behind it. Eight emitters holding at a tenth of their strength ask
     * 416 W; the core is capped at 450 W, below what it can shed (#241), as an engineer would.
     */
    private ShipKey tug(ScenarioHarness harness, double worldX) {
        ShipKey ship = plate(harness, new WorldPoint(worldX + 0.5, FakeScenarioStage.SURFACE_Y + 40.5, 0.5));
        for (int x = -4; x <= 4; x++) {
            place(harness, ship, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, new BlockCell(-1, 1, -1), PowerTypes.REACTOR_CORE_BLOCK, BlockFacing.NORTH);
        for (int y = 1; y <= 2; y++) {
            for (int z = -1; z <= 2; z++) {
                if (!(y == 1 && z == 0)) {
                    place(harness, ship, new BlockCell(4, y, z), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
                }
                place(harness, ship, new BlockCell(5, y, z), TractorTypes.EMITTER_BLOCK, BlockFacing.EAST);
            }
        }
        harness.step(null);
        return ship;
    }

    /** A stone hull wide enough to take all eight beams, 25 m off a tug's bow. */
    private ShipKey target(ScenarioHarness harness, double worldX) {
        ShipKey ship = plate(harness, new WorldPoint(worldX + 0.5, FakeScenarioStage.SURFACE_Y + 40.5, 0.5));
        for (int x = -2; x <= 2; x++) {
            for (int y = 1; y <= 3; y++) {
                for (int z = -2; z <= 3; z++) {
                    place(harness, ship, new BlockCell(x, y, z), STONE, BlockFacing.NORTH);
                }
            }
        }
        harness.step(null);
        return ship;
    }

    /** A 7 x 7 stone plate in its own far model region, as the engine's assembler leaves one. */
    private ShipKey plate(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(49 * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        centres.put(ship, centre);
        return ship;
    }

    private void place(ScenarioHarness harness, ShipKey ship, BlockCell offset, BlockTypeId type, BlockFacing facing) {
        BlockCell centre = centres.get(ship);
        harness.world.placeOriented(ship, centre.offset(offset.x(), offset.y(), offset.z()), type, facing);
    }
}
