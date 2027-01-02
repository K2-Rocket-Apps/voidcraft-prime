package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageStage;
import dev.voidcraft.model.damage.DamageStageStatus;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldBoundary;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.ArrayList;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.space.DimensionKey;
import java.util.UUID;
import java.util.Optional;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.lang.management.ManagementFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Production composition against the real Ship API fake, including real block/component writes. */
class DamageEngineIntegrationTest {

    private static final BlockCell TARGET = new BlockCell(0, 8, 0);

    @Test
    void authoredReplacementsAndPhysicalRepairResetOnlyTheActualCell() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        var world = fixture.world();
        var ship = fixture.ship();
        var state = fixture.engine().state();
        var plate = new BlockTypeId("voidcraft", "hull_plate");
        var slag = new BlockTypeId("voidcraft", "slag");
        BlockCell neighbor = TARGET.offset(0, 0, 1);
        world.onBlockReplacement(state::replaced);
        world.authorBlockChange(ship, new BlockMutation.SetBlock(TARGET, plate));
        world.authorBlockChange(ship, new BlockMutation.SetBlock(neighbor, plate));
        var partial = new BlockIntegrityChange(TARGET, plate, 12, 12, 6);
        state.applyIntegrity(ship, List.of(partial, new BlockIntegrityChange(neighbor, plate, 12, 12, 5)));

        world.placeOriented(ship, TARGET, plate, BlockFacing.NORTH);
        assertEquals(6, state.remainingIntegrity(ship, TARGET, plate, 12));
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(TARGET));
        world.authorBlockChange(ship, new BlockMutation.SetBlock(TARGET, plate));
        assertEquals(12, state.remainingIntegrity(ship, TARGET, plate, 12));

        state.applyIntegrity(ship, List.of(partial));
        var temporary = new BlockMutationPlan(fixture.handle(), new PlanId(648),
                List.of(new BlockMutation.SetBlock(TARGET, slag)));
        assertTrue(world.blocks().commitWithoutStructureNotification(temporary).isAvailable());
        assertEquals(6, state.remainingIntegrity(ship, TARGET, plate, 12));
        var repair = new BlockMutationPlan(fixture.handle(), new PlanId(649),
                List.of(new BlockMutation.SetBlock(TARGET, plate)));
        assertTrue(world.blocks().commit(repair).isAvailable());
        assertEquals(12, state.remainingIntegrity(ship, TARGET, plate, 12));
        assertEquals(5, state.remainingIntegrity(ship, neighbor, plate, 12));
    }
    private static final int BENCHMARK_WARMUP = 50;
    private static final int BENCHMARK_MEASURED = 500;

    private enum PrimarySource {
        BEAM(DamageKind.RAY, 0, "beam:phaser"),
        TORPEDO(DamageKind.BLAST, 1, "torpedo:guided"),
        PROJECTILE(DamageKind.BLAST, 1, "projectile:kinetic"),
        EXPLOSION(DamageKind.BLAST, 1, "vanilla:tnt");

        private final DamageKind kind;
        private final int radius;
        private final String causeRef;

        PrimarySource(DamageKind kind, int radius, String causeRef) {
            this.kind = kind;
            this.radius = radius;
            this.causeRef = causeRef;
        }

        DamageKind kind() {
            return kind;
        }

        int radius() {
            return radius;
        }

        String causeRef() {
            return causeRef;
        }
    }

    @Test
    void externalTntDrainsTheShieldWithoutDamagingHullWhileItsFaceHolds() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
        double chargeBefore = fixture.regionCharge(ShieldRegion.DORSAL);

        fixture.submitPrimary(
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                1,
                DamageKind.BLAST,
                1,
                "vanilla:tnt",
                1L).orElseThrow();
        fixture.resolveAndCommit();

        assertTrue(fixture.sampleTarget().solid(),
                "a vanilla TNT blast outside the active field must not mutate the protected hull");
        assertTrue(fixture.regionCharge(ShieldRegion.DORSAL) < chargeBefore,
                "the crossed face, not a weapon-specific modifier, absorbs TNT energy");
    }

    @Test
    void repeatedExternalExplosionsCollapseTheirFaceBeforeLaterBlastEnergyReachesHull() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
        WorldPoint origin = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        fixture.submitPrimary(
                origin,
                ShieldTuning.defaults().perEmitterCapacityWattTicks(),
                DamageKind.BLAST,
                1,
                "vanilla:tnt",
                1L).orElseThrow();
        fixture.resolveAndCommit();
        assertTrue(fixture.sampleTarget().solid(),
                "the last charge unit is still absorbed instead of leaking through a holding face");
        assertEquals(0.0, fixture.regionCharge(ShieldRegion.DORSAL), 1.0e-9);
        assertFalse(fixture.shields().snapshot(fixture.ship()).orElseThrow()
                .region(ShieldRegion.DORSAL).collapsed());

        fixture.nextTick();
        fixture.submitPrimary(origin, 1, DamageKind.BLAST, 1, "vanilla:tnt", 2L).orElseThrow();
        fixture.resolveAndCommit();
        assertTrue(fixture.shields().snapshot(fixture.ship()).orElseThrow()
                .region(ShieldRegion.DORSAL).collapsed(),
                "the next exterior blast must collapse the exhausted face");
        assertTrue(fixture.sampleTarget().solid(),
                "the collapse trigger itself was deliberately too weak to destroy the hull");

        fixture.nextTick();
        fixture.submitPrimary(origin, 20, DamageKind.BLAST, 1, "vanilla:tnt", 3L).orElseThrow();
        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid(),
                "only blast energy after the relevant face collapses may damage the hull");
    }

    @Test
    void tntOriginatingInsideTheEnvelopeDamagesHullWithoutConsumingShieldCharge() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
        double chargeBefore = fixture.totalShieldCharge();
        WorldPoint interior = fixture.impactPoint();

        fixture.submitPrimary(interior, 20, DamageKind.BLAST, 1, "vanilla:tnt", 1L).orElseThrow();
        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid());
        assertEquals(chargeBefore, fixture.totalShieldCharge(), 1.0e-9,
                "an internal blast is classified centrally as bypassing the field");
    }

    @Test
    void publicCallersCannotDeclareAnOutsideBlastToBeAnInternalSecondary() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
        double chargeBefore = fixture.totalShieldCharge();
        DamageRequest spoofed = new DamageRequest(
                fixture.handle(),
                fixture.engine().boundFrameVersion(fixture.handle()).orElseThrow(),
                fixture.impactPoint(),
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                Optional.empty(),
                20,
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                DamageKind.SECONDARY_BLAST,
                DamageIngress.INTERNAL_SECONDARY,
                1,
                0,
                "test:spoofed-internal",
                1L);

        assertEquals(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN,
                fixture.engine().submit(DamageOrigin.SERVER, spoofed).fault().orElseThrow().code());
        assertTrue(fixture.sampleTarget().solid());
        assertEquals(chargeBefore, fixture.totalShieldCharge(), 1.0e-9);
    }

    @Test
    void deferredPrimaryRetainsItsWorldSourceWhenTheTargetReorients() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        double capacity = ShieldTuning.defaults().perEmitterCapacityWattTicks();
        fixture.raiseShield(ShieldRegion.PORT, capacity);
        fixture.raiseShield(ShieldRegion.FORWARD, capacity);
        WorldPoint originalWorldSource = fixture.exteriorOrigin(ShieldRegion.PORT);

        fixture.submitPrimary(originalWorldSource, 1, DamageKind.RAY, 0, "test:fixed-source", 1L)
                .orElseThrow();
        var frame = fixture.world().frameOf(fixture.ship());
        fixture.world().reposition(
                fixture.ship(),
                frame.worldAnchor(),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI));
        fixture.nextTick();
        assertEquals(ShieldRegion.FORWARD, ShieldBoundary.externalCrossing(
                        fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry(),
                        fixture.world().frameOf(fixture.ship()), originalWorldSource, fixture.impactPoint())
                .orElseThrow().orElseThrow().region(),
                "the reoriented target sees the retained world source through its FORWARD face");
        fixture.resolveAndCommit();

        assertEquals(capacity, fixture.regionCharge(ShieldRegion.PORT), 1.0e-9,
                "the original source must not rotate with its target into the old PORT face");
        assertTrue(fixture.regionCharge(ShieldRegion.FORWARD) < capacity,
                "the same world-space source enters the target's new FORWARD face");
    }

    @Test
    void beamTorpedoProjectileAndExplosionUseTheSamePrimaryShieldBoundary() {
        for (PrimarySource source : PrimarySource.values()) {
            Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
            fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
            double chargeBefore = fixture.regionCharge(ShieldRegion.DORSAL);

            fixture.submitPrimary(
                    fixture.exteriorOrigin(ShieldRegion.DORSAL),
                    1,
                    source.kind(),
                    source.radius(),
                    source.causeRef(),
                    1L).orElseThrow();
            fixture.resolveAndCommit();

            assertTrue(fixture.sampleTarget().solid(), source + " must be absorbed before hull mutation");
            assertTrue(fixture.regionCharge(ShieldRegion.DORSAL) < chargeBefore,
                    source + " must use the shared field boundary");
        }
    }

    @Test
    void externalExplosionPresentationAnchorsAtItsFieldEntryRatherThanTheHullCell() {
        java.util.List<ShieldImpactEvent> impacts = new java.util.ArrayList<>();
        ShieldFailureEffectHook hook = new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
                // The assertion concerns a holding field, so failure is intentionally irrelevant.
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL, 32, Optional.of(hook));
        fixture.raiseDorsalShield(ShieldTuning.defaults().perEmitterCapacityWattTicks());
        WorldPoint origin = fixture.exteriorOrigin(ShieldRegion.DORSAL);

        fixture.submitPrimary(origin, 1, DamageKind.BLAST, 1, "vanilla:tnt", 1L).orElseThrow();
        fixture.resolveAndCommit();

        var geometry = fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry();
        ModelPoint entry = ShieldBoundary.externalCrossing(
                geometry, fixture.world().frameOf(fixture.ship()), origin, fixture.impactPoint())
                .orElseThrow().orElseThrow().localImpact();
        ShieldSurfaceAnchor expected = ShieldImpactSurface.anchor(
                geometry,
                ShieldRegion.DORSAL,
                entry,
                fixture.shieldPower().feedbackTuning());
        assertEquals(1, impacts.size());
        assertEquals(expected, impacts.get(0).anchor(),
                "the TNT ripple belongs at the exterior face the blast crossed");
    }

    @Test
    void aTorpedoThroughAFaceWithNoEmitterReachesTheHullAndBreaksNoShield() {
        java.util.List<ShieldImpactEvent> impacts = new java.util.ArrayList<>();
        ShieldFailureEffectHook hook = new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL, 32, Optional.of(hook));
        double capacity = ShieldTuning.defaults().perEmitterCapacityWattTicks();
        fixture.raiseDorsalShield(capacity);
        // A new bank gives every face 1.0 of charge; in the game the first power tick leaks it from a face with no
        // emitter, which is the state the film shows (charge 0). This fixture ticks no power, so set it.
        var fresh = fixture.shields().snapshot(fixture.ship()).orElseThrow();
        var starboard = fresh.region(ShieldRegion.STARBOARD);
        assertTrue(starboard.emitters().isEmpty());
        fixture.shields().replaceRegion(fixture.ship(), fresh.revision(), new ShieldRegionState(
                ShieldRegion.STARBOARD, starboard.capacity(), 0.0, true, false, starboard.frequency(),
                starboard.emitters())).orElseThrow();

        fixture.submitPrimary(fixture.exteriorOrigin(ShieldRegion.STARBOARD), 20, DamageKind.BLAST, 1,
                "test:torpedo", 1L).orElseThrow();
        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid(), "the torpedo goes off at the hull");
        assertEquals(1, impacts.size());
        assertEquals(ShieldRegion.STARBOARD, impacts.get(0).region());
        assertEquals(dev.voidcraft.model.shield.ShieldImpactSeverity.NONE, impacts.get(0).severity(),
                "no shield event to the eye or the ear");
        assertFalse(impacts.get(0).collapsed());
        assertEquals(0, impacts.get(0).absorbedEnergy());
        var bank = fixture.shields().snapshot(fixture.ship()).orElseThrow();
        assertFalse(bank.region(ShieldRegion.STARBOARD).collapsed());
        assertEquals(0, bank.region(ShieldRegion.STARBOARD).recoveryTicksRemaining());
        assertEquals(capacity, bank.region(ShieldRegion.DORSAL).charge(), 1.0e-9, "the Dorsal shield is untouched");
    }

    @Test
    void durableRequestPresentsItsServerResolvedAttackerToProtection() {
        DamageProvenance attacker = DamageProvenance.station(
                new ActorKey(91L), new ShipKey(42L), new SessionKey(3L, 1L));
        AtomicReference<DamageProvenance> evaluated = new AtomicReference<>();
        Fixture fixture = fixture(hit -> {
            evaluated.set(hit.provenance().orElse(null));
            return hit.provenance().isPresent()
                    ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("ATTACKER_UNKNOWN");
        });
        DamageRequest request = withAttacker(fixture.request(20, DamageKind.RAY, 0, 1L), attacker);

        fixture.engine().submit(DamageOrigin.SERVER, request).orElseThrow();
        fixture.resolveAndCommit();

        assertEquals(attacker, evaluated.get());
        assertFalse(fixture.sampleTarget().solid());
    }

    @Test
    void clientNominatedAttackerCannotEnterTheServerDamageQueue() {
        AtomicBoolean evaluated = new AtomicBoolean();
        Fixture fixture = fixture(hit -> {
            evaluated.set(true);
            return ProtectionVerdict.ALLOW;
        });
        DamageRequest spoofed = withAttacker(fixture.request(20, DamageKind.RAY, 0, 1L),
                DamageProvenance.automation(new ActorKey(91L), new ShipKey(42L)));

        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN,
                fixture.engine().submit(DamageOrigin.CLIENT, spoofed)
                        .fault().orElseThrow().code());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        assertFalse(evaluated.get());
        assertTrue(fixture.sampleTarget().solid());
    }

    @Test
    void claimRevokedBetweenResolveAndCommitRefusesWithoutShieldOrHullPublication() {
        ActorKey attacker = new ActorKey(91L);
        AtomicReference<ActorKey> entitled = new AtomicReference<>(attacker);
        Fixture fixture = fixture(hit -> hit.provenance().isPresent()
                && entitled.get().equals(hit.provenance().orElseThrow().actor())
                ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("CLAIM_DENIED"));
        double chargeBefore = fixture.totalShieldCharge();
        int journalBefore = fixture.journal().details(fixture.ship()).size();
        DamageRequest request = withAttacker(fixture.request(20, DamageKind.RAY, 0, 1L),
                DamageProvenance.automation(attacker, new ShipKey(42L)));

        fixture.engine().submit(DamageOrigin.SERVER, request).orElseThrow();
        fixture.engine().resolveQueued();
        entitled.set(new ActorKey(92L));
        fixture.engine().commitResolved();

        assertTrue(fixture.sampleTarget().solid());
        assertEquals(chargeBefore, fixture.totalShieldCharge());
        assertEquals(journalBefore, fixture.journal().details(fixture.ship()).size());
        assertTrue(fixture.engine().traces(fixture.ship()).stream().anyMatch(trace ->
                trace.terminalFault().orElse(null) == DamageFaultCode.PROTECTED
                && trace.stages().stream().anyMatch(stage ->
                        stage.detail().contains("reason=CLAIM_CHANGED"))));
    }

    @Test
    void providerRemovedBetweenResolveAndCommitIsReportedAsChangedClaimState() {
        ActorKey attacker = new ActorKey(91L);
        AtomicReference<ProtectionVerdict> verdict = new AtomicReference<>(ProtectionVerdict.ALLOW);
        Fixture fixture = fixture(hit -> verdict.get());
        DamageRequest request = withAttacker(fixture.request(20, DamageKind.RAY, 0, 1L),
                DamageProvenance.automation(attacker, new ShipKey(42L)));

        fixture.engine().submit(DamageOrigin.SERVER, request).orElseThrow();
        fixture.engine().resolveQueued();
        verdict.set(ProtectionVerdict.deny("PROTECTION_UNCONFIGURED"));
        fixture.engine().commitResolved();

        assertTrue(fixture.sampleTarget().solid());
        assertTrue(fixture.engine().traces(fixture.ship()).stream().anyMatch(trace ->
                trace.terminalFault().orElse(null) == DamageFaultCode.PROTECTED
                && trace.stages().stream().anyMatch(stage ->
                        stage.detail().contains("reason=CLAIM_CHANGED"))));
    }

    /**
     * ADR-0108 Amendment 2 (the owner's rule, 2026-12-31): a torpedo that collapses the face it struck sends what is
     * left to the hull where its path meets it, as one blast with only that energy. The round comes straight down onto
     * {@link #MIDDLE} and meets the dorsal bubble well above the plate, out of reach of its radius-1 blast there.
     */
    @Test
    void aTorpedoThatCollapsesTheFaceSendsWhatIsLeftToTheHullWhereItsPathMeetsIt() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(500);
        WorldPoint[] path = dorsalPathOnto(fixture);
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, path, 2_000, 1L)
                .withCarryCentre(middlePoint(fixture))).orElseThrow();
        fixture.resolveAndCommit();

        assertTrue(fixture.shields().snapshot(fixture.ship()).orElseThrow().region(ShieldRegion.DORSAL).collapsed(),
                "the torpedo broke the face");
        assertFalse(sampleMiddle(fixture), "and what was left went off at the hull, where its path met it");
        dev.voidcraft.model.damage.EnergyAccount energy = fixture.engine().pipeline(fixture.ship()).orElseThrow()
                .lastCommit().orElseThrow().plan().energy();
        assertEquals(2_000, energy.incoming());
        assertEquals(500, energy.shieldAbsorbed(), "the face took what it held");
        assertEquals(1_500, energy.residual(), "and only the rest reached the hull: " + energy);
        assertEquals(energy.incoming(), energy.shieldAbsorbed() + energy.fieldAbsorbed() + energy.residual());
        assertEquals(1, fixture.engine().traces(fixture.ship()).size(), "one round, one hit");
    }

    /**
     * The engine itself says which outcome carried and where to (torpedowire): the presentation that shows a round
     * going through the face reads this, and decides nothing of its own.
     */
    @Test
    void theOutcomeNamesTheHullCellOnlyWhenTheRoundWasCarried() {
        Fixture collapsing = fixture(ProtectionPolicy.ALLOW_ALL);
        collapsing.raiseDorsalShield(500);
        List<DamageOutcomeObserver.DamageOutcome> carried = new ArrayList<>();
        collapsing.engine().addOutcomeObserver(carried::add);
        collapsing.engine().submit(DamageOrigin.SERVER, torpedo(collapsing, dorsalPathOnto(collapsing), 2_000, 1L)
                .withCarryCentre(middlePoint(collapsing))).orElseThrow();
        collapsing.resolveAndCommit();

        Fixture holding = fixture(ProtectionPolicy.ALLOW_ALL);
        holding.raiseDorsalShield(10_000);
        List<DamageOutcomeObserver.DamageOutcome> held = new ArrayList<>();
        holding.engine().addOutcomeObserver(held::add);
        holding.engine().submit(DamageOrigin.SERVER, torpedo(holding, dorsalPathOnto(holding), 2_000, 1L)
                .withCarryCentre(middlePoint(holding))).orElseThrow();
        holding.resolveAndCommit();

        Fixture bare = fixture(ProtectionPolicy.ALLOW_ALL);
        bare.raiseDorsalShield(500);
        List<DamageOutcomeObserver.DamageOutcome> skin = new ArrayList<>();
        bare.engine().addOutcomeObserver(skin::add);
        bare.engine().submit(DamageOrigin.SERVER, torpedo(bare, dorsalPathOnto(bare), 2_000, 1L)).orElseThrow();
        bare.resolveAndCommit();

        assertEquals(1, carried.size());
        assertTrue(carried.get(0).committed());
        assertEquals(Optional.of(centre(MIDDLE)), carried.get(0).carriedTo(), "the collapse carried to MIDDLE");
        assertEquals(1, held.size());
        assertEquals(Optional.empty(), held.get(0).carriedTo(), "a face that holds carries nothing");
        assertEquals(1, skin.size());
        assertEquals(Optional.empty(), skin.get(0).carriedTo(), "no hull point behind the skin carries nothing");
    }

    /**
     * A torpedo that collapses the face carries what is left to the hull (ADR-0108 Amendment 2), and a PS-01 field
     * worn on that deck is a radial contact of that blast like any other (ADR-0195): sampled round the blast's own
     * centre, the hull cell, and paid only out of what got past the ship's face, never out of the round's full energy.
     * The wearer's field takes its whole-EU capacity once, debited and published once, after the hull commit. A face
     * that holds, or a collapse with no hull point behind the skin, leaves the blast at the skin, off her hull, and
     * the same wearer is not reached.
     */
    @Test
    void aCarriedTorpedoMeetsAPersonalFieldOnTheDeckOnlyWithWhatGotPastTheFace() {
        Fixture carried = fixture(ProtectionPolicy.ALLOW_ALL);
        carried.raiseDorsalShield(500);
        FieldPort wearer = new FieldPort();
        carried.engine().useEntities(wearer);
        List<DamageOutcomeObserver.DamageOutcome> outcomes = new ArrayList<>();
        carried.engine().addOutcomeObserver(outcomes::add);
        carried.engine().submit(DamageOrigin.SERVER, torpedo(carried, dorsalPathOnto(carried), 2_000, 1L)
                .withCarryCentre(middlePoint(carried))).orElseThrow();
        carried.resolveAndCommit();

        assertEquals(List.of(middlePoint(carried)), wearer.splashCentres, "the field is sought round the hull cell");
        assertEquals(16, wearer.spent, "the field took its capacity, once");
        assertEquals(1, wearer.published);
        assertEquals(0, wearer.rolledBack);
        dev.voidcraft.model.damage.EnergyAccount energy = carried.engine().pipeline(carried.ship()).orElseThrow()
                .lastCommit().orElseThrow().plan().energy();
        assertEquals(2_000, energy.incoming());
        assertEquals(500, energy.shieldAbsorbed(), "the ship's face took what it held");
        assertEquals(1_500, energy.residual(), "and the field was paid out of the rest: " + energy);
        assertEquals(16, energy.personnelAbsorbed(), "inside the residual, not beside it");
        assertFalse(sampleMiddle(carried), "what was left after the field still broke the plate");
        assertEquals(1, outcomes.size());
        assertEquals(Optional.of(centre(MIDDLE)), outcomes.get(0).carriedTo());
        assertEquals(0L, outcomes.get(0).nextSequence(), "a blast hands nothing on to a continued ray");

        Fixture holding = fixture(ProtectionPolicy.ALLOW_ALL);
        holding.raiseDorsalShield(10_000);
        FieldPort held = new FieldPort();
        holding.engine().useEntities(held);
        holding.engine().submit(DamageOrigin.SERVER, torpedo(holding, dorsalPathOnto(holding), 2_000, 1L)
                .withCarryCentre(middlePoint(holding))).orElseThrow();
        holding.resolveAndCommit();
        assertEquals(0, held.spent, "a face that holds keeps the round off the wearer");
        assertEquals(0, held.published);

        Fixture bare = fixture(ProtectionPolicy.ALLOW_ALL);
        bare.raiseDorsalShield(500);
        FieldPort skin = new FieldPort();
        bare.engine().useEntities(skin);
        bare.engine().submit(DamageOrigin.SERVER, torpedo(bare, dorsalPathOnto(bare), 2_000, 1L)).orElseThrow();
        bare.resolveAndCommit();
        assertEquals(0, skin.spent, "a blast at the skin, off her hull, does not reach the wearer on her deck");
        assertEquals(0, skin.published);
    }

    /** The same round without a hull point behind the face: what is left is spent at the skin, out of reach. */
    @Test
    void aCollapsingTorpedoWithNoHullOnItsPathSpendsWhatIsLeftAtTheSkin() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(500);
        WorldPoint[] path = dorsalPathOnto(fixture);
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, path, 2_000, 1L)).orElseThrow();
        fixture.resolveAndCommit();

        assertTrue(fixture.shields().snapshot(fixture.ship()).orElseThrow().region(ShieldRegion.DORSAL).collapsed());
        assertTrue(sampleMiddle(fixture), "a blast at the skin does not reach the plate");
    }

    /** A face that holds stops the round as before, whatever hull lies behind it. */
    @Test
    void aFaceThatHoldsStillStopsATorpedoThatCarriesAHullPoint() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(10_000);
        WorldPoint[] path = dorsalPathOnto(fixture);
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, path, 2_000, 1L)
                .withCarryCentre(middlePoint(fixture))).orElseThrow();
        fixture.resolveAndCommit();

        assertFalse(fixture.shields().snapshot(fixture.ship()).orElseThrow().region(ShieldRegion.DORSAL).collapsed());
        assertEquals(8_000.0, fixture.regionCharge(ShieldRegion.DORSAL), 1.0e-9, "the face took the whole round");
        assertTrue(sampleMiddle(fixture), "and nothing reached the hull");
    }

    /**
     * The owner's rule is for a round that breaks the face. A frequency-matched round that slips part of its energy
     * past a face that stays up is not carried: what slipped past still goes off at the skin, as before the rule
     * (left for the owner to choose; ADR-0108 Amendment 2).
     */
    @Test
    void aFrequencyMatchedTorpedoThatLeavesTheFaceUpIsNotCarried() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(10_000);
        double radiated = fixture.shields().snapshot(fixture.ship()).orElseThrow()
                .region(ShieldRegion.DORSAL).frequency();
        int matched = (int) Math.max(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                Math.min(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ, Math.round(radiated * 10.0)));
        WorldPoint[] path = dorsalPathOnto(fixture);
        DamageRequest round = torpedo(fixture, path, 2_000, 1L);
        round = new DamageRequest(round.ship(), round.frameVersion(), round.impact(), round.origin(),
                round.incoming(), round.energy(), matched, round.kind(), round.ingress(),
                round.blastRadiusCells(), round.maxTravelCells(), round.causeRef(), round.sequence(),
                round.provenance()).withCarryCentre(middlePoint(fixture));
        fixture.engine().submit(DamageOrigin.SERVER, round).orElseThrow();
        fixture.resolveAndCommit();

        dev.voidcraft.model.damage.EnergyAccount energy = fixture.engine().pipeline(fixture.ship()).orElseThrow()
                .lastCommit().orElseThrow().plan().energy();
        assertTrue(energy.bypassed() > 0, "the matched round slipped part of itself past the face: " + energy);
        assertTrue(energy.residual() > 0, "so something was left over: " + energy);
        assertFalse(fixture.shields().snapshot(fixture.ship()).orElseThrow().region(ShieldRegion.DORSAL).collapsed(),
                "and the face stayed up");
        assertTrue(sampleMiddle(fixture), "so what was left went off at the skin, out of reach of the plate");
    }

    /**
     * The hull point is hers: a ship that moves between the round's detonation and a resolve on a later tick is
     * struck in the same cell of hers, not where the cell stood in the world.
     */
    @Test
    void aShipThatMovesBeforeTheResolveIsStruckInTheSameCellOfHers() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(500);
        WorldPoint[] path = dorsalPathOnto(fixture);
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, path, 2_000, 1L)
                .withCarryCentre(middlePoint(fixture))).orElseThrow();
        WorldPoint anchor = fixture.world().frameOf(fixture.ship()).worldAnchor();
        fixture.world().reposition(fixture.ship(), new WorldPoint(anchor.x() + 3.0, anchor.y(), anchor.z()),
                dev.voidcraft.model.space.Rotation.IDENTITY);
        fixture.nextTick();
        fixture.resolveAndCommit();

        assertFalse(sampleMiddle(fixture), "the cell the round's path met is the one destroyed");
        BlockCell underTheOldPoint = new BlockCell(MIDDLE.x() - 3, MIDDLE.y(), MIDDLE.z());
        assertTrue(fixture.world().blocks().sample(fixture.handle(), underTheOldPoint).orElseThrow().solid(),
                "not the cell that stood under the old world point after she moved");
    }

    /**
     * TODAY'S BEHAVIOUR, PINNED FOR THE OWNER TO TURN ROUND (torpedoleft2 review item 2): in a salvo resolved in one
     * tick only the round that collapses the face carries. The next round finds the face already down, its
     * {@code collapsedThisImpact} is false, and what it has left goes off at the skin, out of reach of the plate,
     * even though it carries a hull point.
     *
     * <p>To turn it round, carry also when the face was already down at the resolve: in {@code
     * DamageEngine.resolveOne} make {@code collapsedHere} also true when {@code outcome().next().collapsed()} (about
     * two lines), then flip the last assertion here to {@code assertFalse} and rename this test.
     */
    @Test
    void aSecondRoundThroughAFaceTheFirstBrokeInTheSameTickIsNotCarriedYet() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.raiseDorsalShield(500);
        WorldPoint[] first = dorsalPathOnto(fixture, MIDDLE);
        WorldPoint[] second = dorsalPathOnto(fixture, SECOND);
        assertTrue(sampleCell(fixture, MIDDLE) && sampleCell(fixture, SECOND), "both cells are her plate to begin");
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, first, 2_000, 1L)
                .withCarryCentre(cellPoint(fixture, MIDDLE))).orElseThrow();
        fixture.engine().submit(DamageOrigin.SERVER, torpedo(fixture, second, 2_000, 2L)
                .withCarryCentre(cellPoint(fixture, SECOND))).orElseThrow();
        fixture.resolveAndCommit();

        assertEquals(2, fixture.engine().traces(fixture.ship()).size(), "both rounds resolved in the one tick");
        assertTrue(fixture.shields().snapshot(fixture.ship()).orElseThrow().region(ShieldRegion.DORSAL).collapsed(),
                "the first round broke the face");
        assertFalse(sampleMiddle(fixture), "the first round, which broke it, carried to the hull");
        assertTrue(sampleCell(fixture, SECOND),
                "the second found the face already down and was spent at the skin (today's rule; see above)");
    }

    /** A second plate cell well inside her edges, three cells from {@link #MIDDLE}, out of reach of its blast. */
    private static final BlockCell SECOND = new BlockCell(10, 8, 7);

    private static WorldPoint cellPoint(Fixture fixture, BlockCell cell) {
        return fixture.world().frameOf(fixture.ship()).toWorld(centre(cell));
    }

    private static boolean sampleCell(Fixture fixture, BlockCell cell) {
        return fixture.world().blocks().sample(fixture.handle(), cell).orElseThrow().solid();
    }

    /** A plate cell well inside her edges, where the dorsal bubble stands metres off the plate. */
    private static final BlockCell MIDDLE = new BlockCell(7, 8, 7);

    private static WorldPoint middlePoint(Fixture fixture) {
        return fixture.world().frameOf(fixture.ship()).toWorld(centre(MIDDLE));
    }

    private static boolean sampleMiddle(Fixture fixture) {
        return fixture.world().blocks().sample(fixture.handle(), MIDDLE).orElseThrow().solid();
    }

    /** A round coming straight down onto MIDDLE: its origin above the bubble and its strike half a metre inside. */
    private static WorldPoint[] dorsalPathOnto(Fixture fixture) {
        return dorsalPathOnto(fixture, MIDDLE);
    }

    /** A round coming straight down onto a plate cell, as {@link #dorsalPathOnto(Fixture)} does onto MIDDLE. */
    private static WorldPoint[] dorsalPathOnto(Fixture fixture, BlockCell target) {
        var geometry = fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry();
        ShieldBubbleShape bubble = ShieldBubbleShape.around(geometry);
        ModelPoint hull = centre(target);
        double[] span = bubble.segmentSpan(hull, new ModelPoint(hull.x(), hull.y() + 1_000.0, hull.z()))
                .orElseThrow();
        double skin = hull.y() + 1_000.0 * span[1];
        int strikeCell = (int) Math.floor(skin - 0.5);
        assertTrue(strikeCell - target.y() > 1,
                "the strike is in cell y = " + strikeCell + ", over the plate at y = " + target.y()
                        + ": a radius-1 blast there must not reach it");
        var frame = fixture.world().frameOf(fixture.ship());
        return new WorldPoint[] {
            frame.toWorld(new ModelPoint(hull.x(), skin + 3.0, hull.z())),
            frame.toWorld(new ModelPoint(hull.x(), skin - 0.5, hull.z()))};
    }

    private static DamageRequest torpedo(Fixture fixture, WorldPoint[] path, int energy, long sequence) {
        return new DamageRequest(
                fixture.handle(),
                fixture.engine().boundFrameVersion(fixture.handle()).orElseThrow(),
                path[1],
                path[0],
                Optional.empty(),
                energy,
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                DamageKind.BLAST,
                DamageIngress.PRIMARY,
                1,
                0,
                "projectile:" + sequence,
                sequence,
                Optional.empty());
    }

    private static DamageRequest withAttacker(DamageRequest request, DamageProvenance attacker) {
        return new DamageRequest(request.ship(), request.frameVersion(), request.impact(),
                request.origin(), request.incoming(), request.energy(), request.attackerFrequencyDeciGhz(),
                request.kind(), request.ingress(), request.blastRadiusCells(),
                request.maxTravelCells(), request.causeRef(), request.sequence(),
                Optional.of(attacker));
    }

    @Test
    void committedHitDrainsTheRealShieldAndMutatesBlockComponentAndExactTopology() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        ComponentKey component = fixture.registerTargetComponent();
        double chargeBefore = fixture.totalShieldCharge();

        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid(), "the Ship API cell must become air");
        var record = fixture.registry().get(component, fixture.ship()).orElseThrow();
        assertEquals(0, record.health().current());
        assertEquals(ComponentOperatingState.DESTROYED, record.operatingState());
        assertTrue(fixture.totalShieldCharge() < chargeBefore, "the live shield bank must drain");
        var invalidation = fixture.invalidations().poll().orElseThrow();
        assertEquals(dev.voidcraft.model.space.BlockRegion.of(TARGET),
                invalidation.region().orElseThrow());
        assertTrue(invalidation.topics().contains(InvalidationTopic.COMPONENT_DISCOVERY));
        assertTrue(invalidation.topics().contains(InvalidationTopic.POWER_TOPOLOGY));
        assertTrue(invalidation.topics().contains(InvalidationTopic.ATMOSPHERE_TOPOLOGY));
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        var trace = fixture.engine().traces(fixture.ship()).get(0);
        assertEquals(DamageStage.values().length, trace.stages().size());
        for (int stage = 1; stage <= DamageStage.BLOCK_COMPONENT.ordinal(); stage++) {
            assertEquals(
                    trace.stages().get(stage - 1).energyOut(),
                    trace.stages().get(stage).energyIn(),
                    "the diagnostic energy ledger must chain through "
                            + trace.stages().get(stage).stage());
        }
        assertTrue(trace.stages().stream().anyMatch(stage ->
                stage.stage() == DamageStage.MATERIAL_ARMOR
                        && stage.detail().contains("voidcraft:masonry")));
    }

    @Test
    void unloadedChunkDefersWithACompleteTraceThenConvergesExactlyOnce() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.world().markRegionNotResident(fixture.ship(), true);

        fixture.engine().resolveQueued();
        fixture.engine().commitResolved();

        assertTrue(fixture.sampleTargetIgnoringResidency());
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));
        var deferred = fixture.engine().traces(fixture.ship()).get(0);
        assertEquals(DamageFaultCode.REGION_NOT_RESIDENT, deferred.terminalFault().orElseThrow());
        assertEquals(DamageStage.values().length, deferred.stages().size());
        assertTrue(deferred.stages().stream().anyMatch(stage ->
                stage.status() == DamageStageStatus.SKIPPED));

        fixture.world().markRegionNotResident(fixture.ship(), false);
        fixture.nextTick();
        fixture.resolveAndCommit();
        assertFalse(fixture.sampleTarget().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        fixture.nextTick();
        fixture.resolveAndCommit();
        assertEquals(2, fixture.engine().traces(fixture.ship()).size(),
                "an empty queue must not duplicate the mutation or trace");
    }

    @Test
    void aFullVolleyDrainsUpToTheConfiguredInteractionBudgetInOneTick() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        for (long sequence = 1; sequence <= 8; sequence++) {
            fixture.submit(20, DamageKind.RAY, 0, sequence).orElseThrow();
        }

        fixture.resolveAndCommit();

        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()),
                "a capital volley must not spend eight ticks occupying a full target queue");
        assertEquals(8, fixture.engine().traces(fixture.ship()).size());
        assertFalse(fixture.sampleTarget().solid());

        fixture.submit(20, DamageKind.RAY, 0, 9L).orElseThrow();
        fixture.resolveAndCommit();
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()),
                "the ninth same-tick hit waits behind the per-ship resolve limit");
        fixture.nextTick();
        fixture.resolveAndCommit();
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
    }

    @Test
    void queuedLocalHitRebindsAcrossUnloadAndFrameVersionChange() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        ShipHandle old = fixture.handle();

        fixture.world().suspend(fixture.ship());
        fixture.world().reload(fixture.ship());
        assertFalse(old.equals(fixture.handle()));
        fixture.nextTick();
        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
    }

    @Test
    void interruptedP8RestoresTheShipApiBatchAndFreshResolutionCommitsOnce() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        ComponentKey component = fixture.registerTargetComponent();
        double chargeBefore = fixture.totalShieldCharge();
        AtomicBoolean first = new AtomicBoolean(true);
        int[] structureNotifications = {0};
        fixture.world().blocks().addStructureListener(change -> structureNotifications[0]++);
        fixture.registry().addListener(event -> {
            if (first.getAndSet(false)) {
                throw new IllegalStateException("seeded component interruption");
            }
        });
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.engine().resolveQueued();

        assertThrows(IllegalStateException.class, fixture.engine()::commitResolved);
        assertTrue(fixture.sampleTarget().solid(), "the failed Ship API batch must roll back");
        assertEquals(5, fixture.registry().get(component, fixture.ship())
                .orElseThrow().health().current());
        assertEquals(chargeBefore, fixture.totalShieldCharge());
        assertTrue(fixture.shields().lastHit(fixture.ship()).isEmpty());
        assertTrue(fixture.shieldPower().lastImpact(fixture.ship()).isEmpty());
        assertTrue(fixture.shields().committedThisTick().isEmpty());
        assertEquals(0, structureNotifications[0],
                "an enclosing damage transaction must not leak provisional structure events");
        assertTrue(fixture.invalidations().poll().isEmpty());
        assertTrue(fixture.journal().details(fixture.ship()).isEmpty(),
                "rolled-back shield and damage state must not publish causal facts");
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));

        fixture.nextTick();
        fixture.resolveAndCommit();
        assertFalse(fixture.sampleTarget().solid());
        assertTrue(fixture.totalShieldCharge() < chargeBefore);
        assertTrue(fixture.shields().lastHit(fixture.ship()).isPresent());
        assertTrue(fixture.shieldPower().lastImpact(fixture.ship()).isPresent());
        assertEquals(0, structureNotifications[0],
                "damage publishes its exact typed invalidation after the composite commit");
        assertFalse(fixture.journal().details(fixture.ship()).isEmpty());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
    }

    @Test
    void causalPublisherFailureDegradesFeedbackWithoutRollingBackOrReplayingTheCoreCommit() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.engine().resolveQueued();
        fixture.journal().append(new BoundedCausalJournal.Draft(
                fixture.ship(),
                new TickStamp(fixture.world().tick().tick() + 10L),
                CausalKind.STRUCTURE_OBSERVED,
                "test:future-causal-tick",
                InvalidationTopic.COMPONENT_INDEX,
                Optional.empty(),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Structure(StructureChangeKind.BLOCKS_ADDED),
                Set.of(CausalConsumer.DIAGNOSTIC),
                CausalSeverity.INFO));

        fixture.engine().commitResolved();

        assertFalse(fixture.sampleTarget().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        assertTrue(fixture.engine().feedbackFailureCount() >= 1L);
        var feedback = fixture.engine().traces(fixture.ship()).get(0).stages().stream()
                .filter(stage -> stage.stage() == DamageStage.CAUSAL_FEEDBACK)
                .findFirst()
                .orElseThrow();
        assertEquals(DamageStageStatus.DEFERRED, feedback.status());
        assertTrue(feedback.detail().contains("publicationDegraded"));
    }

    @Test
    void staleShieldRevisionDefersBeforeAnyHullMutationThenConverges() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.engine().resolveQueued();
        var bank = fixture.shields().snapshot(fixture.ship()).orElseThrow();
        fixture.shields().replaceRegions(
                fixture.ship(), bank.revision(), bank.regions()).orElseThrow();

        fixture.engine().commitResolved();

        assertTrue(fixture.sampleTarget().solid(),
                "a stale shield plan must be refused before the hull transaction starts");
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));
        assertEquals(DamageFaultCode.BUDGET_DEFERRED,
                fixture.engine().traces(fixture.ship()).get(0).terminalFault().orElseThrow());

        fixture.nextTick();
        fixture.resolveAndCommit();
        assertFalse(fixture.sampleTarget().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
    }

    @Test
    void authorityProtectionReplayAndMalformedInputsCannotNominateOutcomes() {
        Fixture fixture = fixture(ProtectionPolicy.denyAll("CLAIMED"));
        DamageRequest request = fixture.request(20, DamageKind.RAY, 0, 1L);
        assertEquals(
                DamageFaultCode.UNAUTHORIZED_ORIGIN,
                fixture.engine().submit(DamageOrigin.CLIENT, request)
                        .fault().orElseThrow().code());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));

        fixture.engine().submit(DamageOrigin.SERVER, request).orElseThrow();
        fixture.resolveAndCommit();
        assertTrue(fixture.sampleTarget().solid());
        assertEquals(DamageFaultCode.PROTECTED,
                fixture.engine().traces(fixture.ship()).get(0).terminalFault().orElseThrow());
        assertTrue(fixture.engine().traces(fixture.ship()).get(0).stages().stream().anyMatch(
                stage -> stage.detail().contains("reason=CLAIMED")));
        assertEquals(
                DamageFaultCode.STALE_SEQUENCE,
                fixture.engine().submit(DamageOrigin.SERVER, request)
                        .fault().orElseThrow().code());
    }

    @Test
    void volatileMaterialSchedulesOneLaterTickInternalBlastAndNeverRecurses() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.world().authorBlockChange(
                fixture.ship(),
                new BlockMutation.SetBlock(TARGET, new BlockTypeId("minecraft", "tnt")));
        fixture.submit(80, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.resolveAndCommit();
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));

        fixture.nextTick();
        fixture.resolveAndCommit();

        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        var latest = fixture.engine().traces(fixture.ship()).get(1);
        assertTrue(latest.stages().stream().anyMatch(stage ->
                stage.stage() == DamageStage.SHIELD_RESOLUTION
                        && stage.status() == DamageStageStatus.SKIPPED));
        assertTrue(latest.stages().stream().anyMatch(stage ->
                stage.stage() == DamageStage.SECONDARY_EXPLOSION
                        && stage.detail().equals("queued=0:refused=0:proposed=0")));
    }

    @Test
    void placedReactivePlateQueuesAnInternalBlastThatDestroysItsNeighbour() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        BlockCell neighbour = TARGET.offset(0, 0, 1);
        fixture.world().authorBlockChange(fixture.ship(), new BlockMutation.SetBlock(
                TARGET, new BlockTypeId("voidcraft", "reactive_plate")));
        fixture.world().authorBlockChange(fixture.ship(), new BlockMutation.SetBlock(
                neighbour, new BlockTypeId("voidcraft", "spall_liner")));

        fixture.submit(80, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.resolveAndCommit();
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));
        assertTrue(fixture.world().blocks().sample(fixture.handle(), neighbour).orElseThrow().solid());

        fixture.nextTick();
        fixture.resolveAndCommit();
        assertFalse(fixture.world().blocks().sample(fixture.handle(), neighbour).orElseThrow().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        assertTrue(fixture.engine().traces(fixture.ship()).get(1).stages().stream().anyMatch(stage ->
                stage.stage() == DamageStage.SHIELD_RESOLUTION
                        && stage.status() == DamageStageStatus.SKIPPED));
    }

    @Test
    void denseReactiveWallCommitsWithinTickAndSecondaryQueueCaps() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                fixture.world().authorBlockChange(fixture.ship(), new BlockMutation.SetBlock(
                        TARGET.offset(x, 0, z), new BlockTypeId("voidcraft", "reactive_plate")));
            }
        }
        fixture.submit(5000, DamageKind.BLAST, 3, 1L).orElseThrow();
        fixture.resolveAndCommit();

        assertEquals(8, fixture.engine().state().queuedCount(fixture.ship()));
        var parent = fixture.engine().traces(fixture.ship()).get(0);
        var secondary = parent.stages().stream()
                .filter(stage -> stage.stage() == DamageStage.SECONDARY_EXPLOSION)
                .findFirst().orElseThrow();
        assertEquals(DamageStageStatus.REFUSED, secondary.status());
        assertTrue(secondary.detail().contains("queued=8:refused="), secondary.detail());
        assertTrue(committedUnits(parent) <= DamageConfig.defaults(DamageTier.S)
                .budget().maxSinglePlan());

        for (int tick = 0; tick < 8; tick++) {
            fixture.nextTick();
            fixture.resolveAndCommit();
            assertTrue(fixture.engine().state().queuedCount(fixture.ship()) <= 8);
            var latest = fixture.engine().traces(fixture.ship()).get(tick + 1);
            assertTrue(committedUnits(latest) <= DamageConfig.defaults(DamageTier.S)
                    .budget().maxSinglePlan());
            assertTrue(committedUnits(latest) <= DamageConfig.defaults(DamageTier.S)
                    .serverUnitsPerTick());
            assertTrue(latest.stages().stream().anyMatch(stage ->
                    stage.stage() == DamageStage.SECONDARY_EXPLOSION
                            && stage.detail().equals("queued=0:refused=0:proposed=0")));
        }
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
    }

    private static int committedUnits(dev.voidcraft.model.damage.DamageTrace trace) {
        String detail = trace.stages().stream()
                .filter(stage -> stage.stage() == DamageStage.MUTATION_COMMIT)
                .findFirst().orElseThrow().detail();
        assertTrue(detail.startsWith("units="), detail);
        return Integer.parseInt(detail.substring("units=".length()));
    }

    @Test
    void secondaryQueueCapRefusalIsBoundedAndExplicitAfterTheParentCommit() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        BlockCell adjacent = TARGET.offset(0, 0, 1);
        fixture.world().authorBlockChange(
                fixture.ship(),
                new BlockMutation.SetBlock(TARGET, new BlockTypeId("minecraft", "tnt")));
        fixture.world().authorBlockChange(
                fixture.ship(),
                new BlockMutation.SetBlock(adjacent, new BlockTypeId("minecraft", "tnt")));
        fixture.submit(80, DamageKind.BLAST, 1, 1L).orElseThrow();
        for (long sequence = 2L; sequence <= 8L; sequence++) {
            fixture.submit(1, DamageKind.RAY, 0, sequence).orElseThrow();
        }

        fixture.resolveAndCommit();

        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()),
                "the remaining primary volley drains, leaving the one accepted secondary");
        var secondary = fixture.engine().traces(fixture.ship()).get(0).stages().stream()
                .filter(stage -> stage.stage() == DamageStage.SECONDARY_EXPLOSION)
                .findFirst().orElseThrow();
        assertEquals(DamageStageStatus.REFUSED, secondary.status());
        assertEquals("queued=1:refused=1:proposed=2", secondary.detail());
    }

    @Test
    void fullTopologyQueueDefersARealMutationButNotAShieldOnlyOutcome() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL, 1);
        fixture.invalidations().offer(new TopologyInvalidation(
                new ShipKey(999L),
                Optional.of(dev.voidcraft.model.space.BlockRegion.of(TARGET)),
                Optional.empty(),
                false,
                InvalidationSource.AUTHORED_BLOCK_EDIT,
                1L,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                fixture.world().tick(),
                OptionalLong.empty(),
                1L));

        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        fixture.resolveAndCommit();
        assertTrue(fixture.sampleTarget().solid());
        assertEquals(1, fixture.engine().state().queuedCount(fixture.ship()));
        assertEquals(
                DamageStageStatus.DEFERRED,
                fixture.engine().traces(fixture.ship()).get(0).stages().stream()
                        .filter(stage -> stage.stage() == DamageStage.TOPOLOGY_INVALIDATION)
                        .findFirst().orElseThrow().status());
        assertEquals(
                DamageStageStatus.SKIPPED,
                fixture.engine().traces(fixture.ship()).get(0).stages().stream()
                        .filter(stage -> stage.stage() == DamageStage.MUTATION_COMMIT)
                        .findFirst().orElseThrow().status());

        fixture.invalidations().poll();
        fixture.nextTick();
        fixture.resolveAndCommit();
        assertFalse(fixture.sampleTarget().solid());

        Fixture shieldOnly = fixture(ProtectionPolicy.ALLOW_ALL, 1);
        shieldOnly.invalidations().offer(new TopologyInvalidation(
                new ShipKey(999L),
                Optional.of(dev.voidcraft.model.space.BlockRegion.of(TARGET)),
                Optional.empty(),
                false,
                InvalidationSource.AUTHORED_BLOCK_EDIT,
                1L,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                shieldOnly.world().tick(),
                OptionalLong.empty(),
                1L));
        shieldOnly.submit(0, DamageKind.RAY, 0, 1L).orElseThrow();
        shieldOnly.resolveAndCommit();
        assertEquals(0, shieldOnly.engine().state().queuedCount(shieldOnly.ship()));
        assertTrue(shieldOnly.engine().traces(shieldOnly.ship()).get(0).terminalFault().isEmpty());

        Fixture sameShip = fixture(ProtectionPolicy.ALLOW_ALL, 1);
        sameShip.invalidations().offer(new TopologyInvalidation(
                sameShip.ship(),
                Optional.of(dev.voidcraft.model.space.BlockRegion.of(
                        new BlockCell(15, 8, 15))),
                Optional.empty(),
                false,
                InvalidationSource.AUTHORED_BLOCK_EDIT,
                1L,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                sameShip.world().tick(),
                OptionalLong.empty(),
                1L));
        sameShip.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();
        sameShip.resolveAndCommit();
        assertTrue(sameShip.sampleTarget().solid(),
                "an incompatible same-ship event must not collapse exact damage to whole-ship");
        assertFalse(sameShip.invalidations().poll().orElseThrow().wholeShip());
    }

    @Test
    void presentationFailureCannotReplayAnAlreadyCommittedAuthoritativeHit() {
        ShieldFailureEffectHook failingHook = new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                throw new IllegalStateException("seeded presentation failure");
            }
        };
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL, 32, Optional.of(failingHook));
        fixture.submit(20, DamageKind.RAY, 0, 1L).orElseThrow();

        fixture.resolveAndCommit();

        assertFalse(fixture.sampleTarget().solid());
        assertEquals(0, fixture.engine().state().queuedCount(fixture.ship()));
        assertEquals(1L, fixture.engine().feedbackFailureCount());
        assertEquals(
                DamageStageStatus.DEFERRED,
                fixture.engine().traces(fixture.ship()).get(0).stages().stream()
                        .filter(stage -> stage.stage() == DamageStage.CAUSAL_FEEDBACK)
                        .findFirst().orElseThrow().status());
    }

    @Test
    void livePipelineReportsCommitCpuAllocationAndShipApiReadBounds() {
        ActorKey benchmarkActor = new ActorKey(91L);
        Fixture fixture = fixture(hit -> hit.provenance().isPresent()
                && benchmarkActor.equals(hit.provenance().orElseThrow().actor())
                ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("CLAIM_DENIED"));
        var baselineRegions = fixture.shields().snapshot(fixture.ship())
                .orElseThrow().regions();
        long[] nanos = new long[BENCHMARK_MEASURED];
        long[] allocated = new long[BENCHMARK_MEASURED];
        int maximumSamples = 0;
        for (int iteration = 0;
                iteration < BENCHMARK_WARMUP + BENCHMARK_MEASURED;
                iteration++) {
            fixture.world().authorBlockChange(
                    fixture.ship(), new BlockMutation.SetBlock(TARGET, FakeShipWorld.STONE));
            var liveBank = fixture.shields().snapshot(fixture.ship()).orElseThrow();
            fixture.shields().replaceRegions(
                    fixture.ship(), liveBank.revision(), baselineRegions).orElseThrow();
            fixture.nextTick();
            int samplesBefore = fixture.engine().pipeline(fixture.ship())
                    .orElseThrow().hull().sampleCount();
            long allocationBefore = allocatedBytes();
            long start = System.nanoTime();
            fixture.engine().submit(DamageOrigin.SERVER,
                    withAttacker(fixture.request(20, DamageKind.RAY, 0, iteration + 1L),
                            DamageProvenance.automation(benchmarkActor, new ShipKey(42L))))
                    .orElseThrow();
            fixture.resolveAndCommit();
            long elapsed = System.nanoTime() - start;
            long allocationAfter = allocatedBytes();
            int samples = fixture.engine().pipeline(fixture.ship())
                    .orElseThrow().hull().sampleCount() - samplesBefore;
            maximumSamples = Math.max(maximumSamples, samples);
            assertFalse(fixture.sampleTarget().solid());
            if (iteration >= BENCHMARK_WARMUP) {
                int measured = iteration - BENCHMARK_WARMUP;
                nanos[measured] = elapsed;
                allocated[measured] = allocationBefore < 0L || allocationAfter < 0L
                        ? -1L : allocationAfter - allocationBefore;
            }
        }
        java.util.Arrays.sort(nanos);
        java.util.Arrays.sort(allocated);
        assertTrue(maximumSamples <= DamageConfig.defaults(DamageTier.S).maxScanCellsPerHit() + 4,
                "live damage exceeded its ray reads plus bounded P8 revalidation");
        System.out.println("issue-120-claimed-queue-benchmark host=" + System.getProperty("os.name")
                + " jvm=" + System.getProperty("java.version")
                + " warmup=" + BENCHMARK_WARMUP
                + " measured=" + BENCHMARK_MEASURED
                + " p50=" + nanos[BENCHMARK_MEASURED / 2] / 1000 + "us"
                + " p95=" + nanos[(int) (BENCHMARK_MEASURED * 0.95)] / 1000 + "us"
                + " allocP50=" + allocated[BENCHMARK_MEASURED / 2] + "B"
                + " allocP95=" + allocated[(int) (BENCHMARK_MEASURED * 0.95)] + "B"
                + " maxShipApiSamples=" + maximumSamples
                + " chunkLoads=0");
    }

    @Test
    void personalFieldDebitsOnceOnlyAfterTheEnclosingHullCommits() {
        Fixture fixture = fixture(ProtectionPolicy.ALLOW_ALL);
        fixture.registerTargetComponent();
        var port = new FieldPort();
        fixture.engine().useEntities(port);
        AtomicBoolean first = new AtomicBoolean(true);
        fixture.registry().addListener(event -> {
            if (first.getAndSet(false)) throw new IllegalStateException("interrupted component");
        });
        var base = fixture.request(100, DamageKind.RAY, 0, 1L);
        var heading = fixture.world().frameOf(fixture.ship()).toWorld(new ModelVector(0, -1, 0));
        var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                base.ingress(), 0, 1, base.causeRef(), base.sequence());
        fixture.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
        fixture.engine().resolveQueued();
        assertTrue(port.queries > 0);
        assertEquals(0, port.spent);
        assertThrows(IllegalStateException.class, fixture.engine()::commitResolved);
        assertEquals(0, port.spent);
        assertEquals(1, port.rolledBack);
        assertEquals(0, port.published);
        assertTrue(fixture.sampleTarget().solid());
        fixture.nextTick();
        fixture.resolveAndCommit();
        assertEquals(16, port.spent);
        assertEquals(1, port.published);
        assertFalse(fixture.sampleTarget().solid());
        assertFalse(fixture.engine().submit(DamageOrigin.SERVER, ray).isAvailable());
        fixture.resolveAndCommit();
        assertEquals(16, port.spent);
    }

    @Test
    void rejectedFieldReservationDefersDamageAndPublishesNothing() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        port.refuse = true;
        f.engine().useEntities(port);
        var request = f.request(100, DamageKind.RAY, 0, 1L);
        var heading = f.world().frameOf(f.ship()).toWorld(new ModelVector(0, -1, 0));
        var ray = new DamageRequest(request.ship(), request.frameVersion(), request.impact(), request.origin(),
                Optional.of(heading), request.energy(), request.attackerFrequencyDeciGhz(), request.kind(),
                request.ingress(), 0, 1, request.causeRef(), request.sequence());
        var before = f.totalShieldCharge();
        f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
        f.resolveAndCommit();
        assertTrue(f.sampleTarget().solid());
        assertEquals(before, f.totalShieldCharge());
        assertEquals(0, port.published);
        assertEquals(0, port.spent);
        assertEquals(1, f.engine().state().queuedCount(f.ship()));
        port.refuse = false;
        f.nextTick();
        f.resolveAndCommit();
        assertEquals(16, port.spent);
        assertEquals(1, port.published);
    }

    @Test
    void radialContactsBelongToTheWearerAndIgnorePresentationMetadata() {
        for (var source : List.of(dev.voidcraft.model.shield.ShieldHitSource.OTHER,
                dev.voidcraft.model.shield.ShieldHitSource.FLAK)) {
            var f = fixture(ProtectionPolicy.ALLOW_ALL);
            var port = new FieldPort();
            f.engine().useEntities(port);
            var blast = f.request(500, DamageKind.BLAST, 2, 1L).withShieldSource(source);
            f.engine().submit(DamageOrigin.SERVER, blast).orElseThrow();
            f.resolveAndCommit();
            assertEquals(1, port.published);
            assertEquals(16, port.spent);
        }
    }

    @Test
    void crewRayBeginsAtThePhysicalCrossingEvenWithAnInsetMutationAnchor() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        f.engine().useEntities(port);
        var base = f.request(100, DamageKind.RAY, 0, 1L);
        var frame = f.world().frameOf(f.ship());
        var heading = frame.toWorld(new ModelVector(0, -1, 0));
        var start = base.impact().plus(frame.toWorld(new ModelVector(.125, .5, 0)));
        var request = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                base.ingress(), 0, 3, base.causeRef(), base.sequence()).withRayEntry(start);
        f.engine().submit(DamageOrigin.SERVER, request).orElseThrow();
        f.engine().resolveQueued();
        assertEquals(start, port.start);
        assertEquals(0, port.spent);
    }

    @Test
    void fieldInFrontOfTheFirstOccupiedCellWinsEvenWhenTheVoxelAnchorIsInsideIt() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        f.engine().useEntities(port);
        var outcomes = new java.util.ArrayList<dev.voidcraft.model.damage.EnergyAccount>();
        f.engine().addCommitObserver((plan, tick) -> outcomes.add(plan.energy()));
        var base = f.request(16, DamageKind.RAY, 0, 1L);
        var frame = f.world().frameOf(f.ship());
        var heading = frame.toWorld(new ModelVector(0, -1, 0));
        var start = base.impact().plus(frame.toWorld(new ModelVector(0, 1, 0)));
        var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                base.ingress(), 0, 1, base.causeRef(), base.sequence()).withRayEntry(start);
        f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
        f.resolveAndCommit();
        assertEquals(1, outcomes.get(0).shieldAbsorbed());
        assertEquals(15, port.spent);
        assertEquals(15, outcomes.get(0).personnelAbsorbed());
        assertEquals(0, outcomes.get(0).toughnessSpent());
        assertTrue(f.sampleTarget().solid());
    }

    @Test
    void externallyPaidBlastCannotSpendOnTheSameFieldFromAHullPlan() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        f.engine().useEntities(port);
        var blast = f.request(500, DamageKind.BLAST, 2, 1L).withBlastCrew(java.util.Set.of(new UUID(0, 102)));
        f.engine().submit(DamageOrigin.SERVER, blast).orElseThrow();
        f.resolveAndCommit();
        assertEquals(0, port.spent);
        assertEquals(0, port.published);
        assertFalse(f.sampleTarget().solid());
    }

    @Test
    void lateBodyRefusalReturnsOnlyItsShareAndNeverReplaysTheCommittedField() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        port.bodyRefuses = true;
        f.engine().useEntities(port);
        var seen = new java.util.ArrayList<dev.voidcraft.model.damage.EnergyAccount>();
        f.engine().addCommitObserver((plan, tick) -> seen.add(plan.energy()));
        var base = f.request(100, DamageKind.RAY, 0, 1L);
        var heading = f.world().frameOf(f.ship()).toWorld(new ModelVector(0, -1, 0));
        var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                base.ingress(), 0, 1, base.causeRef(), base.sequence());
        f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
        f.resolveAndCommit();
        assertEquals(6, port.offered);
        assertEquals(1, f.engine().personnelFailures());
        assertEquals(1, seen.size());
        assertEquals(16, seen.get(0).personnelAbsorbed());
        assertTrue(seen.get(0).leftoverExit() >= 6);
        assertFalse(f.engine().submit(DamageOrigin.SERVER, ray).isAvailable());
        f.resolveAndCommit();
        assertEquals(16, port.spent);
        assertEquals(1, port.published);
    }

    @Test
    void lateBodyRefusalContinuesIntoTheFirstUntouchedSolidWithoutReplayingThePrefix() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        port.bodyRefuses = true;
        f.engine().useEntities(port);
        var seen = new java.util.ArrayList<dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome>();
        f.engine().addOutcomeObserver(seen::add);
        var base = f.request(23, DamageKind.RAY, 0, 1L);
        var frame = f.world().frameOf(f.ship());
        var heading = frame.toWorld(new ModelVector(0, -1, 0));
        var start = base.impact().plus(frame.toWorld(new ModelVector(0, 1, 0)));
        var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                base.ingress(), 0, 1, base.causeRef(), base.sequence()).withRayEntry(start);
        f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
        f.resolveAndCommit();
        assertEquals(6, port.offered);
        assertEquals(6, seen.get(0).forwarded());
        assertEquals(0, seen.get(0).availableExit());
        assertEquals(2, seen.size()); // spare capacity drains the suffix in the same P8 round
        assertFalse(f.engine().submit(DamageOrigin.SERVER, ray).isAvailable());
        f.nextTick();
        f.resolveAndCommit();
        assertEquals(2, seen.size());
        var tail = seen.get(1);
        assertEquals(DamageIngress.INTERNAL_RAY_SUFFIX, tail.queued().request().ingress());
        assertFalse(f.engine().submit(DamageOrigin.SERVER, tail.queued().request()).isAvailable());
        var energy = tail.plan().orElseThrow().energy();
        assertEquals(6, energy.incoming());
        assertEquals(0, energy.shieldAbsorbed());
        assertEquals(0, energy.personnelAbsorbed());
        assertEquals(6, energy.armorSpent() + energy.toughnessSpent() + energy.stopped());
        assertEquals(16, port.spent);
        assertEquals(1, port.published);
        assertEquals(0, f.engine().state().queuedCount(f.ship()));
    }

    @Test
    void partialAndConsecutiveRefusalsReachTheWallAsOnePacket() {
        for (int refusals : List.of(1, 2)) {
            var f = fixture(ProtectionPolicy.ALLOW_ALL);
            var port = new FieldPort();
            port.bodyRefuses = true;
            port.extraBody = refusals == 2;
            f.engine().useEntities(port);
            var seen = new java.util.ArrayList<dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome>();
            f.engine().addOutcomeObserver(seen::add);
            var base = f.request(27, DamageKind.RAY, 0, 1L);
            var frame = f.world().frameOf(f.ship());
            var heading = frame.toWorld(new ModelVector(0, -1, 0));
            var start = base.impact().plus(frame.toWorld(new ModelVector(0, 1, 0)));
            var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                    Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                    base.ingress(), 0, 1, base.causeRef(), base.sequence()).withRayEntry(start);
            f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
            f.resolveAndCommit();
            for (int i = 0; i < 3 && f.engine().state().queuedCount(f.ship()) > 0; i++) {
                f.nextTick();
                f.resolveAndCommit();
            }
            assertEquals(refusals, f.engine().personnelFailures());
            assertEquals(1 + refusals, seen.size());
            assertEquals(dev.voidcraft.model.damage.PersonnelCombatTuning.MAX_BODIES_PER_SHOT - 1 - refusals,
                    seen.get(refusals).queued().request().rayContactsLeft());
            for (int i = 0; i < refusals; i++) {
                assertEquals(10, seen.get(i).forwarded());
                assertEquals(0, seen.get(i).availableExit());
            }
            var finalEnergy = seen.get(refusals).plan().orElseThrow().energy();
            assertEquals(10, finalEnergy.incoming());
            assertEquals(10, finalEnergy.armorSpent() + finalEnergy.toughnessSpent() + finalEnergy.stopped());
            assertEquals(16, port.spent);
            assertEquals(1, port.published);
        }
    }

    @Test
    void explicitlyScreenedWearerBeyondTheRoofReceivesTheShipsResidual() {
        var f = fixture(ProtectionPolicy.ALLOW_ALL);
        var port = new FieldPort();
        port.aboveRoof = true;
        f.engine().useEntities(port);
        var blast = f.request(500, DamageKind.BLAST, 2, 1L).withBlastCrew(java.util.Set.of(new UUID(0, 101)));
        f.engine().submit(DamageOrigin.SERVER, blast).orElseThrow();
        f.resolveAndCommit();
        assertEquals(16, port.spent);
        assertEquals(1, port.published);
    }

    @Test
    void refusalReachesASecondWearerAcrossTheCorridorWithOrWithoutAFarWall() {
        for (boolean wall : List.of(true, false)) {
            var f = fixture(ProtectionPolicy.ALLOW_ALL);
            var frame = f.world().frameOf(f.ship());
            for (int x = 0; x < (wall ? 9 : 10); x++) {
                f.world().authorBlockChange(f.ship(), new BlockMutation.RemoveBlock(TARGET.offset(x, 0, 0)));
            }
            var port = new FieldPort();
            port.bodyRefuses = true;
            port.corridor = frame;
            f.engine().useEntities(port);
            var base = f.request(11, DamageKind.RAY, 0, 1L);
            var heading = frame.toWorld(new ModelVector(1, 0, 0));
            var ray = new DamageRequest(base.ship(), base.frameVersion(), base.impact(), base.origin(),
                    Optional.of(heading), base.energy(), base.attackerFrequencyDeciGhz(), base.kind(),
                    base.ingress(), 0, 10, base.causeRef(), base.sequence());
            f.engine().submit(DamageOrigin.SERVER, ray).orElseThrow();
            f.resolveAndCommit();
            assertEquals(6, port.offered);
            assertEquals(10, port.spent, "corridor wall " + wall);
            assertEquals(1, port.published);
            assertEquals(0, f.engine().state().queuedCount(f.ship()));
        }
    }

    private static final class FieldPort implements EntityImpactPort {
        private dev.voidcraft.model.space.ShipFrame corridor;
        private boolean extraBody;
        private boolean aboveRoof;
        @Override
        public Optional<UUID> persistentActor(DimensionKey dimension, long bodyId) {
            return Optional.of(new UUID(0, bodyId));
        }

        private boolean bodyRefuses;
        private final List<WorldPoint> splashCentres = new ArrayList<>();
        private int offered;
        private WorldPoint start;
        private boolean refuse;

        @Override
        public List<BodyHit> splash(DimensionKey dimension, WorldPoint centre, double radius,
                Optional<DamageProvenance> provenance) {
            splashCentres.add(centre);
            var point = new WorldPoint(centre.x(), centre.y() + radius, centre.z());
            var contact = new BodyInterception.Contact(new UUID(1, 2), point);
            return List.of(new BodyHit(new BodyInterception.Body(101, .25, 16, Optional.of(contact)), point,
                    aboveRoof ? point : centre));
        }

        private int queries;
        private int spent;
        private int rolledBack;
        private int published;

        @Override
        public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to,
                PersonnelEffect effect, Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
            queries++;
            start = from;
            if (corridor != null) {
                double a = corridor.toModel(from).x();
                double b = corridor.toModel(to).x();
                var hits = new java.util.ArrayList<BodyHit>();
                if (a < 2 && b >= 2) hits.add(new BodyHit(new BodyInterception.Body(101, (2 - a) / (b - a), 6), to));
                if (a < 6 && b >= 6) {
                    var contact = new BodyInterception.Contact(new UUID(1, 2), to);
                    hits.add(new BodyHit(new BodyInterception.Body(102, (6 - a) / (b - a), 16,
                            Optional.of(contact)), to));
                }
                return hits;
            }
            if (bodyRefuses && spent > 0) {
                if (extraBody && queries == 2) return List.of(new BodyHit(new BodyInterception.Body(102, .02, 6), to));
                return List.of();
            }
            var contact = new BodyInterception.Contact(new UUID(1, 2), to);
            var field = new BodyHit(new BodyInterception.Body(101, .10, 16, Optional.of(contact)), to);
            return bodyRefuses ? List.of(field, new BodyHit(new BodyInterception.Body(101, .15, 6), to))
                    : List.of(field);
        }

        @Override
        public boolean valid(DimensionKey dimension, BodyInterception.Share share) {
            return share.body().field().isPresent() ? spent == 0 : bodyRefuses;
        }

        @Override
        public Optional<FieldDebit> reserve(DimensionKey dimension, BodyInterception.Share share, boolean heavy) {
            if (refuse || !valid(dimension, share)) return Optional.empty();
            spent += share.absorbed();
            return Optional.of(new FieldDebit() {
                @Override public void rollback() {
                    spent -= share.absorbed();
                    rolledBack++;
                }

                @Override public void publish() {
                    published++;
                }
            });
        }

        @Override
        public boolean strike(DimensionKey dimension, long id, int energy, PersonnelEffect effect,
                WorldPoint from, Optional<DamageProvenance> provenance, boolean shipBeam) {
            if (!bodyRefuses) throw new AssertionError("Unexpected body strike");
            offered += energy;
            return false;
        }
    }

    private static Fixture fixture(ProtectionPolicy protection) {
        return fixture(protection, 32);
    }

    private static Fixture fixture(ProtectionPolicy protection, int invalidationCapacity) {
        return fixture(protection, invalidationCapacity, Optional.empty());
    }

    private static Fixture fixture(
            ProtectionPolicy protection,
            int invalidationCapacity,
            Optional<ShieldFailureEffectHook> shieldHook) {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        ShieldSystem shields = new ShieldSystem(
                registry, Optional.of(journal), Optional.of(world.blocks()));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry,
                shields,
                allocation,
                topology,
                ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(),
                Optional.of(journal),
                shieldHook);
        BoundedInvalidationQueue invalidations =
                new BoundedInvalidationQueue(invalidationCapacity);
        DamageEngine engine = new DamageEngine(
                world.directory(),
                world.state(),
                world.blocks(),
                registry,
                shields,
                shieldPower,
                ProductionMaterialCatalog.create(),
                DamageConfig.defaults(DamageTier.S),
                protection,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                invalidations,
                Optional.of(journal));
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(engine);
        world.suspend(ship);
        world.reload(ship);
        Fixture fixture = new Fixture(
                world, ship, registry, shields, shieldPower, engine, invalidations, journal);
        fixture.bindTick();
        return fixture;
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ship,
            ComponentRegistry registry,
            ShieldSystem shields,
            ShieldPowerSystem shieldPower,
            DamageEngine engine,
            BoundedInvalidationQueue invalidations,
            BoundedCausalJournal journal) {

        ShipHandle handle() {
            return world.handleOf(ship);
        }

        ComponentKey registerTargetComponent() {
            return registry.register(
                    ship,
                    PowerTypes.CONSUMER,
                    new ComponentPlacement(TARGET, new ModelVector(0, 1, 0)),
                    new ComponentHealth(5, 5),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.CONSUMER, 4, 8, true)),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow().key();
        }

        dev.voidcraft.model.damage.DamageResult<dev.voidcraft.model.damage.QueuedDamage> submit(
                int energy, DamageKind kind, int radius, long sequence) {
            return engine.submit(DamageOrigin.SERVER, request(energy, kind, radius, sequence));
        }

        dev.voidcraft.model.damage.DamageResult<dev.voidcraft.model.damage.QueuedDamage> submitPrimary(
                WorldPoint origin,
                int energy,
                DamageKind kind,
                int radius,
                String causeRef,
                long sequence) {
            return engine.submit(DamageOrigin.SERVER, new DamageRequest(
                    handle(),
                    engine.boundFrameVersion(handle()).orElseThrow(),
                    impactPoint(),
                    origin,
                    Optional.empty(),
                    energy,
                    ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                    kind,
                    DamageIngress.PRIMARY,
                    radius,
                    kind.enumeratesVolume() ? 0 : 1,
                    causeRef,
                    sequence));
        }

        DamageRequest request(int energy, DamageKind kind, int radius, long sequence) {
            long version = engine.boundFrameVersion(handle()).orElseThrow();
            return new DamageRequest(
                    handle(),
                    version,
                    impactPoint(),
                    exteriorOrigin(ShieldRegion.DORSAL),
                    Optional.empty(),
                    energy,
                    ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                    kind,
                    DamageIngress.PRIMARY,
                    radius,
                    kind.enumeratesVolume() ? 0 : 1,
                    "test:damage:" + sequence,
                    sequence);
        }

        void bindTick() {
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
        }

        void nextTick() {
            world.advanceTick();
            bindTick();
        }

        void resolveAndCommit() {
            engine.resolveQueued();
            engine.commitResolved();
        }

        dev.voidcraft.model.block.BlockSample sampleTarget() {
            return world.blocks().sample(handle(), TARGET).orElseThrow();
        }

        boolean sampleTargetIgnoringResidency() {
            world.markRegionNotResident(ship, false);
            boolean solid = sampleTarget().solid();
            world.markRegionNotResident(ship, true);
            return solid;
        }

        double totalShieldCharge() {
            return shields.snapshot(ship).orElseThrow().regions().values().stream()
                    .mapToDouble(region -> region.charge())
                    .sum();
        }

        double regionCharge(ShieldRegion region) {
            return shields.snapshot(ship).orElseThrow().region(region).charge();
        }

        /** A real emitter and the standard full capacity on the face this fixture strikes. */
        void raiseDorsalShield(double capacity) {
            raiseShield(ShieldRegion.DORSAL, capacity);
        }

        /** A real emitter and the requested full capacity on one face this fixture strikes. */
        void raiseShield(ShieldRegion region, double capacity) {
            var emitter = registry.register(
                    ship,
                    ShieldEmitterTypes.EMITTER,
                    new ComponentPlacement(
                            new BlockCell(1 + region.ordinal(), 8, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.empty(),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
            var bank = shields.snapshot(ship).orElseThrow();
            bank = shields.setEmitters(
                    ship, bank.revision(), region, java.util.List.of(emitter.key())).orElseThrow();
            ShieldRegionState shieldRegion = bank.region(region);
            shields.replaceRegion(ship, bank.revision(), new ShieldRegionState(
                    region,
                    capacity,
                    capacity,
                    true,
                    false,
                    shieldRegion.frequency(),
                    shieldRegion.emitters(),
                    shieldRegion.heat(),
                    shieldRegion.overcharge(),
                    shieldRegion.overchargeStress(),
                    shieldRegion.tripTicksRemaining(),
                    0,
                    shieldRegion.overchargeTargetPermille(),
                    shieldRegion.targetFrequencyDeciGhz(),
                    shieldRegion.modulationPhaseTicks(),
                    shieldRegion.reinforcementPermille())).orElseThrow();
        }

        WorldPoint impactPoint() {
            return world.frameOf(ship).toWorld(centre(TARGET));
        }

        WorldPoint exteriorOrigin(ShieldRegion region) {
            var geometry = shields.snapshot(ship).orElseThrow().geometry();
            ModelPoint entry = ShieldBubbleShape.around(geometry).surface(
                    region.outwardAxis().x(), region.outwardAxis().y(), region.outwardAxis().z());
            return world.frameOf(ship).toWorld(entry.plus(region.outwardAxis().scaled(2.0)));
        }

        ModelPoint fieldEntry(ShieldRegion region) {
            var geometry = shields.snapshot(ship).orElseThrow().geometry();
            return geometry.origin().plus(new ModelVector(
                    region.outwardAxis().x() * geometry.halfExtents().x(),
                    region.outwardAxis().y() * geometry.halfExtents().y(),
                    region.outwardAxis().z() * geometry.halfExtents().z()));
        }
    }

    private static ModelPoint centre(BlockCell cell) {
        return new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    private static long allocatedBytes() {
        java.lang.management.ThreadMXBean standard = ManagementFactory.getThreadMXBean();
        try {
            Class<?> extended = allocationInterface(standard);
            if (extended == null
                    || !(Boolean) extended.getMethod("isThreadAllocatedMemorySupported")
                    .invoke(standard)) {
                return -1L;
            }
            if (!(Boolean) extended.getMethod("isThreadAllocatedMemoryEnabled")
                    .invoke(standard)) {
                extended.getMethod("setThreadAllocatedMemoryEnabled", boolean.class)
                        .invoke(standard, true);
            }
            return (Long) extended.getMethod("getThreadAllocatedBytes", long.class)
                    .invoke(standard, Thread.currentThread().getId());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return -1L;
        }
    }

    private static Class<?> allocationInterface(java.lang.management.ThreadMXBean bean) {
        for (Class<?> candidate : bean.getClass().getInterfaces()) {
            try {
                candidate.getMethod("getThreadAllocatedBytes", long.class);
                candidate.getMethod("isThreadAllocatedMemorySupported");
                candidate.getMethod("isThreadAllocatedMemoryEnabled");
                candidate.getMethod("setThreadAllocatedMemoryEnabled", boolean.class);
                return candidate;
            } catch (NoSuchMethodException unsupported) {
                // Try the next optional management capability.
            }
        }
        return null;
    }
}
