package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.contract.sensor.HullSilhouetteCodec;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.domain.sensor.silhouette.HullOccupancy;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouette;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteTruthContributor;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.HullSilhouetteReplicator;
import dev.voidcraft.model.sensor.DecayPolicy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * ADR-0134 end to end on the server side: a real hull's blocks, read through the Ship API's section reads, become an
 * exterior shell; the disclosure matrix decides which observers are owed one, at what resolution; the replication sends
 * it once, after it settles, and again only when the hull changes; and a decoy wears its launcher's shell exactly.
 */
class HullSilhouettePipelineTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plating");
    private static final ObserverId SEAT = new ObserverId(1L);
    private static final ShipKey OBSERVER = new ShipKey(900L);

    /** A closed 12 x 6 x 32 hull with a bulkhead and a sealed room's pillar inside: a block to a cell at 32 cells. */
    private static Map<BlockCell, BlockTypeId> hull() {
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        for (int x = 0; x < 12; x++) {
            for (int y = 0; y < 6; y++) {
                for (int z = 0; z < 32; z++) {
                    boolean wall = x == 0 || x == 11 || y == 0 || y == 5 || z == 0 || z == 31;
                    if (wall || z == 16 || (x == 5 && z == 8)) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        return blocks;
    }

    private static final class Scene {
        final FakeShipWorld world = new FakeShipWorld();
        final ShipKey target;
        final HullSilhouetteService service;
        final HullSilhouetteReplicator replicator;
        final KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        final ObserverKnowledge knowledge;
        final ContactProjector projector = new ContactProjector(DecayPolicy.DEFAULT);
        long tick = 100L;
        boolean designated;
        /** The contacts the observer goes on seeing every tick of {@link #run}, at their tier. */
        final Map<ShipKey, ScanTier> watched = new java.util.LinkedHashMap<>();

        Scene() {
            world.sectionReads(true);
            target = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                    new WorldPoint(0, 64, 200), Rotation.IDENTITY, 1.0),
                    new MassProperties(50_000.0, new ModelPoint(6, 3, 16)), hull());
            service = new HullSilhouetteService(world.directory(), world.blocks());
            world.blocks().addStructureListener(service);
            replicator = new HullSilhouetteReplicator(service);
            knowledge = ledger.register(ObserverContext.seated(SEAT, new ActorKey(1L), OBSERVER, StationRoles.TACTICAL,
                    0L, StationPermissions.standard(), SharePolicy.CREW));
        }

        void watch(ShipKey ship, ScanTier tier) {
            watched.put(ship, tier);
            observe(ship, tier);
        }

        void observe(ShipKey ship, ScanTier tier) {
            ContactEstimate estimate =
                    new ContactEstimate(new WorldPoint(0, 64, 200), WorldVector.ZERO, 8.0, 1.0, 24.0);
            ShipTruth.Builder truth = ShipTruth.of(ship, estimate.position(), estimate.velocity(), 24.0);
            new HullSilhouetteTruthContributor().contribute(ship, tier, truth);
            ObserverContext context = knowledge.context();
            var believed = TruthReduction.reduce(truth.build(), estimate,
                    new ObservationGeometry(200.0, 180.0, false, Optional.empty()), tier, context.grants());
            ledger.observe(SEAT, new Observation(ship, tier, new Confidence(800), estimate, Provenance.OWN_SENSORS,
                    believed, new TickStamp(tick), false));
        }

        ScienceProjection report() {
            var picture = projector.project(knowledge, new TickStamp(tick));
            var solution = picture.contacts().stream().filter(c -> designated).findFirst()
                    .map(c -> new dev.voidcraft.contract.sensor.TargetSolutionProjection(c.token(), c.tier(),
                            950, 0, java.util.OptionalInt.empty(), Optional.empty(), false));
            return new ScienceProjection(picture, List.of(), solution, List.of(), InterferenceBand.NONE,
                    Optional.empty());
        }

        /** Runs the tick loop as the publish hook does; every shell sent, in order. */
        List<HullSilhouetteProjection> run(int ticks, java.util.function.Function<ShipKey, Optional<ShipKey>> shape) {
            List<HullSilhouetteProjection> sent = new ArrayList<>();
            for (int i = 0; i < ticks; i++) {
                tick++;
                watched.forEach(this::observe);
                service.tick(new TickStamp(tick));
                sent.addAll(replicator.due(knowledge, report(), shape, new TickStamp(tick)));
            }
            return sent;
        }
    }

    private static HullSilhouette expected(int resolution) {
        HullOccupancy occupancy = new HullOccupancy(
                BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(11, 5, 31)), resolution);
        hull().keySet().forEach(cell -> occupancy.mark(cell.x(), cell.y(), cell.z()));
        return occupancy.shell();
    }

    @Test
    void aBasicContactIsOwedNothingAndAClassifiedOneItsCoarseShellOnce() {
        Scene scene = new Scene();
        scene.watch(scene.target, ScanTier.BASIC);
        assertTrue(scene.run(200, Optional::of).isEmpty(), "a detection carries no silhouette field, so no shell");
        assertTrue(scene.service.shells(scene.target).isEmpty(), "and nobody asked for the hull to be scanned");

        scene.watch(scene.target, ScanTier.BETTER);
        assertTrue(scene.report().knowledge().contacts().get(0).fields().stream()
                .anyMatch(field -> field.field() == KnowledgeField.HULL_SILHOUETTE));
        List<HullSilhouetteProjection> sent = scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of);
        assertEquals(1, sent.size(), "one shell, once it settled");
        HullSilhouetteProjection shell = sent.get(0);
        HullSilhouette coarse = expected(HullSilhouetteService.COARSE_RESOLUTION);
        assertEquals(16, shell.resolution(), "the longest side is always the resolution, whatever the hull's length");
        assertEquals(coarse.shell(), shell.shell());
        assertTrue(scene.run(200, Optional::of).isEmpty(), "never again while unchanged");
    }

    @Test
    void anAnalysisIsSentTheFineShellAndItNeverHoldsTheInterior() {
        Scene scene = new Scene();
        scene.watch(scene.target, ScanTier.DEEP);
        List<HullSilhouetteProjection> sent = scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of);
        assertEquals(1, sent.size());
        HullSilhouetteProjection shell = sent.get(0);
        assertEquals(32, shell.resolution(), "a 32-block hull at the 32-cell grid, one block to a cell");
        assertEquals(expected(HullSilhouetteService.FINE_RESOLUTION).shell(), shell.shell());
        assertFalse(shell.occupied(5, 2, 8), "the sealed room's pillar");
        assertFalse(shell.occupied(5, 2, 16), "the bulkhead");
        assertTrue(new HullSilhouetteCodec().encode(shell).length <= HullSilhouetteCodec.MAXIMUM_BYTES);
    }

    @Test
    void onlyTheDesignatedDeepTargetEarnsTheDetailedExterior() {
        Scene scene = new Scene();
        scene.watch(scene.target, ScanTier.DEEP);
        scene.designated = true;
        var sent = scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of);
        assertEquals(1, sent.size());
        var shell = sent.get(0);
        assertEquals(100, shell.resolution());
        assertEquals(expected(100).shell(), shell.shell());
        assertFalse(shell.occupied(17, 8, 26), "the sealed pillar must still be private");
        assertFalse(shell.occupied(17, 8, 51), "the sealed bulkhead must still be private");
        assertTrue(new HullSilhouetteCodec().encode(shell).length <= HullSilhouetteCodec.MAXIMUM_BYTES);
        scene.designated = false;
        var ordinary = scene.run(40, Optional::of);
        assertEquals(1, ordinary.size());
        assertEquals(32, ordinary.get(0).resolution());
        Scene shallow = new Scene();
        shallow.watch(shallow.target, ScanTier.BETTER);
        shallow.designated = true;
        var coarse = shallow.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of);
        assertEquals(16, coarse.get(0).resolution());
    }

    @Test
    void aBreachIsSentAgainAtTheNextRefresh() {
        Scene scene = new Scene();
        scene.watch(scene.target, ScanTier.DEEP);
        assertEquals(1, scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of).size());
        scene.world.authorBlockChange(scene.target, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                new BlockCell(0, 2, 8)));
        List<HullSilhouetteProjection> again = scene.run(HullSilhouetteService.REFRESH_TICKS + 40, Optional::of);
        assertEquals(1, again.size(), "the changed hull is sent once more");
        assertTrue(again.get(0).occupied(5, 2, 8), "the pillar shows through the breach");
        assertFalse(again.get(0).occupied(0, 2, 8), "the hole itself");
    }

    @Test
    void aContactOutOfSightIsNotSentItsHullsLaterChanges() {
        Scene scene = new Scene();
        scene.watch(scene.target, ScanTier.DEEP);
        assertEquals(1, scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 40, Optional::of).size());
        // She goes out of sight: still held, at the tier it decays through, but no longer observed.
        scene.watched.clear();
        scene.world.authorBlockChange(scene.target, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                new BlockCell(0, 2, 8)));
        assertTrue(scene.run(HullSilhouetteService.REFRESH_TICKS + 60, Optional::of).isEmpty(),
                "a breach nobody saw is not told: the shell is what was seen, not what is there now");
        assertTrue(scene.service.shells(scene.target).orElseThrow().generation() > 1,
                "the hull was rescanned after the breach, so a send was possible");
        assertTrue(scene.report().knowledge().contacts().get(0).fields().stream()
                        .anyMatch(field -> field.field() == KnowledgeField.HULL_SILHOUETTE),
                "and the contact is still held at a tier that carries the field: only the observation rule held it");
    }

    @Test
    void aContactDesignatedOnlyAfterItWasLostIsSentNothing() {
        Scene scene = new Scene();
        scene.observe(scene.target, ScanTier.DEEP);
        // Seen once, then never again: no scan of her can have finished while she was seen.
        assertTrue(scene.run(HullSilhouetteReplicator.SETTLE_TICKS + 200, Optional::of).isEmpty());
    }

    @Test
    void aDecoyWearsItsLaunchersShellExactly() {
        Scene scene = new Scene();
        ShipKey phantom = dev.voidcraft.model.ewar.DecoyIdentity.ofSequence(1L);
        scene.watch(scene.target, ScanTier.BETTER);
        scene.watch(phantom, ScanTier.BETTER);
        Map<ShipKey, ShipKey> worn = Map.of(scene.target, scene.target, phantom, scene.target);
        List<HullSilhouetteProjection> sent = scene.run(HullSilhouetteReplicator.SETTLE_TICKS
                + 2 * HullSilhouetteReplicator.MIN_INTERVAL_TICKS + 40, ship -> Optional.ofNullable(worn.get(ship)));
        assertEquals(2, sent.size(), "the hull and the decoy each sent one");
        assertEquals(sent.get(0).shell(), sent.get(1).shell());
        HullSilhouetteCodec codec = new HullSilhouetteCodec();
        assertEquals(codec.encode(sent.get(0)).length, codec.encode(sent.get(1)).length);
        Set<Long> tokens = Set.of(sent.get(0).contact().value(), sent.get(1).contact().value());
        assertEquals(scene.knowledge.contacts().stream().map(ContactRecord::token).map(t -> t.value())
                .collect(java.util.stream.Collectors.toSet()), tokens);
    }
}
