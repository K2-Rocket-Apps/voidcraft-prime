package dev.voidcraft.domain.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ShieldSystemTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final TickStamp TICK = new TickStamp(10L);

    private static Fixture fixture() {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShieldSystem system = new ShieldSystem(registry);
        ShipKey key = new ShipKey(1L);
        ShipHandle handle = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        system.install(new ShieldBankSnapshot(
                key, 0L, ShieldFieldGeometry.unitBox(), ShieldBankSnapshot.charged(key, 100).regions()));
        system.bindFrame(handle, 1L, frame);
        return new Fixture(system, registry, handle, frame);
    }

    @Test
    @DisplayName("a world impact classifies, commits, and retains region plus frame version")
    void resolveAndCommit() {
        Fixture f = fixture();
        WorldPoint impact = f.frame.toWorld(new ModelPoint(0, 0, 1));
        ShieldHitPlan plan = f.system.resolve(
                f.handle, 1L, impact, Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "hit-1").orElseThrow();
        assertEquals(ShieldRegion.FORWARD, plan.classification().region());
        f.system.acknowledge(f.system.snapshotDirty());
        assertTrue(f.system.snapshotDirty().isEmpty());
        ShieldHitResult hit = f.system.commit(f.handle, plan, TICK).orElseThrow();
        assertEquals(ShieldRegion.FORWARD, hit.region());
        assertEquals(1L, hit.frameVersion());
        assertEquals(TICK, hit.sourceTick());
        assertEquals(impact, f.frame.toWorld(hit.localImpact()));
        assertEquals(hit, f.system.lastHit(f.handle.ship()).orElseThrow());
        assertEquals(1, f.system.committedThisTick().size());
        assertEquals(
                100.0,
                f.system.snapshot(f.handle.ship()).orElseThrow()
                        .region(ShieldRegion.FORWARD).charge());
        assertTrue(f.system.snapshotDirty().isEmpty(), "a hit must not persist charge");
    }

    @Test
    @DisplayName("a plan classified for one ship cannot be committed onto another")
    void planIsBoundToTheShip() {
        Fixture f = fixture();
        ShieldHitPlan plan = f.system.resolve(
                f.handle, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "owned").orElseThrow();
        ShipHandle other = new ShipHandle(new ShipKey(99L), ShipEpoch.INITIAL);
        assertEquals(
                ShieldFaultCode.SHIELD_UNKNOWN,
                f.system.commit(other, plan, TICK).fault().orElseThrow().code());
        ShipHandle nextEpoch = new ShipHandle(f.handle.ship(), f.handle.epoch().next());
        assertEquals(
                ShieldFaultCode.EPOCH_SUPERSEDED,
                f.system.commit(nextEpoch, plan, TICK).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an idle tick clears committedThisTick so P9 cannot replay yesterday's hit")
    void idleTickClearsCommittedHits() {
        Fixture f = fixture();
        ShieldHitPlan plan = f.system.resolve(
                f.handle, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "once").orElseThrow();
        f.system.commit(f.handle, plan, TICK).orElseThrow();
        assertEquals(1, f.system.committedThisTick().size());
        f.system.beginTick(new TickStamp(11L));
        assertTrue(f.system.committedThisTick().isEmpty());
        assertTrue(f.system.lastHit(f.handle.ship()).isPresent());
    }

    @Test
    @DisplayName("a stale frame version is refused and does not classify")
    void frameVersionMismatch() {
        Fixture f = fixture();
        f.system.bindFrame(f.handle, 2L, f.frame);
        ShieldResult<ShieldHitPlan> result = f.system.resolve(
                f.handle, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "stale");
        assertEquals(ShieldFaultCode.FRAME_VERSION_MISMATCH, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("unload drops the bound view so a later hit is SHIP_NOT_LOADED")
    void unload() {
        Fixture f = fixture();
        f.system.unbind(f.handle.ship());
        ShieldResult<ShieldHitPlan> result = f.system.resolve(
                f.handle, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "unloaded");
        assertEquals(ShieldFaultCode.SHIP_NOT_LOADED, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an epoch-bumped handle is EPOCH_SUPERSEDED until the new incarnation is bound")
    void splitEpoch() {
        Fixture f = fixture();
        ShipHandle next = new ShipHandle(f.handle.ship(), f.handle.epoch().next());
        ShieldResult<ShieldHitPlan> stale = f.system.resolve(
                next, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "split");
        assertEquals(ShieldFaultCode.EPOCH_SUPERSEDED, stale.fault().orElseThrow().code());
        f.system.bindFrame(next, 1L, f.frame);
        ShieldHitPlan plan = f.system.resolve(
                next, 1L, new WorldPoint(0, 0, 1), Optional.empty(), Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT, "split-ok").orElseThrow();
        assertEquals(ShieldRegion.FORWARD, plan.classification().region());
    }

    @Test
    @DisplayName("independent region state and emitter keys survive a replace")
    void independentStateAndEmitters() {
        Fixture f = fixture();
        ComponentRecord emitter = f.registry.register(
                f.handle.ship(),
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(0, 0, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                TICK).orElseThrow();
        ShieldBankSnapshot charged = f.system.setEmitters(
                f.handle.ship(), 0L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow();
        assertEquals(List.of(emitter.key()), charged.region(ShieldRegion.FORWARD).emitters());
        ShieldRegionState aft = new ShieldRegionState(
                ShieldRegion.AFT, 50, 10, false, true, 0.25, List.of());
        ShieldBankSnapshot updated = f.system.replaceRegion(f.handle.ship(), 1L, aft).orElseThrow();
        assertEquals(10.0, updated.region(ShieldRegion.AFT).charge());
        assertTrue(updated.region(ShieldRegion.AFT).collapsed());
        assertEquals(100.0, updated.region(ShieldRegion.FORWARD).charge());
        assertEquals(List.of(emitter.key()), updated.region(ShieldRegion.FORWARD).emitters());
    }

    @Test
    @DisplayName("the crew's colour survives every other bank mutation and a reload's sanitising")
    void colourSurvivesEveryOtherMutation() {
        Fixture f = fixture();
        ShipKey ship = f.handle.ship();
        ShieldBankSnapshot green = f.system.setColour(ship, 0L, ShieldColour.GREEN).orElseThrow();
        assertEquals(ShieldColour.GREEN, green.colour());
        assertEquals(1L, green.revision());
        assertEquals(ShieldFaultCode.STALE_REVISION,
                f.system.setColour(ship, 0L, ShieldColour.AMBER).fault().orElseThrow().code(),
                "a colour change is revision-checked like every other bank write");

        ComponentRecord emitter = f.registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(0, 0, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                TICK).orElseThrow();
        assertEquals(ShieldColour.GREEN, f.system.setEmitters(
                ship, 1L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow().colour());
        assertEquals(ShieldColour.GREEN, f.system.replaceRegion(ship, 2L, new ShieldRegionState(
                ShieldRegion.AFT, 50, 10, true, false, 0.25, List.of())).orElseThrow().colour());
        assertEquals(ShieldColour.GREEN, f.system.setGeometry(
                ship, 3L, ShieldFieldGeometry.standard()).orElseThrow().colour());

        // A reload that finds an emitter gone rebuilds the bank; the colour must come with it.
        ShieldBankSnapshot saved = f.system.snapshot(ship).orElseThrow();
        ShieldSystem reloaded = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        reloaded.install(saved);
        ShieldBankSnapshot sanitised = reloaded.snapshot(ship).orElseThrow();
        assertTrue(sanitised.region(ShieldRegion.FORWARD).emitters().isEmpty(), "the stale emitter was dropped");
        assertEquals(ShieldColour.GREEN, sanitised.colour());
    }

    @Test
    @DisplayName("a probe component cannot be associated as an emitter")
    void emitterMustDeclareCapability() {
        ComponentTypeCatalogWithBoth both = new ComponentTypeCatalogWithBoth();
        ComponentRegistry registry = new ComponentRegistry(both.catalog);
        ShieldSystem system = new ShieldSystem(registry);
        ShipKey ship = new ShipKey(2L);
        system.install(ShieldBankSnapshot.charged(ship, 100));
        ComponentRecord probe = registry.register(
                ship,
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(1, 1, 1), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.component.fixture.ProbeExtension(1)),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
        ShieldResult<ShieldBankSnapshot> refused = system.setEmitters(
                ship, 0L, ShieldRegion.FORWARD, List.of(probe.key()));
        assertEquals(ShieldFaultCode.EMITTER_INVALID, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("CLIENT origin cannot classify, claim a region, or mutate state")
    void clientOriginIsIgnored() {
        Fixture f = fixture();
        ShieldCommands commands = new ShieldCommands(f.system);
        WorldPoint impact = new WorldPoint(0, 0, 1);
        assertEquals(
                ShieldFaultCode.UNAUTHORIZED_ORIGIN,
                commands.resolveImpact(
                        ShieldCommandOrigin.CLIENT, f.handle, 1L, impact, Optional.empty(),
                        Optional.empty(), ShieldHitCause.AUTHORITATIVE_IMPACT, "client")
                        .fault().orElseThrow().code());
        assertEquals(
                ShieldFaultCode.UNAUTHORIZED_ORIGIN,
                commands.claimRegion(ShieldCommandOrigin.CLIENT, f.handle, ShieldRegion.AFT)
                        .fault().orElseThrow().code());
        assertEquals(
                ShieldFaultCode.UNAUTHORIZED_ORIGIN,
                commands.claimRegion(ShieldCommandOrigin.SERVER, f.handle, ShieldRegion.AFT)
                        .fault().orElseThrow().code());
        assertEquals(
                ShieldFaultCode.UNAUTHORIZED_ORIGIN,
                commands.replaceRegion(
                        ShieldCommandOrigin.CLIENT,
                        f.handle.ship(),
                        0L,
                        ShieldRegionState.charged(ShieldRegion.FORWARD, 1))
                        .fault().orElseThrow().code());
        ShieldHitPlan plan = commands.resolveImpact(
                ShieldCommandOrigin.SERVER, f.handle, 1L, impact, Optional.empty(),
                Optional.empty(), ShieldHitCause.AUTHORITATIVE_IMPACT, "server").orElseThrow();
        assertEquals(ShieldRegion.FORWARD, plan.classification().region());
    }

    @Test
    @DisplayName("debug faces match classification of their world centres")
    void debugMatches() {
        Fixture f = fixture();
        var view = f.system.debugView(f.handle).orElseThrow();
        assertEquals(1L, view.frameVersion());
        for (var face : view.faces()) {
            ShieldHitPlan plan = f.system.resolve(
                    f.handle, 1L, face.worldCentre(), Optional.empty(), Optional.empty(),
                    ShieldHitCause.FIXTURE, "debug").orElseThrow();
            assertEquals(face.region(), plan.classification().region());
        }
    }

    @Test
    @DisplayName("a mutation after snapshotDirty keeps the ship dirty through acknowledge")
    void dirtyGeneration() {
        Fixture f = fixture();
        List<ShieldBankSnapshot> first = f.system.snapshotDirty();
        assertEquals(1, first.size());
        f.system.replaceRegion(
                f.handle.ship(), 0L, ShieldRegionState.charged(ShieldRegion.PORT, 80)).orElseThrow();
        f.system.acknowledge(first);
        assertEquals(1, f.system.snapshotDirty().size());
    }

    /**
     * Issue #109: a bank's field box fits itself to the ship's own hull as soon as both a block
     * port and a real extent exist, without any caller having to fit one, and refits when a
     * structure-changed notification says the hull moved.
     */
    @Nested
    @DisplayName("Issue #109: automatic field-box fitting")
    class GeometryFitting {

        private final ShipKey key = new ShipKey(42L);
        private final ShipHandle handle = new ShipHandle(key, ShipEpoch.INITIAL);
        private final ShipFrame shipFrame = new ShipFrame(
                OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);

        /** Reproduces the issue's own report verbatim under an unfitted standard() box. */
        private final BlockRegion offOriginHull =
                BlockRegion.between(new BlockCell(20, 10, 5), new BlockCell(29, 15, 24));

        private ShipDirectory oneActiveShip() {
            return new ShipDirectory() {
                @Override
                public ShipResult<ShipHandle> resolve(ShipKey ship) {
                    return ShipResult.of(handle);
                }

                @Override
                public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
                    return ShipResult.of(ShipLifecycleState.ACTIVE);
                }

                @Override
                public Set<ShipHandle> activeShips() {
                    return Set.of(handle);
                }
            };
        }

        private ShipStatePort constantFrame() {
            return new ShipStatePort() {
                @Override
                public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
                    return ShipResult.of(shipFrame);
                }

                @Override
                public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
                    throw new UnsupportedOperationException("not needed by this test");
                }
            };
        }

        /** A block port whose extent this test can change between ticks, to drive a refit. */
        private final class FakeBlocks implements ShipBlockPort {
            private BlockRegion extent;

            private FakeBlocks(BlockRegion extent) {
                this.extent = extent;
            }

            @Override
            public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
                return extent == null
                        ? ShipResult.unavailable(FaultCode.SHIP_NOT_LOADED)
                        : ShipResult.of(extent);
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
                // Not needed: this test drives onStructureChanged directly rather than through a
                // real subscription, the same way ShieldSystem itself never samples a block there.
            }
        }

        @Test
        @DisplayName("a new bank fits its box to the hull and classifies without an explicit fit")
        void newBankFitsToTheHullAutomatically() {
            FakeBlocks blocks = new FakeBlocks(offOriginHull);
            ShieldSystem system = new ShieldSystem(
                    new ComponentRegistry(ShieldEmitterTypes.catalog()),
                    Optional.empty(),
                    Optional.of(blocks));

            system.bindActiveFrames(oneActiveShip(), constantFrame(), TICK);

            ShieldFieldGeometry expected =
                    ShieldFieldGeometry.fittedTo(offOriginHull, ShieldFieldGeometry.standard());
            assertEquals(expected, system.snapshot(key).orElseThrow().geometry());

            ModelVector portAxis = ShieldRegion.PORT.outwardAxis();
            ModelPoint portHit = expected.origin().plus(new ModelVector(
                    portAxis.x() * expected.halfExtents().x(),
                    portAxis.y() * expected.halfExtents().y(),
                    portAxis.z() * expected.halfExtents().z()));
            ShieldHitPlan plan = system.resolve(
                    handle, 1L, shipFrame.toWorld(portHit), Optional.empty(), Optional.empty(),
                    ShieldHitCause.AUTHORITATIVE_IMPACT, "issue-109").orElseThrow();
            assertEquals(ShieldRegion.PORT, plan.classification().region());
        }

        @Test
        @DisplayName("without a block port a new bank keeps standard() exactly as before Issue #109")
        void noBlockPortKeepsStandardGeometry() {
            ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
            system.bindActiveFrames(oneActiveShip(), constantFrame(), TICK);
            assertEquals(ShieldFieldGeometry.standard(), system.snapshot(key).orElseThrow().geometry());
        }

        @Test
        @DisplayName("a stable ship's geometry is not recomputed on ticks with no structure change")
        void stableShipIsNotRefitOnOrdinaryTicks() {
            FakeBlocks blocks = new FakeBlocks(offOriginHull);
            ShieldSystem system = new ShieldSystem(
                    new ComponentRegistry(ShieldEmitterTypes.catalog()),
                    Optional.empty(),
                    Optional.of(blocks));

            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(1L));
            long fittedRevision = system.snapshot(key).orElseThrow().revision();

            // A hull query that would misbehave if it were consulted every tick: any later call
            // throws, so a second and third bindActiveFrames proves ensureBank did not re-read it.
            blocks.extent = null;
            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(2L));
            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(3L));

            assertEquals(fittedRevision, system.snapshot(key).orElseThrow().revision());
        }

        @Test
        @DisplayName("a structure change queues a refit that the next tick applies")
        void structureChangeRefitsAnExistingBank() {
            BlockRegion shrunkHull =
                    BlockRegion.between(new BlockCell(20, 10, 5), new BlockCell(24, 15, 24));
            FakeBlocks blocks = new FakeBlocks(offOriginHull);
            ShieldSystem system = new ShieldSystem(
                    new ComponentRegistry(ShieldEmitterTypes.catalog()),
                    Optional.empty(),
                    Optional.of(blocks));

            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(1L));
            ShieldFieldGeometry beforeLoss = system.snapshot(key).orElseThrow().geometry();
            long revisionBeforeLoss = system.snapshot(key).orElseThrow().revision();

            // The bow is blown off; the hull's own extent shrinks, and the structure listener
            // learns about it exactly as it would from a real ShipBlockPort.addStructureListener
            // subscription — the callback only records the ship, it never samples a block.
            blocks.extent = shrunkHull;
            system.onStructureChanged(new ShipStructureChange(
                    handle, shrunkHull, StructureChangeKind.BLOCKS_REMOVED, new TickStamp(2L),
                    Optional.empty()));
            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(2L));

            ShieldBankSnapshot after = system.snapshot(key).orElseThrow();
            ShieldFieldGeometry expected =
                    ShieldFieldGeometry.fittedTo(shrunkHull, ShieldFieldGeometry.standard());
            assertEquals(expected, after.geometry());
            assertTrue(!after.geometry().equals(beforeLoss));
            assertEquals(revisionBeforeLoss + 1L, after.revision());
        }

        @Test
        @DisplayName("a refit rebuilds the bank from the tick's own bind and keeps the crew's colour")
        void refitKeepsTheCrewsColour() {
            BlockRegion shrunkHull =
                    BlockRegion.between(new BlockCell(20, 10, 5), new BlockCell(24, 15, 24));
            FakeBlocks blocks = new FakeBlocks(offOriginHull);
            ShieldSystem system = new ShieldSystem(
                    new ComponentRegistry(ShieldEmitterTypes.catalog()),
                    Optional.empty(),
                    Optional.of(blocks));
            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(1L));
            long fitted = system.snapshot(key).orElseThrow().revision();
            system.setColour(key, fitted, ShieldColour.AMBER).orElseThrow();

            // Nobody commands anything here: the hull loses its bow, and the next tick's P2 bind
            // refits the field box on its own. ADR-0060 D13 makes the colour a crew setting, so an
            // unrelated rebuild of the bank must carry it rather than fall back to the default.
            blocks.extent = shrunkHull;
            system.onStructureChanged(new ShipStructureChange(
                    handle, shrunkHull, StructureChangeKind.BLOCKS_REMOVED, new TickStamp(2L),
                    Optional.empty()));
            system.bindActiveFrames(oneActiveShip(), constantFrame(), new TickStamp(2L));

            ShieldBankSnapshot after = system.snapshot(key).orElseThrow();
            assertEquals(ShieldFieldGeometry.fittedTo(shrunkHull, ShieldFieldGeometry.standard()),
                    after.geometry(), "the refit under test did not happen");
            assertEquals(fitted + 2L, after.revision(), "the colour change and the refit are one write each");
            assertEquals(ShieldColour.AMBER, after.colour(), "refitting the field box reset the crew's colour");
        }
    }

    private record Fixture(
            ShieldSystem system, ComponentRegistry registry, ShipHandle handle, ShipFrame frame) {
    }

    private static final class ComponentTypeCatalogWithBoth {
        private final dev.voidcraft.domain.component.ComponentTypeCatalog catalog =
                new dev.voidcraft.domain.component.ComponentTypeCatalog();

        private ComponentTypeCatalogWithBoth() {
            catalog.register(ProbeTypes.probeDescriptor());
            catalog.register(ProbeTypes.markerDescriptor());
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
        }
    }
}
