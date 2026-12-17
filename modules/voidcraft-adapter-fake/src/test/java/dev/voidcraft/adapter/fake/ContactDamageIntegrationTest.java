package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.alert.ShipAlertFeed;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushPlanner;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.collision.ContactDamagePlan;
import dev.voidcraft.domain.collision.ContactPatch;
import dev.voidcraft.domain.collision.ImpactReport;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.hullfield.ExteriorShellService;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Exercises the live damage transaction over the Ship API fake and real B2 planner. */
class ContactDamageIntegrationTest {
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    private static final BlockTypeId PLATE = type("hull_plate");
    private static final BlockTypeId REACTIVE = type("reactive_plate");
    private static final BlockTypeId SLAG = type("slag");
    private static final long PLATE_J = 4_000_000L;
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final WorldVector GROUND_NORMAL = new WorldVector(0, 1, 0);
    private static final ShipFrame FRAME = new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN,
            new WorldPoint(0, 64, 0), Rotation.IDENTITY, 1);
    private static final MassProperties MASS = new MassProperties(1000, ModelPoint.ORIGIN);
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000);

    @Test
    void oneAndTwentyCommitExactlyTheOrderedPatchAndConserveTheSuppliedEu() {
        for (int count : List.of(1, 20)) {
            Rig rig = new Rig(count + 1, PLATE, DamageConfig.defaults(DamageTier.S));
            var incoming = rig.plan(count, count * PLATE_J / 2);
            rig.reads.clear();
            var observed = new AtomicReference<DamagePlan>();
            rig.engine.addCommitObserver((plan, tick) -> observed.set(plan));
            rig.engine.addOutcomeObserver(outcome -> {
                throw new AssertionError("CONTACT must never reach the weapon outcome channel");
            });
            rig.engine.addSubmitObserver((request, tick) -> {
                throw new AssertionError("CONTACT must never reach the weapon submit channel");
            });
            var shield = count == 1 ? ContactDamageRequest.Layer.NOT_CONSULTED
                    : ContactDamageRequest.Layer.CONSULTED_UPSTREAM;
            var request = new ContactDamageRequest(incoming, rig.engine.boundFrameVersion(rig.handle).orElseThrow(),
                    111, shield, ContactDamageRequest.Layer.NOT_CONSULTED);
            var admitted = rig.engine.admitContact(DamageOrigin.SERVER, request).orElseThrow();
            assertEquals(DamageKind.CONTACT, admitted.kind());
            assertEquals(new EnergyAccount(111, 0, 0, 111, 0, 111, 0, 0), admitted.energy());
            var cells = incoming.changes().stream().map(change -> change.integrity().cell()).toList();
            assertEquals(cells, admitted.dirtyCells());
            assertEquals(cells, rig.reads);
            assertEquals(0, rig.state.integrityCount(rig.ship));
            rig.commit(admitted);
            assertEquals(cells, rig.reads.subList(count, 2 * count));
            assertEquals(count, rig.state.integrityCount(rig.ship));
            cells.forEach(cell -> assertEquals(6, rig.state.remainingIntegrity(rig.ship, cell, PLATE, 12)));
            assertEquals(12, rig.state.remainingIntegrity(rig.ship, rig.cells.get(count), PLATE, 12));
            assertEquals(count + 1, rig.world.placedBlocks(rig.ship).size());
            assertEquals(admitted, observed.get());
            assertEquals(1, rig.invalidations.snapshot(rig.ship, 4).size());
            assertEquals(DamageFaultCode.BUDGET_DEFERRED, rig.engine.commitContact(DamageOrigin.SERVER, admitted)
                    .fault().orElseThrow().code());
            var causal = rig.journal.details(rig.ship).stream()
                    .filter(entry -> entry.kind() == CausalKind.CONTACT_DAMAGE)
                    .map(entry -> (CausalOutcome.ContactDamage) entry.outcome()).findFirst().orElseThrow();
            assertEquals(shield.name(), causal.shield());
            assertEquals("NOT_CONSULTED", causal.hullField());
            assertEquals(111, causal.incoming());
            assertTrue(causal.source().terrainCell().isPresent());
        }
    }

    @Test
    void commitRefusesTheWholePatchWhenItsLastCellHasBeenReplacedOrWorn() {
        for (boolean replacement : List.of(false, true)) {
            Rig rig = new Rig(20, PLATE, DamageConfig.defaults(DamageTier.S));
            var plan = rig.admit(rig.plan(20, 20 * PLATE_J), 20);
            BlockCell changed = plan.integrityChanges().get(19).cell();
            if (replacement) {
                rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(changed, SLAG));
            } else {
                rig.state.applyIntegrity(rig.ship, List.of(new BlockIntegrityChange(changed, PLATE, 12, 12, 11)));
            }
            var fault = rig.engine.commitContact(DamageOrigin.SERVER, plan).fault().orElseThrow();
            assertEquals(DamageFaultCode.BUDGET_DEFERRED, fault.code());
            assertTrue(fault.detail().orElseThrow().contains(changed.toString()));
            assertEquals(20, rig.world.placedBlocks(rig.ship).size());
            assertEquals(replacement ? 0 : 1, rig.state.integrityCount(rig.ship));
            assertEquals(0, rig.publications.get());
            assertTrue(rig.invalidations.snapshot(rig.ship, 4).isEmpty());
        }
    }

    @Test
    void activeIncarnationRevisionResidencyAndProtectionAllFenceCommit() {
        for (String failure : List.of("revision", "residency", "protection", "frame")) {
            Rig rig = new Rig(1, PLATE, DamageConfig.defaults(DamageTier.S));
            var original = rig.plan(1, PLATE_J);
            var plan = rig.admit(original, 10);
            DamageFaultCode expected;
            switch (failure) {
                case "revision" -> {
                    rig.revision = new ContactCrushView.Revision(1, 2);
                    expected = DamageFaultCode.BUDGET_DEFERRED;
                }
                case "residency" -> {
                    rig.world.markRegionNotResident(rig.ship, true);
                    expected = DamageFaultCode.REGION_NOT_RESIDENT;
                }
                case "protection" -> {
                    rig.permission = ProtectionVerdict.deny("TEST_CLAIM");
                    expected = DamageFaultCode.PROTECTED;
                }
                case "frame" -> {
                    rig.engine.pipeline(rig.ship).orElseThrow().bindFrame(rig.handle, 77, FRAME);
                    expected = DamageFaultCode.INVALID_HIT;
                }
                default -> throw new AssertionError(failure);
            }
            assertEquals(expected, rig.engine.commitContact(DamageOrigin.SERVER, plan).fault().orElseThrow().code());
            assertEquals(PLATE, rig.world.placedBlocks(rig.ship).get(ORIGIN));
            assertEquals(0, rig.publications.get());
        }
    }

    @Test
    void losingTheEngineFrameAbandonsReactiveContactWithoutACommitOrSecondary() {
        Rig rig = new Rig(1, REACTIVE, DamageConfig.defaults(DamageTier.S));
        var request = rig.request(rig.plan(1, 1_700_000), 42);
        var plan = rig.engine.admitContact(DamageOrigin.SERVER, request).orElseThrow();
        rig.shields.unbind(rig.ship);
        rig.engine.refreshExternalFrames();

        var outcome = rig.engine.commitContact(DamageOrigin.SERVER, plan);
        assertEquals(Optional.of("CONTACT_FRAME_UNAVAILABLE"), outcome.fault().orElseThrow().detail());
        assertEquals(Optional.of("CONTACT_FRAME_UNAVAILABLE"),
                rig.engine.admitContact(DamageOrigin.SERVER, request).fault().orElseThrow().detail());
        assertEquals(REACTIVE, rig.world.placedBlocks(rig.ship).get(ORIGIN));
        assertEquals(0, rig.state.queuedCount(rig.ship));
        assertEquals(0, rig.alerts.raisedOccurrences());
        assertEquals(0, rig.invalidations.size());
    }

    @Test
    void clientAndUnknownShipAreRefusedBeforeReadingCells() {
        Rig rig = new Rig(1, PLATE, DamageConfig.defaults(DamageTier.S));
        var valid = rig.request(rig.plan(1, PLATE_J), 8);
        var absent = rig.request(rig.plan(new ShipHandle(new ShipKey(999), ShipEpoch.INITIAL), 1, PLATE_J), 8);
        rig.reads.clear();
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN,
                rig.engine.admitContact(DamageOrigin.CLIENT, valid).fault().orElseThrow().code());
        var unknown = rig.engine.admitContact(DamageOrigin.SERVER, absent).fault().orElseThrow();
        assertEquals(DamageFaultCode.SHIP_NOT_LOADED, unknown.code());
        assertEquals(Optional.of("SHIP_UNKNOWN"), unknown.detail());
        assertTrue(rig.reads.isEmpty());
    }

    @Test
    void oversizedSliceDefersIntactAndASlicedOfferUsesTheExistingTierBudget() {
        Rig rig = new Rig(97, PLATE, DamageConfig.defaults(DamageTier.S));
        var large = rig.plan(97, 97 * PLATE_J / 2);
        var chopped = rig.plan(96, 96 * PLATE_J / 2);
        rig.reads.clear();
        assertEquals(DamageFaultCode.BUDGET_DEFERRED,
                rig.engine.admitContact(DamageOrigin.SERVER, rig.request(large, 97)).fault().orElseThrow().code());
        assertTrue(rig.reads.isEmpty());
        assertEquals(0, rig.state.integrityCount(rig.ship));
        rig.commit(rig.admit(chopped, 96));
        assertEquals(96, rig.state.integrityCount(rig.ship));
        assertEquals(12, rig.state.remainingIntegrity(rig.ship, rig.cells.get(96), PLATE, 12));
        assertTrue(rig.engine.pipeline(rig.ship).orElseThrow().admission().overCommitBudget());
    }

    @Test
    void scanAndResolveCapsAreSharedWithWeaponWork() {
        var config = new DamageConfig(DamageTier.S, 16, 256, 8, 768, 1);
        Rig rig = new Rig(2, PLATE, config);
        var plan = rig.request(rig.plan(2, 2 * PLATE_J), 8);
        for (int attempt = 0; attempt < 8; attempt++) {
            var fault = rig.engine.admitContact(DamageOrigin.SERVER, plan).fault().orElseThrow();
            assertEquals(Optional.of("CONTACT_SLICE_EXCEEDS_ADMISSION"), fault.detail());
        }
        assertEquals(DamageFaultCode.RATE_LIMITED,
                rig.engine.admitContact(DamageOrigin.SERVER, plan).fault().orElseThrow().code());
        rig.submitBlast(1, 40);
        rig.engine.resolveQueued();
        assertEquals(Optional.of(DamageFaultCode.RATE_LIMITED),
                rig.engine.traces(rig.ship).get(0).terminalFault());
        assertEquals(2, rig.world.placedBlocks(rig.ship).size());
    }

    @Test
    void remnantsComponentDamageAndReactiveSecondariesUseThePhysicalRules() {
        var config = DamageConfig.defaults(DamageTier.S);
        for (var entry : Map.of(type("capital_armor"), 80_000_000L, type("ablative_plate"), 1_800_000L).entrySet()) {
            Rig rig = new Rig(1, entry.getKey(), config);
            rig.commit(rig.admit(rig.plan(1, entry.getValue()), 12));
            assertEquals(SLAG, rig.world.placedBlocks(rig.ship).get(ORIGIN));
            assertEquals(0, rig.state.queuedCount(rig.ship));
        }
        Rig rig = new Rig(1, REACTIVE, config);
        var component = rig.component(1, ORIGIN, 1);
        rig.registry.restoreShip(rig.ship, List.of(component)).orElseThrow();
        var plan = rig.admit(rig.plan(1, 1_700_000), 21);
        rig.commit(plan);
        assertEquals(0, rig.registry.get(component.key(), rig.ship).orElseThrow().health().current());
        assertEquals(1, rig.state.queuedCount(rig.ship));
        assertEquals(1, rig.alerts.raisedOccurrences());
        var secondary = rig.state.snapshotDirty().get(0).queued().get(0).request();
        assertEquals(DamageKind.SECONDARY_BLAST, secondary.kind());
        assertEquals(40, secondary.energy());
        assertTrue(secondary.provenance().flatMap(DamageProvenance::contact).isPresent());
    }

    @Test
    void aCommittedContactCreatesRepairTasksAndRecountsHullLossWithItsCause() {
        Rig rig = new Rig(64, PLATE, DamageConfig.defaults(DamageTier.S));
        var conditions = new ComponentConditionLedger(rig.registry);
        var status = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(
                rig.registry, conditions, ship -> Optional.empty(), (ship, cell) -> Optional.empty(),
                ship -> OptionalInt.of(rig.world.placedBlocks(ship).size())));
        var change = new AtomicReference<ShipCombatStatusChange>();
        status.addListener(change::set);
        status.tick(rig.world.tick().tick(), List.of(rig.ship));
        var repair = new RepairSystem(RepairTuning.defaults(), rig.world.blocks(), rig.registry,
                (action, task) -> Optional.empty(), new RepairInventoryPort() {
                    @Override
                    public Optional<RepairReservation> reserve(
                            RepairActionKey action, RepairToolId tool, RepairMaterial material) {
                        throw new AssertionError("reporting damage cannot take repair materials");
                    }
                    @Override
                    public void consume(RepairReservation reservation) {
                        throw new AssertionError("reporting damage cannot consume repair materials");
                    }
                    @Override
                    public void refund(RepairReservation reservation) {
                        throw new AssertionError("reporting damage cannot refund repair materials");
                    }
                }, Optional.empty(), Optional.empty(), Optional.empty(), rig.engine::nextBlockPlanId);
        rig.engine.addCommitObserver(status);
        rig.engine.addCommitObserver(repair);

        var contact = rig.admit(rig.plan(32, 32 * PLATE_J), 500);
        assertTrue(repair.tasks(rig.handle).isEmpty());
        rig.commit(contact);
        assertEquals(32, repair.tasks(rig.handle).size());
        assertTrue(repair.tasks(rig.handle).stream().allMatch(task -> task.causeRef().equals(contact.causeRef())));
        status.tick(rig.world.tick().tick() + ShipCombatStatusSystem.RECOUNT_INTERVAL_TICKS, List.of(rig.ship));
        assertEquals(ShipCombatStatus.DESTROYED, status.status(rig.ship));
        assertEquals(contact.causeRef(), change.get().destructionStrike().orElseThrow().causeRef());
        assertTrue(change.get().destructionStrike().orElseThrow().sourceShip().isEmpty());
    }

    @Test
    void refusedComponentBatchLeavesBlocksComponentsAndFeedbackUntouched() {
        Rig rig = new Rig(2, REACTIVE, DamageConfig.defaults(DamageTier.S));
        var first = rig.component(1, rig.cells.get(0), 1);
        var invalid = rig.component(2, rig.cells.get(1), Long.MAX_VALUE);
        rig.registry.restoreShip(rig.ship, List.of(first, invalid)).orElseThrow();
        var oriented = new BlockMutation.SetBlock(ORIGIN, REACTIVE, Optional.of(BlockFacing.EAST),
                new BlockProperties(Map.of("half", "top")));
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle, new PlanId(50), List.of(oriented))).orElseThrow();
        var before = rig.world.blocks().sample(rig.handle, ORIGIN).orElseThrow();
        var events = new AtomicInteger();
        rig.registry.addListener(event -> events.incrementAndGet());
        rig.registry.addCommitListener(event -> events.incrementAndGet());
        var plan = rig.admit(rig.plan(2, 3_400_000), 26);
        var fault = rig.engine.commitContact(DamageOrigin.SERVER, plan).fault().orElseThrow();
        assertEquals(Optional.of("CONTACT_COMPONENT_CHANGED"), fault.detail());
        assertEquals(before, rig.world.blocks().sample(rig.handle, ORIGIN).orElseThrow());
        rig.world.sectionReads(true);
        assertEquals(oriented.properties(), rig.world.blocks().readSection(rig.handle, 0, 0, 0)
                .orElseThrow().entry(0, 0, 0).properties());
        assertEquals(2, rig.world.placedBlocks(rig.ship).size());
        assertEquals(first, rig.registry.get(first.key(), rig.ship).orElseThrow());
        assertEquals(invalid, rig.registry.get(invalid.key(), rig.ship).orElseThrow());
        assertEquals(0, events.get());
        assertEquals(0, rig.state.integrityCount(rig.ship));
        assertEquals(0, rig.state.queuedCount(rig.ship));
        assertEquals(0, rig.publications.get());
        assertEquals(0, rig.alerts.raisedOccurrences());
        assertTrue(rig.invalidations.snapshot(rig.ship, 4).isEmpty());
        assertTrue(rig.journal.details(rig.ship).isEmpty());
    }

    @Test
    void blockAdapterRefusalRollsBackStagedIntegrityAndComponentHealth() {
        Rig rig = new Rig(1, PLATE, DamageConfig.defaults(DamageTier.S));
        var component = rig.component(1, ORIGIN, 1);
        rig.registry.restoreShip(rig.ship, List.of(component)).orElseThrow();
        rig.state.applyIntegrity(rig.ship, List.of(new BlockIntegrityChange(ORIGIN, PLATE, 12, 12, 6)));
        var events = new AtomicInteger();
        rig.registry.addListener(event -> events.incrementAndGet());
        rig.registry.addCommitListener(event -> events.incrementAndGet());
        var plan = rig.admit(rig.plan(1, PLATE_J / 2), 26);
        rig.world.refuseNextSilentCommit(rig.ship);

        assertEquals(DamageFaultCode.REGION_NOT_RESIDENT,
                rig.engine.commitContact(DamageOrigin.SERVER, plan).fault().orElseThrow().code());
        assertEquals(PLATE, rig.world.placedBlocks(rig.ship).get(ORIGIN));
        assertEquals(component, rig.registry.get(component.key(), rig.ship).orElseThrow());
        assertEquals(6, rig.state.remainingIntegrity(rig.ship, ORIGIN, PLATE, 12));
        assertEquals(0, events.get());
        assertEquals(0, rig.alerts.raisedOccurrences());
        assertEquals(0, rig.publications.get());
        assertEquals(0, rig.invalidations.size());
        assertTrue(rig.journal.details(rig.ship).isEmpty());
    }

    @Test
    void contactAndBlastAdmissionAtMatchedHullSizes() {
        var config = new DamageConfig(DamageTier.M, 16, 256, 8, 4096, DamageConfig.SCAN_CEILING);
        for (int count : List.of(1, 20, 100, 640)) {
            long contactNanos = 0;
            long blastNanos = 0;
            for (int repeat = 0; repeat < 5; repeat++) {
                Rig contact = new Rig(count, PLATE, config);
                var request = contact.request(contact.plan(count, count * PLATE_J), count * 72);
                contact.reads.clear();
                long start = System.nanoTime();
                var plan = contact.engine.admitContact(DamageOrigin.SERVER, request).orElseThrow();
                contactNanos += System.nanoTime() - start;
                assertEquals(count, contact.reads.size());
                assertEquals(count, plan.mutationUnits());

                Rig blast = new Rig(count, PLATE, config);
                var edge = blast.cells.get(count - 1);
                int radius = Math.max(1, (int) Math.ceil(Math.hypot(edge.x(), edge.z())));
                blast.submitBlast(radius, count * 72);
                start = System.nanoTime();
                blast.engine.resolveQueued();
                blastNanos += System.nanoTime() - start;
                assertEquals(count, blast.engine.pipeline(blast.ship).orElseThrow().admission().metrics().unitsUsed());
            }
            System.out.printf("Contact/blast admission, %,d changed cells, mean %,.0f / %,.0f ns%n",
                    count, contactNanos / 5.0, blastNanos / 5.0);
        }
    }

    private static BlockTypeId type(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    @Test
    void aFieldOnlyCommitConsumesExactlyTheLocalWorkOnceAndPausesRegeneration() {
        Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
        Field field = new Field(rig, 10);
        var before = field.charge();
        var patch = rig.plan(1, 2_750);
        assertEquals(2_000, patch.spent().value());
        assertEquals(750, patch.remaining().value());
        assertTrue(patch.changes().isEmpty());
        var hit = rig.admit(patch, 0);
        assertEquals(2, hit.energy().fieldAbsorbed());
        assertEquals(2, hit.energy().incoming());
        assertEquals(before, field.charge());
        assertTrue(rig.engine.preflightContact(hit).isEmpty());
        rig.commit(hit);
        assertEquals(before - 2, field.charge());
        assertTrue(rig.invalidations.snapshot(rig.ship, 4).isEmpty());
        assertTrue(rig.engine.commitContact(DamageOrigin.SERVER, hit).fault().isPresent());
        assertEquals(before - 2, field.charge());
        var events = field.fields.drainEvents();
        assertEquals(1, events.stream().filter(event ->
                event instanceof dev.voidcraft.model.hullfield.HullFieldEvent.PolarizedImpact impact
                        && impact.point().equals(ORIGIN.centreInModel()) && impact.absorbed() == 2).count());
        assertEquals(before - 2, field.fields.drainDirty().get(0).charges().get(field.section));
        field.step();
        assertEquals(before - 2, field.charge());
        for (int i = 0; i < 120; i++) {
            field.step();
        }
        assertEquals(before, field.charge());
    }

    @Test
    void overloadSpendsSectionOnceAndPassesTheRestToThePlateOrRollsBackBoth() {
        for (boolean refuse : List.of(true, false)) {
            Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
            Field field = new Field(rig, 10);
            int charge = (int) field.charge();
            var before = field.fields.snapshot(rig.ship).orElseThrow().charges();
            var patch = rig.plan(1, PLATE_J + charge * 1000L);
            assertEquals(PLATE_J + charge * 1000L, patch.spent().value());
            assertEquals(1, patch.crushedCells().size());
            var hit = rig.admit(patch, (int) (PLATE_J / 1000));
            assertEquals(charge, hit.energy().fieldAbsorbed());
            assertEquals(PLATE_J / 1000, hit.energy().residual());
            if (refuse) {
                rig.world.refuseNextSilentCommit(rig.ship);
                assertTrue(rig.engine.commitContact(DamageOrigin.SERVER, hit).fault().isPresent());
                assertEquals(before, field.fields.snapshot(rig.ship).orElseThrow().charges());
                assertTrue(field.fields.drainEvents().isEmpty());
                assertTrue(field.fields.drainDirty().isEmpty());
                assertEquals(PLATE, rig.world.placedBlocks(rig.ship).get(ORIGIN));
            } else {
                rig.commit(hit);
                assertEquals(0.0, field.charge());
                var after = field.fields.snapshot(rig.ship).orElseThrow().charges();
                before.forEach((section, value) -> {
                    if (section != field.section) {
                        assertEquals(value, after.get(section));
                    }
                });
            }
        }
    }

    @Test
    void simultaneousColumnsCannotOverdrawAnySectionOrRepeatAnAlreadySpentHit() {
        Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
        Field field = new Field(rig, 10);
        var balances = field.fields.snapshot(rig.ship).orElseThrow().charges();
        int total = balances.values().stream().mapToInt(Double::intValue).sum();
        var patch = rig.plan(25, total * 1_000L);
        assertEquals(total * 1_000L, patch.spent().value());
        var hit = rig.admit(patch, 0);
        assertEquals(total, hit.energy().fieldAbsorbed());
        rig.commit(hit);
        assertTrue(field.fields.snapshot(rig.ship).orElseThrow().charges().values().stream()
                .allMatch(balance -> balance < 1));
        assertEquals(0, rig.plan(25, total * 1_000L).spent().value());
    }

    @Test
    void helmNamesAFieldOnlyContactAndNamesHullWhenWorkCrossesTheField() {
        Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
        Field field = new Field(rig, 10);
        var patch = rig.plan(1, 2_000);
        assertEquals(ImpactReport.Layer.FIELD, ImpactReport.of(patch, patch.spent().value(), 1).orElseThrow().layer());
        var through = rig.plan(1, PLATE_J + (long) field.charge() * 1000);
        assertEquals(ImpactReport.Layer.HULL,
                ImpactReport.of(through, through.spent().value(), 1).orElseThrow().layer());
    }

    @Test
    void splittingTheOfferCannotUnlockAnotherShareOfADamagedEmittersReserve() {
        Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
        new Field(rig, 5);
        long full = rig.plan(1, 150_000).spent().value();
        assertTrue(full > 10_000);
        var first = rig.plan(1, 10_000);
        rig.commit(rig.admit(first, 0));
        assertEquals(full, first.spent().value() + rig.plan(1, 140_000).spent().value());
    }

    @Test
    void degradedEmitterLimitsAbsorptionAndADeadOrUnpoweredEmitterCannotSpendStoredCharge() {
        Rig rig = new Rig(25, PLATE, DamageConfig.defaults(DamageTier.S));
        Field field = new Field(rig, 5);
        assertEquals((long) (field.charge() / 2) * 1_000, rig.plan(1, 150_000).spent().value());
        field.watts = 0;
        field.step();
        assertTrue(field.charge() > 0);
        assertEquals(0, rig.plan(1, 150_000).spent().value());
        field.watts = 1_000_000;
        field.step();
        var hit = rig.admit(rig.plan(1, 2_000), 0);
        rig.registry.remove(new ComponentKey(400), rig.ship, new ComponentRevision(1),
                ComponentCause.FIXTURE, rig.world.tick()).orElseThrow();
        assertTrue(rig.engine.preflightContact(hit).isPresent());
        assertTrue(rig.engine.commitContact(DamageOrigin.SERVER, hit).fault().isPresent());
        assertTrue(field.fields.drainEvents().isEmpty());
        assertEquals(0, rig.plan(1, 150_000).spent().value());
    }

    /** Real shell scan, field power, spread and section storage on the fixture hull. */
    private static final class Field implements HullFieldSystem.PowerPort, HullFieldSystem.ShieldPort {
        final Rig rig;
        final ExteriorShellService shells;
        final HullFieldSystem fields;
        final dev.voidcraft.model.shield.ShieldRegion section;
        int watts = 1_000_000;

        Field(Rig rig, int health) {
            this.rig = rig;
            rig.world.sectionReads(true);
            var emitter = new ComponentRecord(new ComponentKey(400), rig.ship, HullFieldTypes.EMITTER,
                    ComponentOrigin.EXPLICIT, new ComponentPlacement(rig.cells.get(rig.cells.size() - 1), UP),
                    new ComponentHealth(health, 10), health < 10 ? ComponentOperatingState.DEGRADED
                            : ComponentOperatingState.OPERATIONAL, new ComponentRevision(1),
                    Optional.empty(), rig.world.tick(), ComponentCause.FIXTURE);
            rig.registry.restoreShip(rig.ship, List.of(emitter)).orElseThrow();
            shells = new ExteriorShellService(rig.world.directory(), rig.world.blocks());
            fields = new HullFieldSystem(new HullFieldSystem.Ports(rig.world.directory(), rig.world.blocks(),
                    rig.registry, shells, this, ship -> 1.0, this, ship -> 0, ship -> List.of()));
            rig.engine.useHullFields(fields);
            assertTrue(fields.setPolarization(rig.handle, true, rig.world.tick()).applied());
            for (int i = 0; i < 140; i++) {
                step();
            }
            section = shells.shell(rig.ship).orElseThrow().sectionOf(ORIGIN);
            assertTrue(charge() >= 4);
            fields.drainEvents();
            fields.drainDirty();
            rig.planner = rig.engine.contactPlanner().orElseThrow();
        }

        void step() {
            rig.world.advanceTick();
            var now = rig.world.tick();
            shells.demand(rig.ship, now);
            shells.tick(now);
            fields.declareDemand(rig.handle, now);
            fields.step(rig.handle, now);
            rig.engine.beginTick(now);
        }

        double charge() {
            return fields.snapshot(rig.ship).orElseThrow().charges().get(section);
        }

        @Override public void reserve(ShipHandle ship, ComponentKey component, int demand) { }
        @Override public java.util.OptionalDouble served(ShipKey ship, ComponentKey component) {
            return java.util.OptionalDouble.of(watts);
        }
        @Override public boolean raised(ShipKey ship) { return false; }
        @Override public void lower(ShipHandle ship) { }
        @Override public void raise(ShipHandle ship) { }
    }

    static final class Rig implements ContactCrushView {
        final FakeShipWorld world = new FakeShipWorld();
        final ShipKey ship;
        final ShipHandle handle;
        final DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        final ComponentRegistry registry;
        final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        final BoundedInvalidationQueue invalidations = new BoundedInvalidationQueue(8);
        final DamageEngine engine;
        final ShieldSystem shields;
        ContactCrushPlanner planner;
        final List<BlockCell> cells;
        final List<BlockCell> reads = new ArrayList<>();
        final ShipAlertSystem alerts = new ShipAlertSystem();
        final AtomicInteger publications = new AtomicInteger();
        Revision revision = new Revision(1, 1);
        ProtectionVerdict permission = ProtectionVerdict.ALLOW;

        Rig(int count, BlockTypeId type, DamageConfig config) {
            cells = IntStream.rangeClosed(-15, 15).boxed()
                    .flatMap(x -> IntStream.rangeClosed(-15, 15).mapToObj(z -> new BlockCell(x, 0, z)))
                    .sorted(Comparator.comparingInt(cell -> cell.x() * cell.x() + cell.z() * cell.z()))
                    .limit(count).toList();
            var blocks = new java.util.LinkedHashMap<BlockCell, BlockTypeId>();
            cells.forEach(cell -> blocks.put(cell, type));
            ship = world.addShip(FRAME, MASS, blocks);
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            HullFieldTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            var topology = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            var allocation = new PowerAllocationSystem(registry, topology);
            shields = new ShieldSystem(registry, Optional.empty(), Optional.of(world.blocks()));
            var power = new ShieldPowerSystem(registry, shields, allocation, topology, ShieldTuning.defaults(),
                    ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
            var materials = ProductionMaterialCatalog.create();
            var protection = new ProtectionPolicy() {
                @Override
                public ProtectionVerdict evaluate(dev.voidcraft.model.damage.DamageHit hit) {
                    return ProtectionVerdict.ALLOW;
                }

                @Override
                public ProtectionVerdict evaluateContact(ShipHandle target, DamageProvenance provenance) {
                    assertEquals(handle, target);
                    assertTrue(provenance.contact().isPresent());
                    return permission;
                }
            };
            engine = new DamageEngine(world.directory(), world.state(), world.blocks(), registry, shields, power,
                    materials, config, protection, state, invalidations, Optional.of(journal));
            var mechanical = new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog());
            engine.useContactView(this, mechanical);
            planner = new ContactCrushPlanner(this, new MechanicalCellDamage(mechanical, materials, state));
            engine.addCommitObserver((plan, tick) -> publications.incrementAndGet());
            engine.addCommitObserver(new ShipAlertFeed(alerts, key -> Optional.empty(), id -> Optional.empty()));
            world.lifecycle().addLifecycleListener(shields);
            world.lifecycle().addLifecycleListener(power);
            world.lifecycle().addLifecycleListener(engine);
            world.suspend(ship);
            world.reload(ship);
            handle = world.handleOf(ship);
            // The fixture's handle is rebound after the same lifecycle fence production uses.
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
        }

        ComponentRecord component(long id, BlockCell cell, long version) {
            return new ComponentRecord(new ComponentKey(id), ship, PowerTypes.CONSUMER, ComponentOrigin.EXPLICIT,
                    new ComponentPlacement(cell, UP), new ComponentHealth(5, 5), ComponentOperatingState.OPERATIONAL,
                    new ComponentRevision(version),
                    Optional.of(new PowerLinkExtension(PowerTypes.CONSUMER, 4, 8, true)),
                    world.tick(), ComponentCause.FIXTURE);
        }

        @Override
        public ShipResult<Revision> revision(ShipHandle target) {
            return ShipResult.of(revision);
        }

        @Override
        public ShipResult<Cell> sample(ShipHandle target, Revision expected, BlockCell cell, TickStamp tick) {
            reads.add(cell);
            // The unknown-target fixture previews against the same test geometry. The engine's directory
            // must refuse its target before going anywhere near this view.
            return world.blocks().sample(world.handleOf(ship), cell).map(block -> {
                Sample material = block.solid() ? new Sample(block.type(), true, 2, 6) : Sample.EMPTY;
                var occupants = registry.inRegion(ship, BlockRegion.of(cell)).orElseThrow().stream()
                        .map(item -> new DamageOccupant(item.key(), cell, item.health())).toList();
                return new Cell(block.solid() ? SurfaceCellState.EXTERIOR : SurfaceCellState.EMPTY,
                        material, false, occupants);
            });
        }

        ContactDamagePlan plan(int count, long work) {
            return plan(world.handleOf(ship), count, work);
        }

        ContactDamagePlan plan(ShipHandle target, int count, long work) {
            var entry = new ModelPoint(.5, 0, .5);
            var terrain = ORIGIN.offset(0, 63, 0);
            var velocity = new WorldVector(0, -30, 0);
            var before = sample(target, velocity, 1);
            var after = sample(target, velocity, 2);
            var body = new CollisionWitness.Body(before, before, after, FRAME, ORIGIN, entry, UP, velocity,
                    Optional.empty());
            var witness = new CollisionWitness(FRAME.dimension(), body, new CollisionWitness.Terrain(terrain, 1),
                    FRAME.toWorld(entry), GROUND_NORMAL, .5, 30, Optional.empty(),
                    CollisionWitness.Confidence.MEASURED, new CollisionWitness.Engine("fake", "test"),
                    CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0);
            var id = new EpisodeId(FRAME.dimension(), target.ship(), Optional.empty(), 1, 1, 2, ORIGIN);
            var mark = new EpisodeRecord.Mark(1, 2);
            var marker = new EpisodeRecord.Patch(ORIGIN, entry, terrain, Optional.empty(), witness.point(),
                    GROUND_NORMAL);
            var impact = new EpisodeRecord.Entry(EpisodeRecord.EntryType.IMPACT, 1, mark, work, 0,
                    ContactTrace.Basis.IDEAL_ONLY, 1);
            var ledger = WorkLedger.EMPTY.admit(work, Long.MAX_VALUE).orElseThrow();
            var episode = new EpisodeRecord(id, target, Optional.empty(), EpisodeState.VALIDATED,
                    EpisodeState.VALIDATED, List.of(marker), mark, mark, mark, 0, false, false, 1, 0,
                    List.of(impact), List.of(), 1, ledger, 1, List.of(), 1, 1, -1);
            var columns = cells.subList(0, count).stream().map(cell ->
                    new ContactPatch.Column(cell, FRAME.toWorld(new ModelPoint(cell.x() + .5, 0, cell.z() + .5)),
                            1, 1, .5)).toList();
            var caps = new CollisionCaps(CollisionCaps.JOULES_CEILING, 640, 8, 64, 100);
            var patch = ContactPatch.capture(episode, 0, target, witness, 20_000_000, columns, caps);
            var cursor = planner.start(episode, patch, revision, new Joules(work), Joules.ZERO);
            return planner.plan(episode, cursor, new ContactCrushPlanner.Limits(1024, 640), world.tick());
        }

        private CollisionWitness.Sample sample(ShipHandle target, WorldVector velocity, long callback) {
            return new CollisionWitness.Sample(new ShipKinematics(target, FRAME, MASS, INERTIA, velocity,
                    WorldVector.ZERO, world.tick(), callback), ActuatorGeneration.INITIAL, 1, callback, callback);
        }

        ContactDamageRequest request(ContactDamagePlan plan, int eu) {
            return new ContactDamageRequest(plan, engine.boundFrameVersion(world.handleOf(ship)).orElseThrow(), eu,
                    ContactDamageRequest.Layer.NOT_CONSULTED, ContactDamageRequest.Layer.NOT_CONSULTED);
        }

        DamagePlan admit(ContactDamagePlan plan, int eu) {
            return engine.admitContact(DamageOrigin.SERVER, request(plan, eu)).orElseThrow();
        }

        void commit(DamagePlan plan) {
            engine.commitContact(DamageOrigin.SERVER, plan).orElseThrow();
        }

        void submitBlast(int radius, int energy) {
            var target = world.handleOf(ship);
            var impact = FRAME.toWorld(ORIGIN.centreInModel());
            var request = new DamageRequest(target, engine.boundFrameVersion(target).orElseThrow(), impact, impact,
                    Optional.empty(), energy, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.BLAST,
                    DamageIngress.LEGACY_EXTERNAL, radius, 0, "test:blast", 1);
            engine.submit(DamageOrigin.SERVER, request).orElseThrow();
        }
    }
}
