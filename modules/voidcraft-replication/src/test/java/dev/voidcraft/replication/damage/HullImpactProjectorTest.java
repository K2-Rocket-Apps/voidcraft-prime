package dev.voidcraft.replication.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.damage.DamageCommands;
import dev.voidcraft.domain.damage.DamageHull;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.damage.DamageWorkBudget;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HullImpactProjectorTest {

    private static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");
    private static final HullImpactProjector PROJECTOR = new HullImpactProjector();

    @Test
    @DisplayName("before any commit, summarize answers empty")
    void noCommitYetIsEmpty() {
        Fixture fx = fixture();
        assertTrue(PROJECTOR.summarize(fx.pipeline, fx.handle.ship(), unavailableBlocks(), registry())
                .isEmpty());
    }

    @Test
    @DisplayName("another ship's committed hit summarizes to nothing for this ship")
    void otherShipIsEmpty() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(10, 0, 0), THIN);
        commit(fx, hit(fx, new WorldPoint(10.5, 0.5, 0.5), new WorldVector(1, 0, 0), 4, 1));
        assertTrue(PROJECTOR.summarize(fx.pipeline, new ShipKey(999L), unavailableBlocks(), registry())
                .isEmpty());
    }

    @Test
    @DisplayName("a plan the shield fully absorbed dirties no cell, so there is nothing to summarize")
    void emptyPlanIsEmpty() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(10, 0, 0), THIN);
        // shieldAbsorbCap >= energy and bypassPermille 0: the shield stops everything, so
        // residual == 0 and the pipeline commits an empty plan with no dirtied cell.
        commit(fx, hit(fx, new WorldPoint(10.5, 0.5, 0.5), new WorldVector(1, 0, 0), 1, 1));
        assertTrue(PROJECTOR.summarize(fx.pipeline, fx.handle.ship(), unavailableBlocks(), registry())
                .isEmpty());
    }

    @Test
    @DisplayName("a real hit summarizes to the struck cell's own centre, magnitude, and sequence")
    void realHitSummarizesPositionAndMagnitude() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(10, 0, 0), THIN);
        DamagePlan plan = commit(fx, hit(fx, new WorldPoint(10.5, 0.5, 0.5), new WorldVector(1, 0, 0), 4, 0));

        HullImpactSummary summary = PROJECTOR
                .summarize(fx.pipeline, fx.handle.ship(), unavailableBlocks(), registry())
                .orElseThrow();

        assertEquals(fx.handle.ship(), summary.ship());
        assertEquals(plan.sequence(), summary.sequence());
        assertEquals(new BlockCell(10, 0, 0), summary.struckCell());
        assertEquals(new BlockCell(10, 0, 0).centreInModel(), summary.localPoint());
        assertEquals(plan.mutationUnits(), summary.mutationUnits());
        assertEquals(plan.energy().residual(), summary.residualEnergy());
        assertTrue(summary.affectedSystem().isEmpty());
        // Struck at +X with no fitted extent (fallback to standard()): dominant axis is +X.
        assertEquals(ShieldRegion.STARBOARD, summary.region());
    }

    @Test
    @DisplayName("every face is reachable and a tie prefers the default tie order")
    void dominantFacePicksEveryFace() {
        assertEquals(ShieldRegion.FORWARD, HullImpactProjector.dominantFace(new ModelVector(0, 0, 1)));
        assertEquals(ShieldRegion.AFT, HullImpactProjector.dominantFace(new ModelVector(0, 0, -1)));
        assertEquals(ShieldRegion.STARBOARD, HullImpactProjector.dominantFace(new ModelVector(1, 0, 0)));
        assertEquals(ShieldRegion.PORT, HullImpactProjector.dominantFace(new ModelVector(-1, 0, 0)));
        assertEquals(ShieldRegion.DORSAL, HullImpactProjector.dominantFace(new ModelVector(0, 1, 0)));
        assertEquals(ShieldRegion.VENTRAL, HullImpactProjector.dominantFace(new ModelVector(0, -1, 0)));
        // A forward/starboard tie must resolve the same way DEFAULT_TIE_ORDER always would.
        assertEquals(ShieldRegion.FORWARD, HullImpactProjector.dominantFace(new ModelVector(1, 0, 1)));
    }

    @Test
    @DisplayName("region classification falls back to the standard field box when the extent is unavailable")
    void classifyFallsBackToStandard() {
        ModelPoint point = new BlockCell(10, 0, 0).centreInModel();
        assertEquals(ShieldRegion.STARBOARD,
                HullImpactProjector.classify(point, unavailableBlocks(), fixture().handle));
    }

    @Test
    @DisplayName("region classification uses the hull's own fitted extent when it is available")
    void classifyUsesFittedExtentWhenAvailable() {
        ShipHandle handle = fixture().handle;
        BlockRegion extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(20, 4, 4));
        ModelPoint point = new BlockCell(20, 2, 2).centreInModel();

        ShieldFieldGeometry fitted = ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
        ModelVector offset = point.minus(fitted.origin());
        ModelVector normalized = new ModelVector(
                offset.x() / fitted.halfExtents().x(),
                offset.y() / fitted.halfExtents().y(),
                offset.z() / fitted.halfExtents().z());
        ShieldRegion expected = HullImpactProjector.dominantFace(normalized);

        assertEquals(expected, HullImpactProjector.classify(point, availableBlocks(extent), handle));
    }

    @Test
    @DisplayName("no component strike means no affected system")
    void mostDamagedSystemEmptyWhenNoStrikes() {
        assertTrue(HullImpactProjector.mostDamagedSystem(List.of(), registry()).isEmpty());
    }

    @Test
    @DisplayName("the most-damaged strike's type is resolved, not merely the first strike")
    void mostDamagedSystemPicksLargestDelta() {
        ComponentRegistry components = registry();
        ComponentRecord minor = components.register(
                new ShipKey(1L), ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(7)), ComponentCause.FIXTURE, new TickStamp(0L)).orElseThrow();
        ComponentRecord major = components.register(
                new ShipKey(1L), ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(1, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.FIXTURE, new TickStamp(0L)).orElseThrow();

        ComponentStrike minorStrike = new ComponentStrike(
                minor.key(), new BlockCell(0, 0, 0),
                new ComponentHealth(10, 10), new ComponentHealth(9, 10));
        ComponentStrike majorStrike = new ComponentStrike(
                major.key(), new BlockCell(1, 0, 0),
                new ComponentHealth(10, 10), new ComponentHealth(2, 10));

        Optional<ComponentTypeId> system = HullImpactProjector.mostDamagedSystem(
                List.of(minorStrike, majorStrike), components);
        assertEquals(Optional.of(ProbeTypes.MARKER), system);
    }

    @Test
    @DisplayName("a strike whose component the registry no longer knows yields no system, not a throw")
    void mostDamagedSystemUnresolvableKeyIsEmpty() {
        ComponentRegistry components = registry();
        ComponentRecord probe = components.register(
                new ShipKey(1L), ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(7)), ComponentCause.FIXTURE, new TickStamp(0L)).orElseThrow();
        components.remove(probe.key(), new ShipKey(1L), probe.revision(),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L));
        ComponentStrike strike = new ComponentStrike(
                probe.key(), new BlockCell(0, 0, 0),
                new ComponentHealth(10, 10), new ComponentHealth(0, 10));
        assertTrue(HullImpactProjector.mostDamagedSystem(List.of(strike), components).isEmpty());
    }

    private static ComponentRegistry registry() {
        return new ComponentRegistry(ProbeTypes.catalog());
    }

    private static ShipBlockPort unavailableBlocks() {
        return new FakeBlocks(Optional.empty());
    }

    private static ShipBlockPort availableBlocks(BlockRegion extent) {
        return new FakeBlocks(Optional.of(extent));
    }

    private static DamageHit hit(
            Fixture fx, WorldPoint impact, WorldVector incoming, int energy, int shieldAbsorbCap) {
        return new DamageHit(fx.handle, 1L, impact, Optional.of(incoming), energy, shieldAbsorbCap, 0,
                DamageKind.RAY, 0, "test", fx.nextSequence++);
    }

    private static DamagePlan commit(Fixture fx, DamageHit damageHit) {
        DamagePlan plan = fx.commands.resolve(DamageOrigin.SERVER, damageHit).orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        return plan;
    }

    private static Fixture fixture() {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(THIN,
                new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, BlockTypeId.AIR));
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(
                hull, catalog, config, ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline));
    }

    private static final class Fixture {
        private final ShipHandle handle;
        private final DamageHull hull;
        private final DamagePipeline pipeline;
        private final DamageCommands commands;
        private long nextSequence = 1L;

        private Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline, DamageCommands commands) {
            this.handle = handle;
            this.hull = hull;
            this.pipeline = pipeline;
            this.commands = commands;
        }
    }

    /** A block port whose extent is fixed for the life of the test. */
    private static final class FakeBlocks implements ShipBlockPort {
        private final Optional<BlockRegion> extent;

        private FakeBlocks(Optional<BlockRegion> extent) {
            this.extent = extent;
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return extent.map(ShipResult::of).orElse(ShipResult.unavailable(FaultCode.SHIP_NOT_LOADED));
        }

        @Override
        public long maxSampleRegionCells() {
            return 4096L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not needed by this test");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            // not needed by this test
        }
    }
}
