package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.ContactCrushPlanner;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.collision.ContactSliceCoordinator;
import dev.voidcraft.domain.collision.ContactSliceJournal;
import dev.voidcraft.domain.collision.GroundCrashDriver;
import dev.voidcraft.domain.collision.ShipContactColumns;
import dev.voidcraft.domain.collision.ShipCrashDriver;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #669 (C2): two hulls in one crash, both crushed in one slice through the coordinator. */
class ShipCrashDriverIntegrationTest {
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId ARMOR = new BlockTypeId("voidcraft", "belt_armor");
    private static final ShipFrame FRAME_A = new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
            new WorldPoint(0, 64, 0), Rotation.IDENTITY, 1);
    private static final ShipFrame FRAME_B = new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
            new WorldPoint(5, 64, 0), Rotation.IDENTITY, 1);
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000);
    private static final CollisionCalibration CALIBRATION = new CollisionCalibration(1, 1, 1000, 1 << 24);

    private static CollisionConfig config(boolean gate) {
        return new CollisionConfig(gate ? EnumSet.of(CollisionGate.SHIP_SHIP_DAMAGE)
                : EnumSet.noneOf(CollisionGate.class), EnumSet.allOf(CollisionDimension.class),
                CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
    }

    private static CollisionConfig paged(CollisionConfig base, int cells) {
        var c = base.caps();
        var caps = new dev.voidcraft.model.collision.CollisionCaps(c.maxJoulesPerEpisode(), cells,
                c.maxPendingEpisodesPerShip(), c.maxPendingEpisodesServer(), c.maxImpactSpeed(), c.shockPermille());
        return new CollisionConfig(base.gates(), base.dimensions(), caps, Optional.of(CALIBRATION));
    }

    @Test
    void aSingleCellPageKeepsTheRestOfTheMeasuredFaceAheadOfTheBacking() {
        var base = config(true);
        var cfg = paged(base, 1);
        Rig rig = new Rig(cfg, PLATE, PLATE, 180, 0);
        rig.crash();
        rig.tick();
        var progress = rig.book.drainDirty().get(0).episodes().get(0).progress().orElseThrow();
        for (var side : List.of(progress.a().orElseThrow(), progress.b().orElseThrow())) {
            assertTrue(side.opening(), side.toString());
            assertEquals(8, side.layer(), rig.driver.recent() + " " + side);
            assertEquals(8, side.waiting().stream().limit(8).map(cut -> cut.cell()).distinct().count());
        }
        for (int i = 1; i < 9; i++) {
            rig.revision = new ContactCrushView.Revision(1, i + 1);
            rig.tick();
        }
        assertEquals(18, rig.pressures.size(), rig.driver.recent().toString());
        for (double load : rig.pressures) {
            assertEquals(rig.pressures.get(0), load, 1e-5);
        }
    }

    @Test
    void unreadableMaterialBeyondTheFirstPageCannotTransferTheLoad() {
        var base = config(true);
        var cfg = paged(base, 1);
        Rig rig = new Rig(cfg, PLATE, PLATE, 180, 0);
        rig.crash();
        long work = rig.episode().ledger().pending();
        assertTrue(work > 0);
        rig.missingFace = true;
        rig.tick();
        assertTrue(rig.pressures.isEmpty(), rig.driver.recent().toString());
        assertEquals(work, rig.episode().ledger().pending());
        rig.missingFace = false;
        rig.tick();
        assertEquals(2, rig.pressures.size());
        assertEquals(rig.pressures.get(0), rig.pressures.get(1), 1e-5);
    }

    @Test
    void aSmallPageCannotMultiplyScrapePressure() {
        assertEquals(scrapePressure(9), scrapePressure(1), 1e-5);
    }

    private static double scrapePressure(int cells) {
        var base = new CollisionConfig(EnumSet.of(CollisionGate.SHIP_SHIP_DAMAGE, CollisionGate.SCRAPE_DAMAGE),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
        var cfg = paged(base, cells);
        Rig rig = new Rig(cfg, PLATE, PLATE, 2, 0);
        rig.crash();
        for (int i = 0; i < 4; i++) {
            rig.tick();
        }
        rig.pressures.clear();
        for (int step = 0; step < 20 && rig.pressures.isEmpty(); step++) {
            rig.graze(rig.callback + 2 + 2L * step, 30 - step, 29 - step, rig.mass * 9.81 * 12 / 60);
            rig.tick();
        }
        assertTrue(!rig.pressures.isEmpty(), rig.driver.recent().toString());
        return rig.pressures.get(0);
    }

    @Test
    void buriedNeighboursDoNotCarryTheOpeningForce() {
        // Only the middle of three rows can bear. The common force now acts on a third of the area.
        assertEquals(3 * openingPressure(9, false), openingPressure(9, true), 1e-5);
    }

    @Test
    void aSmallerPlanningPageDoesNotConcentrateTheOpeningForce() {
        assertEquals(openingPressure(9, false), openingPressure(1, false), 1e-5);
        assertEquals(openingPressure(9, true), openingPressure(1, true), 1e-5);
    }

    private static double openingPressure(int cells, boolean recessed) {
        var base = config(true);
        var cfg = paged(base, cells);
        Rig rig = new Rig(cfg, PLATE, PLATE, 180, 0);
        rig.recessed = recessed;
        rig.crash();
        rig.tick();
        assertEquals(2, rig.pressures.size(), rig.driver.recent().toString());
        assertEquals(rig.pressures.get(0), rig.pressures.get(1), 1e-5);
        return rig.pressures.get(0);
    }

    @Test
    void identicalOuterPlatesCanTransferLoadIntoDifferentBackingAreas() {
        Rig rig = new Rig(config(true), PLATE, PLATE, 180, 0);
        // Behind B's three-by-three face, only a single central strut connects.
        for (var cell : List.copyOf(rig.world.placedBlocks(rig.b).keySet())) {
            if (Math.abs(cell.z()) > 1 || (cell.x() != -2 && (cell.y() != 1 || cell.z() != 0))) {
                rig.world.authorBlockChange(rig.b, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(cell));
            }
        }
        rig.crash();
        for (int i = 1; i <= 12; i++) {
            rig.revision = new ContactCrushView.Revision(1, i);
            rig.tick();
        }
        var receipts = rig.episodeOrRecent().slices();
        assertTrue(receipts.get(0).consumedA() > 0 && receipts.get(0).consumedB() > 0);
        assertTrue(receipts.stream().skip(1).anyMatch(s -> s.consumedB() > 0 && s.consumedA() == 0),
                rig.driver.recent().toString());
    }

    @Test
    void scrapeCannotBypassTheShipCollisionGate() {
        var cfg = new CollisionConfig(EnumSet.of(CollisionGate.SCRAPE_DAMAGE),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(CALIBRATION));
        var rig = new Rig(cfg, PLATE, PLATE, 2, 0);
        rig.graze(10, 30, 20, 300_000);
        var ledger = rig.episodeOrRecent().ledger();
        assertTrue(ledger.generated() > 0);
        assertEquals(0, ledger.pending());
    }

    @Test
    void lateralBuriedColumnsMustNotCancelTheEntireExposedStrike() {
        Rig rig = new Rig(config(true), PLATE, PLATE, 60, 0);
        rig.recessed = true;
        rig.crash();
        rig.tick();
        var ledger = rig.episodeOrRecent().ledger();
        assertTrue(ledger.consumed() > 0, rig.driver.recent().toString());
        assertTrue(rig.state.integrityCount(rig.a) > 0 && rig.state.integrityCount(rig.b) > 0);
    }

    @Test
    void punchingThroughTheLastFittingDoesNotTurnAirIntoARigidHull() {
        Rig rig = new Rig(config(true), PLATE, ARMOR, 180, 0);
        for (var cell : List.copyOf(rig.world.placedBlocks(rig.a).keySet())) {
            if (!cell.equals(new BlockCell(2, 1, 0))) {
                rig.world.authorBlockChange(rig.a, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(cell));
            }
        }
        rig.crash();
        for (int i = 1; i < 15; i++) {
            rig.revision = new ContactCrushView.Revision(1, i);
            rig.tick();
        }
        assertTrue(rig.world.placedBlocks(rig.a).isEmpty());
        assertEquals(0, rig.episodeOrRecent().slices().stream().mapToLong(EpisodeRecord.Slice::consumedB).sum(),
                rig.driver.recent().toString());
    }

    @Test
    void twoEqualHullsBothLosePlatingInOneSlice() {
        Rig rig = new Rig(config(true), PLATE, PLATE, 60, 0);
        rig.crash();
        long pending = rig.episode().ledger().pending();
        assertTrue(pending > 0, rig.events + " " + rig.book.diagnostic(rig.episode().id()));
        rig.tick();
        var slice = rig.episodeOrRecent().slices().get(0);
        assertEquals(EpisodeRecord.SliceState.COMMITTED, slice.state(), rig.driver.recent().toString());
        assertTrue(slice.consumedA() > 0 && slice.consumedB() > 0, rig.driver.recent().toString());
        assertTrue(rig.state.integrityCount(rig.a) > 0 && rig.state.integrityCount(rig.b) > 0,
                "both hulls' plating lost integrity: " + rig.driver.recent());
        var split = rig.splitOrRecent();
        assertTrue(Math.abs(split[0] - split[1]) <= 1, "equal hulls split evenly: " + rig.driver.recent());
    }

    @Test
    void armourInFrontTakesLessThanThePlateItMeets() {
        Rig rig = new Rig(config(true), PLATE, ARMOR, 60, 0);
        rig.crash();
        for (int tick = 0; tick < 8; tick++) {
            rig.tick();
        }
        var episode = rig.episodeOrRecent();
        long toA = episode.slices().stream().mapToLong(EpisodeRecord.Slice::consumedA).sum();
        long toB = episode.slices().stream().mapToLong(EpisodeRecord.Slice::consumedB).sum();
        assertTrue(toA > toB, "plate A " + toA + " against armor B " + toB + ": " + rig.driver.recent());
        assertTrue(rig.state.integrityCount(rig.a) > 0, rig.driver.recent().toString());
        assertEquals(0, rig.state.integrityCount(rig.b), "the armor the plate yields against is untouched");
    }

    @Test
    void aTargetMovingAwayTakesLessThanOneStandingStill() {
        Rig still = new Rig(config(true), PLATE, PLATE, 60, 0);
        still.crash();
        Rig fleeing = new Rig(config(true), PLATE, PLATE, 60, 40);
        fleeing.crash();
        assertTrue(fleeing.episode().ledger().pending() < still.episode().ledger().pending(),
                fleeing.episode().ledger().pending() + " vs " + still.episode().ledger().pending());
    }

    @Test
    void withoutTheGateNeitherHullIsTouched() {
        Rig rig = new Rig(config(false), PLATE, PLATE, 60, 0);
        rig.crash();
        rig.tick();
        assertEquals(0, rig.episodeOrRecent().slices().size());
        assertEquals(75, rig.blocks(rig.a));
        assertEquals(75, rig.blocks(rig.b));
    }

    @Test
    void aBubbleThatRecoversAfterFailureCannotCancelWorkAlreadyTransmittedInsideTheHull() {
        Rig control = new Rig(config(true), PLATE, PLATE, 180, 0);
        Rig recovered = new Rig(config(true), PLATE, PLATE, 180, 0);
        for (Rig rig : List.of(control, recovered)) {
            rig.crash();
            rig.tick();
            assertTrue(rig.episode().ledger().consumed() > 0 && rig.episode().ledger().pending() > 0,
                    rig.driver.recent().toString());
        }
        long opening = control.episode().ledger().consumed();
        recovered.defenseB = Optional.of("shield");
        for (int tick = 0; tick < 12; tick++) {
            control.revision = recovered.revision = new ContactCrushView.Revision(1, tick + 2);
            control.tick();
            recovered.tick();
        }
        long paid = control.episodeOrRecent().ledger().consumed();
        assertTrue(paid > opening);
        assertEquals(paid, recovered.episodeOrRecent().ledger().consumed(), recovered.driver.recent().toString());
        assertEquals(control.blocks(control.a), recovered.blocks(recovered.a));
        assertEquals(control.blocks(control.b), recovered.blocks(recovered.b));
    }

    @Test
    void aShieldOnEitherHullGatesTheRam() {
        Rig rig = new Rig(config(true), PLATE, PLATE, 60, 0);
        rig.defenseB = Optional.of("shield");
        rig.crash();
        rig.tick();
        assertEquals(0, rig.episodeOrRecent().slices().size());
        assertEquals(75, rig.blocks(rig.a));
        assertEquals(75, rig.blocks(rig.b));
        assertTrue(rig.driver.recent().toString().contains("gated: B shield up"), rig.driver.recent().toString());
    }

    @Test
    void aProtectedHullStruckByARammerStandsRigidAndTheRammerTakesTheWork() {
        Rig rig = new Rig(config(true), PLATE, PLATE, 60, 0);
        rig.protectB = true;
        rig.crash();
        for (int tick = 0; tick < 8; tick++) {
            rig.tick();
        }
        var responsibility = rig.asked.stream().collect(java.util.stream.Collectors.toMap(
                source -> source.otherShip().orElseThrow().ship(),
                dev.voidcraft.model.damage.ContactSource::responsibility, (x, y) -> x));
        assertEquals(dev.voidcraft.model.damage.ContactSource.Responsibility.TARGET, responsibility.get(rig.b),
                "A, the rammer, is responsible for her own damage");
        assertEquals(dev.voidcraft.model.damage.ContactSource.Responsibility.OTHER, responsibility.get(rig.a),
                "B, standing still, is not");
        var episode = rig.episodeOrRecent();
        long toA = episode.slices().stream().mapToLong(EpisodeRecord.Slice::consumedA).sum();
        long toB = episode.slices().stream().mapToLong(EpisodeRecord.Slice::consumedB).sum();
        assertTrue(toA > 0, rig.driver.recent().toString());
        assertEquals(0, toB, rig.driver.recent().toString());
        assertEquals(0, rig.state.integrityCount(rig.b), "the protected hull is untouched");
        assertEquals(75, rig.blocks(rig.b));
        assertTrue(rig.driver.recent().toString().contains("protected A=- B=COLLISION_NOT_RESPONSIBLE"),
                rig.driver.recent().toString());
    }

    @Test
    void aFlankGrazeWearsBothHullsAlongTheTrack() {
        CollisionConfig grazes = new CollisionConfig(EnumSet.of(CollisionGate.SHIP_SHIP_DAMAGE,
                CollisionGate.SCRAPE_DAMAGE), EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(),
                Optional.of(CALIBRATION));
        Rig rig = new Rig(grazes, PLATE, PLATE, 2, 0);
        rig.crash();
        for (int tick = 0; tick < 4; tick++) {
            rig.tick();
        }
        int beforeA = rig.state.integrityCount(rig.a);
        int beforeB = rig.state.integrityCount(rig.b);
        for (int step = 0; step < 20; step++) {
            rig.graze(rig.callback + 2 + 2L * step, 30 - step, 29 - step, rig.mass * 9.81 * 12 / 60);
            rig.tick();
        }
        assertTrue(rig.driver.describe().contains("scrapes=") && !rig.driver.describe().contains("scrapes=0"),
                rig.driver.describe() + " " + rig.driver.recent());
        assertTrue(rig.state.integrityCount(rig.a) > beforeA, "A's flank wore: " + rig.driver.recent());
        assertTrue(rig.state.integrityCount(rig.b) > beforeB, "B's flank wore: " + rig.driver.recent());
        var ledger = rig.episodeOrRecent().ledger();
        assertEquals(ledger.generated(), ledger.pending() + ledger.reserved() + ledger.consumed()
                + ledger.releasedTotal(), "the ledger balances");
    }

    @Test
    void workIsConservedAcrossTheWholeRam() {
        Rig rig = new Rig(config(true), PLATE, ARMOR, 60, 0);
        rig.crash();
        long generated = rig.episode().ledger().pending();
        for (int tick = 0; tick < 20; tick++) {
            rig.tick();
        }
        var episode = rig.episodeOrRecent();
        var ledger = episode.ledger();
        assertEquals(generated, ledger.generated() - ledger.released(
                dev.voidcraft.model.collision.WorkLedger.ReleaseReason.EPISODE_CAP), ledger.toString());
        long bySlice = episode.slices().stream().mapToLong(slice -> slice.consumedA() + slice.consumedB()).sum();
        assertEquals(ledger.consumed(), bySlice, "every consumed joule is one side's committed damage");
        assertTrue(ledger.consumed() > 0);
    }

    private static final class Rig implements ContactCrushView, CollisionMaterialPort {
        final FakeShipWorld world = new FakeShipWorld();
        final ShipKey a;
        final ShipKey b;
        final ShipHandle handleA;
        final ShipHandle handleB;
        final DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        final DamageEngine engine;
        final ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        final List<String> events = new ArrayList<>();
        final ShipCrashDriver driver;
        final CollisionConfig config;
        final double speed;
        final double away;
        final double mass = 20_000;
        final ComponentRegistry registry;
        Revision revision = new Revision(1, 1);
        long callback = 10;
        Optional<String> defenseB = Optional.empty();
        boolean protectB;
        boolean recessed;
        boolean missingFace;
        final List<Double> pressures = new java.util.ArrayList<>();
        final List<dev.voidcraft.model.damage.ContactSource> asked = new ArrayList<>();

        Rig(CollisionConfig config, BlockTypeId hullA, BlockTypeId hullB, double speed, double away) {
            this.config = config;
            this.speed = speed;
            this.away = away;
            a = world.addShip(FRAME_A, new MassProperties(mass, ModelPoint.ORIGIN), hull(hullA));
            b = world.addShip(FRAME_B, new MassProperties(mass, ModelPoint.ORIGIN), hull(hullB));
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            var topology = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            var allocation = new PowerAllocationSystem(registry, topology);
            var shields = new ShieldSystem(registry, Optional.empty(), Optional.of(world.blocks()));
            var power = new ShieldPowerSystem(registry, shields, allocation, topology, ShieldTuning.defaults(),
                    ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
            var protection = new ProtectionPolicy() {
                @Override
                public ProtectionVerdict evaluate(dev.voidcraft.model.damage.DamageHit hit) {
                    return ProtectionVerdict.ALLOW;
                }

                @Override
                public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                    return ProtectionVerdict.ALLOW;
                }
            };
            engine = new DamageEngine(world.directory(), world.state(), world.blocks(), registry, shields, power,
                    ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), protection, state,
                    new BoundedInvalidationQueue(8),
                    Optional.of(new BoundedCausalJournal(CausalJournalLimits.patrol())));
            engine.useContactView(this, new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog()));
            world.lifecycle().addLifecycleListener(shields);
            world.lifecycle().addLifecycleListener(power);
            world.lifecycle().addLifecycleListener(engine);
            for (ShipKey ship : List.of(a, b)) {
                world.suspend(ship);
                world.reload(ship);
            }
            handleA = world.handleOf(a);
            handleB = world.handleOf(b);
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
            book.useEventObserver(event -> events.add(event.kind() + " " + event.detail()));
            var coordinator = new ContactSliceCoordinator(book, ContactSliceJournal.NONE,
                    ContactSliceCoordinator.Faults.NONE);
            driver = new ShipCrashDriver(book, coordinator, () -> this.config, new ShipContactColumns(this),
                    new GroundCrashDriver.Damage() {
                        @Override
                        public Optional<ContactCrushPlanner> planner() {
                            return engine.contactPlanner();
                        }

                        @Override
                        public Optional<ContactCrushView> view() {
                            return engine.contactView();
                        }

                        @Override
                        public Optional<Long> frameVersion(ShipHandle target) {
                            return engine.boundFrameVersion(target);
                        }

                        @Override
                        public Optional<String> defenseUp(ShipHandle target) {
                            return target.ship().equals(b) && defenseB.isPresent() ? defenseB
                                    : engine.contactDefenseUp(target.ship());
                        }

                        @Override
                        public Optional<String> protectedFrom(ShipHandle target,
                                dev.voidcraft.model.damage.DamageProvenance provenance) {
                            var source = provenance.contact().orElseThrow();
                            asked.add(source);
                            return protectB && target.ship().equals(b)
                                    && !source.responsibility().targetResponsible()
                                    ? Optional.of("COLLISION_NOT_RESPONSIBLE") : Optional.empty();
                        }

                        @Override
                        public DamageResult<DamagePlan> admit(ContactDamageRequest request) {
                            pressures.add(request.plan().patch().pressurePa());
                            return engine.admitContact(DamageOrigin.SERVER, request);
                        }

                        @Override
                        public DamageResult<DamageCommit> commit(DamagePlan plan) {
                            return engine.commitContact(DamageOrigin.SERVER, plan);
                        }

                        @Override
                        public Optional<dev.voidcraft.model.damage.DamageFault> preflight(DamagePlan plan) {
                            return engine.preflightContact(plan);
                        }

                        @Override
                        public void abandon(DamagePlan plan) {
                            engine.abandonContact(plan);
                        }
                    });
        }

        private static Map<BlockCell, BlockTypeId> hull(BlockTypeId type) {
            Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    for (int y = 0; y <= 2; y++) {
                        blocks.put(new BlockCell(x, y, z), type);
                    }
                }
            }
            return blocks;
        }

        int blocks(ShipKey ship) {
            return world.placedBlocks(ship).size();
        }

        /** A runs into B along +x: the contact is A's +x face against B's -x face, at world x = 3. */
        void crash() {
            var velocityA = new WorldVector(speed, 0, 0);
            var velocityB = new WorldVector(away, 0, 0);
            var propsA = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var propsB = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var entryA = new ModelPoint(3, 1.5, .5);
            var entryB = new ModelPoint(-2, 1.5, .5);
            var normal = new ModelVector(-1, 0, 0);
            // Equal masses, perfectly plastic: each side's impulse is the reduced mass times the closing speed.
            double impulse = mass / 2 * (speed - away);
            var centre = new WorldVector((speed + away) / 2, 0, 0);
            var bodyA = new CollisionWitness.Body(sample(handleA, FRAME_A, propsA, velocityA, callback),
                    sample(handleA, FRAME_A, propsA, velocityA, callback),
                    sample(handleA, FRAME_A, propsA, centre, callback + 1), FRAME_A, new BlockCell(2, 1, 0),
                    entryA, normal, velocityA, Optional.of(new WorldVector(-impulse, 0, 0)));
            var bodyB = new CollisionWitness.Body(sample(handleB, FRAME_B, propsB, velocityB, callback),
                    sample(handleB, FRAME_B, propsB, velocityB, callback),
                    sample(handleB, FRAME_B, propsB, centre, callback + 1), FRAME_B, new BlockCell(-2, 1, 0),
                    entryB, normal, velocityB, Optional.of(new WorldVector(impulse, 0, 0)));
            var witness = new CollisionWitness(FRAME_A.dimension(), bodyA, bodyB, FRAME_A.toWorld(entryA),
                    new WorldVector(-1, 0, 0), .5, speed - away, Optional.empty(),
                    CollisionWitness.Confidence.MEASURED, new CollisionWitness.Engine("fake", "test"),
                    CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
            var result = new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.VALIDATED,
                    CollisionWitnessTracker.Reason.MEASURED, callback + 1, handleA, Optional.of(handleB),
                    Optional.of(witness));
            book.observe(new CollisionWitnessTracker.Report(List.of(result), Map.of(), 0, 0, 0, 0, 0, List.of(), 0,
                    0, List.of()), world.tick().tick(), config, key -> true);
        }

        /**
         * Issue #676 (C9): A slides along B's -x face in +z at {@code slip} m/s (barely closing in x), and the step
         * leaves it at {@code slipAfter}; {@code normalImpulse} is the face's normal impulse over the step.
         */
        void graze(long step, double slip, double slipAfter, double normalImpulse) {
            var propsA = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var propsB = new MassProperties(mass, new ModelPoint(.5, 1.5, .5));
            var entryA = new ModelPoint(3, 1.5, .5);
            var entryB = new ModelPoint(-2, 1.5, .5);
            var normal = new ModelVector(-1, 0, 0);
            var before = new WorldVector(0.5, 0, slip);
            // Equal masses exchange the measured tangential impulse. No unmodelled thruster braking.
            double delta = (slip - slipAfter) / 2;
            var after = new WorldVector(0, 0, slip - delta);
            var bodyA = new CollisionWitness.Body(sample(handleA, FRAME_A, propsA, before, step),
                    sample(handleA, FRAME_A, propsA, before, step),
                    sample(handleA, FRAME_A, propsA, after, step + 1), FRAME_A, new BlockCell(2, 1, 0),
                    entryA, normal, before, Optional.of(new WorldVector(-normalImpulse, 0, -mass * delta)));
            var bodyB = new CollisionWitness.Body(sample(handleB, FRAME_B, propsB, WorldVector.ZERO, step),
                    sample(handleB, FRAME_B, propsB, WorldVector.ZERO, step),
                    sample(handleB, FRAME_B, propsB, new WorldVector(0, 0, delta), step + 1), FRAME_B,
                    new BlockCell(-2, 1, 0),
                    entryB, normal, WorldVector.ZERO,
                    Optional.of(new WorldVector(normalImpulse, 0, mass * delta)));
            var witness = new CollisionWitness(FRAME_A.dimension(), bodyA, bodyB, FRAME_A.toWorld(entryA),
                    new WorldVector(-1, 0, 0), .5, 0.5, Optional.empty(),
                    CollisionWitness.Confidence.MEASURED, new CollisionWitness.Engine("fake", "test"),
                    CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
            var result = new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.VALIDATED,
                    CollisionWitnessTracker.Reason.MEASURED, step + 1, handleA, Optional.of(handleB),
                    Optional.of(witness));
            book.observe(new CollisionWitnessTracker.Report(List.of(result), Map.of(), 0, 0, 0, 0, 0, List.of(), 0,
                    0, List.of()), world.tick().tick(), config, key -> true);
        }

        private CollisionWitness.Sample sample(ShipHandle handle, ShipFrame frame, MassProperties props,
                WorldVector velocity, long step) {
            return new CollisionWitness.Sample(new ShipKinematics(handle, frame, props, INERTIA, velocity,
                    WorldVector.ZERO, world.tick(), step), ActuatorGeneration.INITIAL, 1, step, step);
        }

        void tick() {
            TickStamp tick = world.tick();
            engine.beginTick(tick);
            driver.resolve(tick);
            driver.commit(tick);
            world.advanceTick();
        }

        EpisodeRecord episode() {
            return book.snapshot().open().get(0);
        }

        EpisodeRecord episodeOrRecent() {
            List<EpisodeRecord> all = new ArrayList<>(book.snapshot().open());
            all.addAll(book.snapshot().recent());
            return all.get(0);
        }

        long[] splitOrRecent() {
            var split = driver.recent().stream().filter(outcome -> outcome.what().startsWith("split")).findFirst()
                    .orElseThrow();
            return new long[] {split.joulesA(), split.joulesB()};
        }

        private ShipKey key(ShipHandle target) {
            return target.ship();
        }

        private static boolean boundary(BlockCell cell) {
            return Math.abs(cell.x()) == 2 || Math.abs(cell.z()) == 2 || cell.y() == 0 || cell.y() == 2;
        }

        private Sample material(BlockTypeId type) {
            return type.equals(ARMOR) ? new Sample(type, true, 50, 1200) : new Sample(type, true, 2, 6);
        }

        @Override
        public ShipResult<Revision> revision(ShipHandle target) {
            return ShipResult.of(revision);
        }

        @Override
        public ShipResult<Cell> sample(ShipHandle target, Revision expected, BlockCell cell, TickStamp tick) {
            if (missingFace && target.equals(handleB) && cell.equals(new BlockCell(-2, 2, 1))) {
                return ShipResult.unavailable(dev.voidcraft.model.fault.FaultCode.REGION_NOT_RESIDENT);
            }
            ShipKey ship = key(target);
            return world.blocks().sample(world.handleOf(ship), cell).map(block -> {
                Sample material = block.solid() ? material(block.type()) : Sample.EMPTY;
                var occupants = registry.inRegion(ship, BlockRegion.of(cell)).orElseThrow().stream()
                        .map(item -> new DamageOccupant(item.key(), cell, item.health())).toList();
                SurfaceCellState surface = !block.solid() ? SurfaceCellState.EMPTY
                        : boundary(cell) && (!recessed || cell.y() == 1)
                                ? SurfaceCellState.EXTERIOR : SurfaceCellState.INTERIOR;
                return new Cell(surface, material, false, occupants);
            });
        }

        @Override
        public ShipResult<Sample> hullMaterial(ShipHandle target, BlockCell cell) {
            return world.blocks().sample(world.handleOf(key(target)), cell)
                    .map(block -> block.solid() ? material(block.type()) : Sample.EMPTY);
        }

        @Override
        public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
            return ShipResult.of(Sample.EMPTY);
        }
    }
}
