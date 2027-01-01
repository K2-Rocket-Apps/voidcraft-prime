package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for engine-facing source-engine explosion admission.
 *
 * <p>An explosion is one bounded damage request per ship, through the same shield boundary as every
 * other primary source ({@code ADR-0064}): outside the field it crosses and the face absorbs what it
 * can, inside the field it is not a shield event, and what the face cannot hold reaches the hull.
 * Its energy is the explosion's own and scales with the cube of its radius.
 */
class ExternalExplosionIngressTest {

    @Test
    void vanillaExposureAndNativeHullRequestsShareOneWarhead() {
        var round = new ExternalExplosionIngress.BlastOverride(22, Optional.empty());
        int first = round.offered(.7);
        assertEquals(16, first);
        round = round.spend(first);
        assertEquals(6, round.offered(1));
        assertEquals(0, round.spend(6).offered(1));
        var remaining = round;
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> remaining.spend(7));
    }

    @Test
    void nativeExposureExcludesVanillaMinimumAndUsesUnroundedFalloff() {
        var round = new ExternalExplosionIngress.BlastOverride(600, Optional.empty());
        assertEquals(0, round.exposed(1, 4, 0));
        assertEquals(0, round.exposed(8, 4, 1));
        assertEquals(225, round.exposed(4, 4, 1));
        assertEquals(225, round.exposed(0, 4, .5));
        assertEquals(16, round.spend(584).exposed(1, 4, 1));
    }

    private static final BlockCell TARGET = new BlockCell(0, 8, 0);
    private static final BlockCell ORDINARY_WORLD_BLOCK = new BlockCell(512, 70, 512);
    private static final BlockTypeId CAPITAL_ARMOUR = new BlockTypeId("voidcraft", "capital_armor");

    /** What a vanilla TNT is worth: the energy the damage catalog gives a cooking-off TNT block. */
    private static final int TNT_ENERGY = 64;

    // -----------------------------------------------------------------------------------------
    // The shield boundary
    // -----------------------------------------------------------------------------------------

    @Test
    void exteriorTntIsHeldByTheFaceItCrossesAndLeavesTheHullAlone() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET, ORDINARY_WORLD_BLOCK));
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                4.0F,
                vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.protectedBlockCount());
        assertEquals(1, result.submittedShipCount());
        assertEquals(List.of(ORDINARY_WORLD_BLOCK), vanillaAffected,
                "the source engine may still mutate ordinary world blocks, never active ship hull cells");
        assertTrue(fixture.sampleTarget().solid(),
                "the field, not the source engine's direct explosion path, decides exterior TNT hull damage");
        assertEquals(before - TNT_ENERGY, fixture.dorsalCharge(), 1.0e-9,
                "the intercepted TNT must drain the face its world-space path crossed by its whole energy");
        assertEquals(fixture.hullCells(), fixture.survivingCount(FakeShipWorld.STONE), "the hull lost nothing");
    }

    @Test
    void interiorTntStillSuppressesVanillaMutationButBypassesTheShieldBoundary() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));
        double before = fixture.totalShieldCharge();

        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 4.0F, vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(vanillaAffected.isEmpty(),
                "all ship-owned entries must leave the source engine's mutation list even for internal TNT");
        assertFalse(fixture.sampleTarget().solid(),
                "the shared ingress must preserve an interior TNT blast's direct hull damage");
        assertEquals(before, fixture.totalShieldCharge(), 1.0e-9,
                "an origin inside the envelope is not a shield hit");
    }

    @Test
    void exteriorTntThroughACollapsedFaceDamagesTheHullAtItsFullEnergy() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.fallen());
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                4.0F,
                vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.submittedShipCount());
        assertTrue(vanillaAffected.isEmpty(), "the engine never mutates a ship cell, collapsed face or not");
        assertFalse(fixture.sampleTarget().solid(),
                "a face that cannot absorb leaves the whole blast for the hull");
        assertEquals(0.0, fixture.dorsalCharge(), 1.0e-9, "a collapsed face holds no charge to drain");
    }

    @Test
    void exteriorTntThroughADisabledFaceDamagesTheHull() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.off());
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));
        double before = fixture.dorsalCharge();

        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                4.0F,
                vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertFalse(fixture.sampleTarget().solid(), "a face that is switched off absorbs nothing");
        assertEquals(before, fixture.dorsalCharge(), 1.0e-9, "and so it spends nothing");
    }

    @Test
    void aBlastThatOverflowsTheFaceCollapsesItAndTheRemainderReachesTheHull() {
        double held = 10.0;
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.holding(held));
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));

        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                4.0F,
                vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(fixture.dorsalCollapsed(), "the blast outweighed what the face held, so the face failed");
        assertEquals(0.0, fixture.dorsalCharge(), 1.0e-9);
        assertFalse(fixture.sampleTarget().solid(),
                "what the face could not absorb (" + (TNT_ENERGY - held) + " of " + TNT_ENERGY
                        + ") still outweighs a stone cell");
    }

    @Test
    void movingPrimedTntDetonatesAtTheFirstHoldingBubbleContact() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        WorldPoint from = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        WorldPoint to = fixture.targetWorldPoint();
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.TntContact contact = fixture.ingress()
                .contactPrimedTnt(FakeShipWorld.OVERWORLD, from, to).orElseThrow();
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(fixture.ship(), contact.ship());
        assertTrue(contact.detonation().distanceTo(from) < from.distanceTo(to));
        assertTrue(contact.detonation().distanceTo(to) > 0.5,
                "the fuse detonates at the visible shell before the hull");
        assertEquals(before - TNT_ENERGY, fixture.dorsalCharge(), 1.0e-9);
        assertTrue(fixture.sampleTarget().solid());
        assertEquals(1, fixture.submitted().size());
        assertEquals(TNT_ENERGY, fixture.submitted().get(0).energy());
        assertEquals(Optional.of(contact.detonation()), fixture.submitted().get(0).blastCentre());
    }

    @Test
    void tntContactOnSkippedSimulationTicksUsesTheMovingBubbleAndRetainsItsFace() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        ShipFrame original = fixture.world().frameOf(fixture.ship());
        WorldPoint movedAnchor = new WorldPoint(original.worldAnchor().x() + 200,
                original.worldAnchor().y(), original.worldAnchor().z());
        fixture.world().reposition(fixture.ship(), movedAnchor, original.rotation());
        fixture.shields().refreshExternalFrames(fixture.world().directory(), fixture.world().state());
        fixture.driver().refreshExternalFrames();
        WorldPoint from = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        WorldPoint to = fixture.targetWorldPoint();
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.TntContact contact = fixture.ingress()
                .contactPrimedTnt(FakeShipWorld.OVERWORLD, from, to).orElseThrow();
        assertTrue(contact.submitted(), "the refreshed damage frame accepts the shell contact");
        assertEquals(1, fixture.submitted().size());

        // Physics keeps moving before the next admitted simulation tick. The shield contact's
        // crossing follows its original ship-local face, but the physical blast stays where it was.
        fixture.world().reposition(fixture.ship(), new WorldPoint(
                movedAnchor.x(), movedAnchor.y() + 30, movedAnchor.z()), original.rotation());
        fixture.shields().refreshExternalFrames(fixture.world().directory(), fixture.world().state());
        fixture.driver().refreshExternalFrames();
        fixture.shields().bindActiveFrames(
                fixture.world().directory(), fixture.world().state(), fixture.world().tick());
        fixture.driver().begin(fixture.world().tick());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(before - TNT_ENERGY, fixture.dorsalCharge(), 1.0e-9);
        assertEquals(Optional.of(contact.detonation()), fixture.submitted().get(0).blastCentre());
        assertTrue(fixture.sampleTarget().solid(), "a now-distant blast cannot reach the moved hull");
    }

    @Test
    void aDownFaceDoesNotDetonateMovingTnt() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.fallen());

        assertTrue(fixture.ingress().contactPrimedTnt(
                FakeShipWorld.OVERWORLD, fixture.exteriorOrigin(ShieldRegion.DORSAL),
                fixture.targetWorldPoint()).isEmpty());
        assertTrue(fixture.submitted().isEmpty());
    }

    @Test
    void aPrimedTntAlreadyInsideTheBubbleCanDamageHullMissingFromVanillasList() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        BlockCell nearbyHull = new BlockCell(7, 8, 8);
        ShieldFieldGeometry geometry = fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry();
        ModelPoint localGap = new ModelPoint(
                nearbyHull.centreInModel().x(),
                geometry.origin().y() + geometry.halfExtents().y() + 0.1,
                nearbyHull.centreInModel().z());
        assertTrue(ShieldBubbleShape.around(geometry).contains(localGap));
        assertTrue(localGap.y() > geometry.origin().y() + geometry.halfExtents().y(),
                "the TNT is outside the field box while inside the rendered bubble");
        WorldPoint insideGap = fixture.world().frameOf(fixture.ship()).toWorld(localGap);
        assertTrue(insideGap.distanceTo(fixture.world().frameOf(fixture.ship())
                .toWorld(nearbyHull.centreInModel())) <= 4.0,
                "the hull is within the TNT's ordinary blast radius");
        double before = fixture.totalShieldCharge();
        List<BlockCell> vanillaAffected = new ArrayList<>();

        assertTrue(fixture.ingress().contactPrimedTnt(
                FakeShipWorld.OVERWORLD, insideGap,
                fixture.world().frameOf(fixture.ship()).toWorld(nearbyHull.centreInModel())).isEmpty(),
                "a TNT spawned inside the visible field never strikes that field from within");
        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, insideGap, 4.0F, vanillaAffected,
                ExternalExplosionIngress.SourceKind.PRIMED_TNT, Optional.empty());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.submittedShipCount());
        assertFalse(fixture.world().blocks().sample(fixture.handle(), nearbyHull).orElseThrow().solid(),
                "the Ship API finds the resistant hull block");
        assertEquals(before, fixture.totalShieldCharge(), 1.0e-9);
    }

    @Test
    void tntBlastBesideTheBubbleStrikesTheFieldWithoutReachingAnyHullBlock() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        ShieldFieldGeometry geometry = fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry();
        ShieldBubbleShape bubble = ShieldBubbleShape.around(geometry);
        ModelPoint shell = bubble.surface(0.0, 1.0, 0.0);
        WorldPoint blast = fixture.world().frameOf(fixture.ship()).toWorld(
                new ModelPoint(shell.x(), shell.y() + 3.0, shell.z()));
        double before = fixture.dorsalCharge();
        List<BlockCell> vanillaAffected = new ArrayList<>();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, blast, 4.0F, vanillaAffected,
                ExternalExplosionIngress.SourceKind.PRIMED_TNT, Optional.empty());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.submittedShipCount(),
                "the TNT blast reaches the bubble even though vanilla found no ship blocks to break");
        assertEquals(before - TNT_ENERGY, fixture.dorsalCharge(), 1.0e-9);
        assertEquals(fixture.hullCells(), fixture.survivingCount(FakeShipWorld.STONE));
    }

    @Test
    void tntBlastBeyondItsRadiusFromTheBubbleDoesNotInventAShieldHit() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        ShieldBubbleShape bubble = ShieldBubbleShape.around(
                fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry());
        ModelPoint shell = bubble.surface(0.0, 1.0, 0.0);
        WorldPoint blast = fixture.world().frameOf(fixture.ship()).toWorld(
                new ModelPoint(shell.x(), shell.y() + 5.0, shell.z()));
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, blast, 4.0F, new ArrayList<>(),
                ExternalExplosionIngress.SourceKind.PRIMED_TNT, Optional.empty());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(0, result.submittedShipCount());
        assertEquals(before, fixture.dorsalCharge(), 1.0e-9);
    }

    @Test
    void tntBlastBesideADownFaceDoesNotInventAShieldHit() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.fallen());
        ShieldBubbleShape bubble = ShieldBubbleShape.around(
                fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry());
        ModelPoint shell = bubble.surface(0.0, 1.0, 0.0);
        WorldPoint blast = fixture.world().frameOf(fixture.ship()).toWorld(
                new ModelPoint(shell.x(), shell.y() + 3.0, shell.z()));
        double before = fixture.totalShieldCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, blast, 4.0F, new ArrayList<>(),
                ExternalExplosionIngress.SourceKind.PRIMED_TNT, Optional.empty());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(0, result.submittedShipCount());
        assertEquals(before, fixture.totalShieldCharge(), 1.0e-9);
    }

    @Test
    void terrainShareStillProtectsShipCellsWithoutAnotherHullOrCrewSubmission() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        var affected = new ArrayList<>(List.of(TARGET, ORDINARY_WORLD_BLOCK));
        var share = new ExternalExplosionIngress.BlastOverride(40, Optional.empty(), 0, true).spend(13);
        var result = fixture.ingress().intercept(FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 4.0F,
                affected, ExternalExplosionIngress.SourceKind.WORLD_WARHEAD, Optional.empty(), Optional.of(share));
        assertEquals(List.of(ORDINARY_WORLD_BLOCK), affected);
        assertEquals(1, result.protectedBlockCount());
        assertEquals(0, result.submittedShipCount());
        assertEquals(27, result.blastEnergy());
        assertTrue(fixture.submitted().isEmpty());
    }

    @Test
    void terrainWarheadRetainsItsEnergyAndAttackerWhenVanillaOmitsResistantHull() {
        Fixture fixture = fixture(Hull.CAPITAL_ARMOUR_SLAB, Face.fallen());
        DamageProvenance attacker = DamageProvenance.automation(new ActorKey(17L), fixture.ship());
        List<BlockCell> vanillaAffected = new ArrayList<>();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 4.0F, vanillaAffected,
                ExternalExplosionIngress.SourceKind.valueOf("WORLD_WARHEAD"), Optional.empty(),
                Optional.of(new ExternalExplosionIngress.BlastOverride(2000, Optional.of(attacker))
                        .screen(fixture.ship(), new java.util.UUID(0, 71))));

        assertEquals(1, result.submittedShipCount());
        assertEquals(2000, result.blastEnergy());
        assertEquals(1, fixture.submitted().size());
        assertEquals(2000, fixture.submitted().get(0).energy());
        assertEquals(java.util.Set.of(new java.util.UUID(0, 71)),
                fixture.submitted().get(0).blastCrew().orElseThrow());
        assertEquals(Optional.of(attacker), fixture.submitted().get(0).provenance());
    }

    @Test
    void unattributedTerrainWarheadDoesNotBorrowTheEnvironmentActor() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.fallen());

        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 2.0F, new ArrayList<>(),
                ExternalExplosionIngress.SourceKind.WORLD_WARHEAD, Optional.empty(),
                Optional.of(new ExternalExplosionIngress.BlastOverride(800, Optional.empty())));

        assertEquals(1, fixture.submitted().size());
        assertTrue(fixture.submitted().get(0).provenance().isEmpty(),
                "a projectile with no resolved attacker cannot inherit environmental claim rights");
    }

    @Test
    void vanillaExplosionAfterShellContactDoesNotChargeThatShipTwice() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        WorldPoint from = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        ExternalExplosionIngress ingress = fixture.ingress();
        ExternalExplosionIngress.TntContact contact = ingress.contactPrimedTnt(
                FakeShipWorld.OVERWORLD, from, fixture.targetWorldPoint()).orElseThrow();
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));

        ExternalExplosionIngress.IngressResult result = ingress.intercept(
                FakeShipWorld.OVERWORLD, contact.detonation(), 4.0F, vanillaAffected,
                ExternalExplosionIngress.SourceKind.PRIMED_TNT, Optional.of(contact.ship()));
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.protectedBlockCount());
        assertEquals(0, result.submittedShipCount());
        assertTrue(vanillaAffected.isEmpty());
        assertEquals(1, fixture.submitted().size(), "the shield contact owns this TNT's one request");
    }

    @Test
    void aCollapsingShieldTipCannotDamageHullBeyondTheTntBlastRadius() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.holding(10.0));
        ShieldBankSnapshot bank = fixture.shields().snapshot(fixture.ship()).orElseThrow();
        ShieldFieldGeometry wide = new ShieldFieldGeometry(
                bank.geometry().origin(), new ModelVector(9.5, 260.0, 9.5),
                bank.geometry().surfaceEpsilonMetres(), bank.geometry().maxNormalizedDistance(),
                bank.geometry().interiorPolicy(), bank.geometry().outsidePolicy(),
                bank.geometry().tieOrder());
        fixture.shields().install(new ShieldBankSnapshot(
                bank.ship(), bank.revision() + 1, wide, bank.regions(), bank.colour()));
        ModelPoint tip = ShieldBubbleShape.around(wide).surface(0.0, 1.0, 0.0);
        ModelPoint from = tip.plus(new ModelVector(0.0, 2.0, 0.0));
        ModelPoint to = tip.plus(new ModelVector(0.0, -2.0, 0.0));
        WorldPoint worldFrom = fixture.world().frameOf(fixture.ship()).toWorld(from);
        WorldPoint worldTo = fixture.world().frameOf(fixture.ship()).toWorld(to);

        ExternalExplosionIngress.TntContact contact = fixture.ingress().contactPrimedTnt(
                FakeShipWorld.OVERWORLD, worldFrom, worldTo).orElseThrow();
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(fixture.dorsalCollapsed(), "the contact overwhelms the ten-energy face");
        assertTrue(fixture.sampleTarget().solid(), "the hull lies far outside the four-metre blast");
        assertTrue(contact.detonation().distanceTo(fixture.targetWorldPoint()) > 4.0);
    }

    @Test
    void aTntAfterCollapsingTheFaceCanPassThroughIt() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.holding(10.0));
        WorldPoint from = fixture.exteriorOrigin(ShieldRegion.DORSAL);

        assertTrue(fixture.ingress().contactPrimedTnt(
                FakeShipWorld.OVERWORLD, from, fixture.targetWorldPoint()).isPresent());
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(fixture.dorsalCollapsed());
        assertTrue(fixture.ingress().contactPrimedTnt(
                FakeShipWorld.OVERWORLD, from, fixture.targetWorldPoint()).isEmpty(),
                "a collapsed face no longer presents a collision surface");
    }

    @Test
    void shellBlastRemainderDamagesOnlyNearbyHullWhenFaceCollapses() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.holding(10.0));
        BlockCell nearbyHull = new BlockCell(7, 8, 8);
        ShieldFieldGeometry geometry = fixture.shields().snapshot(fixture.ship()).orElseThrow().geometry();
        ModelPoint shell = ShieldBubbleShape.around(geometry).surface(0.0, 1.0, 0.0);
        WorldPoint from = fixture.world().frameOf(fixture.ship())
                .toWorld(shell.plus(new ModelVector(0.0, 2.0, 0.0)));
        WorldPoint to = fixture.world().frameOf(fixture.ship())
                .toWorld(nearbyHull.centreInModel());

        ExternalExplosionIngress.TntContact contact = fixture.ingress()
                .contactPrimedTnt(FakeShipWorld.OVERWORLD, from, to).orElseThrow();
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(fixture.dorsalCollapsed());
        assertTrue(contact.detonation().distanceTo(fixture.world().frameOf(fixture.ship())
                .toWorld(nearbyHull.centreInModel())) <= 4.0);
        assertFalse(fixture.world().blocks().sample(fixture.handle(), nearbyHull).orElseThrow().solid(),
                "the unabsorbed TNT energy reaches hull within four metres of the shell");
    }

    // -----------------------------------------------------------------------------------------
    // Where it hit: the source engine's list holds the empty cells its rays crossed
    // -----------------------------------------------------------------------------------------

    @Test
    void anEmptyCellNearerThanTheHullDoesNotHideAnExteriorBlastFromTheShield() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        WorldPoint origin = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        // The engine lists the origin's own cell, and every other empty cell its rays crossed in the
        // ship's claim, beside the hull cell it would destroy. The origin's cell is nearest of all.
        BlockCell emptyOriginCell = fixture.world().frameOf(fixture.ship()).toModel(origin).containingCell();
        assertTrue(fixture.world().claimOf(fixture.ship()).contains(emptyOriginCell),
                "the premise: the origin lies inside the ship's claim, so the engine lists its cell");
        assertFalse(fixture.world().placedBlocks(fixture.ship()).containsKey(emptyOriginCell));
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(emptyOriginCell, TARGET));
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, origin, 4.0F, vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(2, result.protectedBlockCount(), "empty cells leave the list too: fire must not reach a hull");
        assertTrue(vanillaAffected.isEmpty());
        assertEquals(before - TNT_ENERGY, fixture.dorsalCharge(), 1.0e-9,
                "the impact is the hull cell, so the segment from the origin crosses the face");
        assertTrue(fixture.sampleTarget().solid(), "and the face held");
    }

    @Test
    void anEmptyCellNearerThanTheBlockDoesNotMoveAnInteriorBlastOffIt() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        // The plate's hatch is an empty cell inside the ship's own extent: a source engine's origin
        // there lists the hatch itself, which is nearest, and the block it would destroy beyond it.
        assertFalse(fixture.world().placedBlocks(fixture.ship()).containsKey(FakeShipWorld.PLATE_HATCH));
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(FakeShipWorld.PLATE_HATCH, TARGET));
        double before = fixture.totalShieldCharge();

        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.world().frameOf(fixture.ship()).toWorld(FakeShipWorld.PLATE_HATCH.centreInModel()),
                4.0F,
                vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertFalse(fixture.sampleTarget().solid(),
                "the blast reaches the block, not the empty cell beside its origin");
        assertEquals(before, fixture.totalShieldCharge(), 1.0e-9, "an origin inside the field is not a shield hit");
    }

    @Test
    void anExplosionThatReachesOnlyWaterOnAShipIsNoHitOnHer() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        fixture.world().authorBlockChange(fixture.ship(), new dev.voidcraft.model.block.BlockMutation.SetBlock(
                FakeShipWorld.PLATE_HATCH, new BlockTypeId("minecraft", "water")));
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(FakeShipWorld.PLATE_HATCH));
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, fixture.exteriorOrigin(ShieldRegion.DORSAL), 4.0F, vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(0, result.submittedShipCount(), "no block of hers could have been destroyed");
        assertEquals(before, fixture.dorsalCharge(), 1.0e-9, "so her field has nothing to stop");
        assertTrue(vanillaAffected.isEmpty(), "and the engine still never changes a cell of hers");
    }

    @Test
    void aShipWhoseListedCellsAreAllEmptyIsReachedButUntouched() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        WorldPoint origin = fixture.exteriorOrigin(ShieldRegion.DORSAL);
        BlockCell emptyOriginCell = fixture.world().frameOf(fixture.ship()).toModel(origin).containingCell();
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(emptyOriginCell, ORDINARY_WORLD_BLOCK));
        double before = fixture.dorsalCharge();

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, origin, 4.0F, vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertEquals(1, result.protectedBlockCount());
        assertEquals(0, result.submittedShipCount(), "nothing the engine selected could have been destroyed");
        assertEquals(1, result.unoccupiedShipCount());
        assertEquals(List.of(ORDINARY_WORLD_BLOCK), vanillaAffected);
        assertEquals(before, fixture.dorsalCharge(), 1.0e-9, "and so there is nothing for the face to intercept");
        assertEquals(fixture.hullCells(), fixture.survivingCount(FakeShipWorld.STONE));
    }

    // -----------------------------------------------------------------------------------------
    // What an explosion is worth
    // -----------------------------------------------------------------------------------------

    @Test
    void aTntSizedBlastIsTheCatalogsOwnTntBlast() {
        MaterialProfile tnt = ProductionMaterialCatalog.create().profileOf(new BlockTypeId("minecraft", "tnt"));

        assertEquals(tnt.secondary().energy(), ExternalExplosionIngress.energy(4.0F),
                "a primed TNT and a TNT block that cooks off in a hull are the same explosion");
        assertEquals(tnt.secondary().radiusCells(), (int) ExternalExplosionIngress.REFERENCE_RADIUS);
        assertEquals(TNT_ENERGY, ExternalExplosionIngress.REFERENCE_ENERGY);
    }

    @Test
    void energyGrowsWithTheCubeOfTheRadiusAndIsNotCappedAtTheSixteenCellBall() {
        assertEquals(27, ExternalExplosionIngress.energy(3.0F), "a vanilla creeper");
        assertEquals(216, ExternalExplosionIngress.energy(6.0F), "a charged creeper, about one beam shot");
        assertEquals(4_096, ExternalExplosionIngress.energy(16.0F), "radius 16, about one spinal shot");
        assertEquals(32_768, ExternalExplosionIngress.energy(32.0F));
        assertEquals(8 * ExternalExplosionIngress.energy(16.0F), ExternalExplosionIngress.energy(32.0F),
                "doubling the radius is eight times the energy");
        int previous = 0;
        for (float radius = 0.5F; radius <= 100.0F; radius += 0.5F) {
            int energy = ExternalExplosionIngress.energy(radius);
            assertTrue(energy >= previous, "energy never falls as the radius grows: " + radius);
            previous = energy;
        }
    }

    @Test
    void energyStopsOnlyAtTheMostOneHitMayCarry() {
        assertEquals(MaterialProfile.MAX_ENERGY, ExternalExplosionIngress.energy(1_000.0F));
        assertEquals(MaterialProfile.MAX_ENERGY, ExternalExplosionIngress.energy(Float.MAX_VALUE));
        assertEquals(ExternalExplosionIngress.MINIMUM_ENERGY, ExternalExplosionIngress.energy(0.0F));
        assertEquals(ExternalExplosionIngress.MINIMUM_ENERGY, ExternalExplosionIngress.energy(-3.0F));
        assertEquals(ExternalExplosionIngress.MINIMUM_ENERGY, ExternalExplosionIngress.energy(Float.NaN));
        assertEquals(ExternalExplosionIngress.MINIMUM_ENERGY, ExternalExplosionIngress.energy(Float.POSITIVE_INFINITY));
    }

    @Test
    void aLargerBlastDoesMateriallyMoreHullDamageThanRadiusSixteen() {
        int tnt = destroyedByUnshieldedBlast(4.0F);
        int sixteen = destroyedByUnshieldedBlast(16.0F);
        int thirtyTwo = destroyedByUnshieldedBlast(32.0F);

        assertEquals(0, tnt, "a TNT blast bounces off capital armour (its energy is its armour class)");
        assertTrue(sixteen >= 1, "radius sixteen opens the armour: " + sixteen);
        // The counts AGENTS.md and ADR-0064 quote: 0, 1, 13 and 96 cells at radius 4, 16, 32 and 64.
        assertEquals(1, sixteen);
        assertEquals(13, thirtyTwo);
        assertEquals(96, destroyedByUnshieldedBlast(64.0F), "the plan's own 96-unit budget is where it stops");
        assertTrue(thirtyTwo >= 4 * sixteen,
                "radius 32 carries eight times the energy of radius 16, so it must cut at least four times"
                        + " the cells: " + thirtyTwo + " against " + sixteen);
        assertTrue(destroyedByUnshieldedBlast(64.0F) > thirtyTwo,
                "and the scale does not stop there while the plan has budget left");
    }

    @Test
    void theBlastEnergyReachesTheRequestEveryShipGets() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());

        ExternalExplosionIngress.IngressResult large = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.exteriorOrigin(ShieldRegion.DORSAL),
                32.0F,
                new ArrayList<>(List.of(TARGET)));

        assertEquals(ExternalExplosionIngress.energy(32.0F), large.blastEnergy());
        assertEquals(1, large.submittedShipCount());
    }

    // -----------------------------------------------------------------------------------------
    // The source engine's list
    // -----------------------------------------------------------------------------------------

    @Test
    void aHugeAffectedListIsPartitionedInOnePassAndKeepsTheWorldEntriesInOrder() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        int shipEntries = 1_000_000;
        List<BlockCell> vanillaAffected = new ArrayList<>(shipEntries + 3);
        BlockCell first = new BlockCell(512, 70, 512);
        BlockCell second = new BlockCell(513, 70, 512);
        BlockCell third = new BlockCell(514, 70, 512);
        vanillaAffected.add(first);
        for (int i = 0; i < shipEntries / 2; i++) {
            vanillaAffected.add(TARGET);
        }
        vanillaAffected.add(second);
        for (int i = 0; i < shipEntries / 2; i++) {
            vanillaAffected.add(TARGET);
        }
        vanillaAffected.add(third);

        // Removing each entry from the middle of an ArrayList is a shift of the tail apiece, a
        // terabyte of moves at this size: tens of seconds. One pass is a fraction of one.
        ExternalExplosionIngress.IngressResult result = assertTimeoutPreemptively(
                Duration.ofSeconds(10),
                () -> fixture.ingress().intercept(
                        FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 4.0F, vanillaAffected));

        assertEquals(shipEntries, result.protectedBlockCount());
        assertEquals(List.of(first, second, third), vanillaAffected);
    }

    @Test
    void anExplosionThatReachedNoShipTakesNothingFromTheListAndSubmitsNothing() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(ORDINARY_WORLD_BLOCK));

        ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD, fixture.targetWorldPoint(), 4.0F, vanillaAffected);

        assertEquals(0, result.protectedBlockCount());
        assertEquals(0, result.submittedShipCount());
        assertEquals(List.of(ORDINARY_WORLD_BLOCK), vanillaAffected);
    }

    // -----------------------------------------------------------------------------------------
    // Which cell is the impact, and what a refusal looks like
    // -----------------------------------------------------------------------------------------

    @Test
    void theImpactIsTheNearestOccupiedListedCellWhateverTheListOrder() {
        BlockCell a = new BlockCell(2, 8, 2);
        BlockCell b = new BlockCell(13, 8, 13);
        BlockCell emptyBetween = FakeShipWorld.PLATE_HATCH;
        for (boolean farFirst : new boolean[] {true, false}) {
            for (BlockCell nearest : List.of(a, b)) {
                Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
                BlockCell other = nearest.equals(a) ? b : a;
                // The origin stands over `nearest`, so the other occupied cell is the farther one.
                WorldPoint origin = fixture.world().frameOf(fixture.ship()).toWorld(
                        new ModelPoint(nearest.x() + 0.5, 9.5, nearest.z() + 0.5));
                List<BlockCell> listed = farFirst
                        ? new ArrayList<>(List.of(other, emptyBetween, nearest))
                        : new ArrayList<>(List.of(nearest, emptyBetween, other));

                fixture.ingress().intercept(FakeShipWorld.OVERWORLD, origin, 4.0F, listed);

                assertEquals(1, fixture.submitted().size());
                WorldPoint expected = fixture.world().frameOf(fixture.ship()).toWorld(nearest.centreInModel());
                assertEquals(0.0, fixture.submitted().get(0).impact().distanceTo(expected), 1.0e-9,
                        "the nearest listed cell that holds a block, farFirst=" + farFirst + " nearest=" + nearest);
            }
        }
    }

    @Test
    void equidistantOccupiedCellsAreBrokenByCellOrderNotListOrder() {
        for (boolean lowFirst : new boolean[] {true, false}) {
            Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
            BlockCell low = new BlockCell(4, 8, 5);
            BlockCell high = new BlockCell(6, 8, 5);
            // The origin is exactly one metre (in x) from the centre of both, in the ship's own axes.
            WorldPoint origin = fixture.world().frameOf(fixture.ship()).toWorld(new ModelPoint(5.5, 8.5, 5.5));
            List<BlockCell> listed = lowFirst
                    ? new ArrayList<>(List.of(low, high)) : new ArrayList<>(List.of(high, low));

            fixture.ingress().intercept(FakeShipWorld.OVERWORLD, origin, 4.0F, listed);

            WorldPoint expected = fixture.world().frameOf(fixture.ship()).toWorld(low.centreInModel());
            assertEquals(0.0, fixture.submitted().get(0).impact().distanceTo(expected), 1.0e-9,
                    "ties go to the lower cell in x, y, z order, lowFirst=" + lowFirst);
        }
    }

    @Test
    void anExplosionTheDamageQueueRefusesIsCountedRefusedNotSubmitted() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        int submitted = 0;
        int refused = 0;
        for (int i = 0; i < 12; i++) {
            ExternalExplosionIngress.IngressResult result = fixture.ingress().intercept(
                    FakeShipWorld.OVERWORLD,
                    fixture.exteriorOrigin(ShieldRegion.DORSAL),
                    4.0F,
                    new ArrayList<>(List.of(TARGET)));
            submitted += result.submittedShipCount();
            refused += result.refusedShipCount();
        }
        assertEquals(8, submitted, "the fixture's per-ship queue holds eight");
        assertEquals(4, refused, "and the rest are refused, which the result must say");
    }

    /**
     * A block-centred explosion on a ship (a charged respawn anchor, a bed outside the overworld) is run by the
     * source engine at the block's position in the ship's own space, which is nowhere in the world. Read as a world
     * point it is a far exterior hit on a face the blast never touched; it is an interior blast.
     */
    @Test
    void aBlockCentredExplosionOnAShipIsReadInTheShipsOwnSpace() {
        Fixture fixture = fixture(Hull.STONE_PLATE, Face.full());
        // The explosion is centred on the block itself, as a respawn anchor's is.
        WorldPoint inShipSpace = new WorldPoint(TARGET.x() + 0.5, TARGET.y() + 0.5, TARGET.z() + 0.5);
        double before = fixture.totalShieldCharge();
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET));

        fixture.ingress().intercept(FakeShipWorld.OVERWORLD, inShipSpace, 4.0F, vanillaAffected);
        fixture.driver().resolve();
        fixture.driver().commit();

        assertTrue(vanillaAffected.isEmpty());
        assertEquals(before, fixture.totalShieldCharge(), 1.0e-9,
                "an explosion on the hull is inside her field, whatever the number it was run at");
        assertFalse(fixture.sampleTarget().solid(), "and it breaks the block beside it, at full strength");
        assertEquals(1, fixture.submitted().size());
        assertEquals(0.0, fixture.submitted().get(0).origin().distanceTo(
                fixture.world().frameOf(fixture.ship()).toWorld(TARGET.centreInModel())), 1.0e-9,
                "the request's origin is the blast's place in the world");
    }

    // -----------------------------------------------------------------------------------------
    // Fixtures
    // -----------------------------------------------------------------------------------------

    /**
     * Detonates a blast of this radius against a slab of capital armour with no shield, and counts
     * the cells it destroyed. The slab is the hardest block the game fields (2,368 energy a cell),
     * so what a blast cuts is its energy and not the plan's cell budget. A defeated armour cell
     * leaves slag, which is solid, so a destroyed cell is one that is no longer armour.
     */
    private static int destroyedByUnshieldedBlast(float radius) {
        Fixture fixture = fixture(Hull.CAPITAL_ARMOUR_SLAB, Face.absent());
        BlockCell surface = new BlockCell(8, 10, 8);
        fixture.ingress().intercept(
                FakeShipWorld.OVERWORLD,
                fixture.world().frameOf(fixture.ship()).toWorld(new ModelPoint(8.5, 14.0, 8.5)),
                radius,
                new ArrayList<>(List.of(surface)));
        fixture.driver().resolve();
        fixture.driver().commit();
        return fixture.hullCells() - fixture.survivingCount(CAPITAL_ARMOUR);
    }

    private enum Hull {
        /** A 16x16 plate of stone, one cell thick, with the hatch cut out: 255 cells. */
        STONE_PLATE,
        /** A 16x16 slab of capital armour three cells thick: 768 cells. */
        CAPITAL_ARMOUR_SLAB
    }

    /** The state of the DORSAL face the test fits, or none at all. */
    private record Face(boolean fitted, double charge, boolean enabled, boolean collapsed) {

        static Face full() {
            return new Face(true, ShieldTuning.defaults().perEmitterCapacityWattTicks(), true, false);
        }

        static Face holding(double charge) {
            return new Face(true, charge, true, false);
        }

        static Face fallen() {
            return new Face(true, 0.0, true, true);
        }

        static Face off() {
            return new Face(true, ShieldTuning.defaults().perEmitterCapacityWattTicks(), false, false);
        }

        static Face absent() {
            return new Face(false, 0.0, false, false);
        }
    }

    private static Fixture fixture(Hull hull, Face dorsal) {
        FakeShipWorld world = hull == Hull.STONE_PLATE ? FakeShipWorld.withOnePlateShip() : new FakeShipWorld();
        if (hull == Hull.CAPITAL_ARMOUR_SLAB) {
            Map<BlockCell, BlockTypeId> slab = new LinkedHashMap<>();
            for (int x = 0; x < 16; x++) {
                for (int y = 8; y < 11; y++) {
                    for (int z = 0; z < 16; z++) {
                        slab.put(new BlockCell(x, y, z), CAPITAL_ARMOUR);
                    }
                }
            }
            world.addShip(
                    new ShipFrame(
                            FakeShipWorld.OVERWORLD,
                            new ModelPoint(8, 8, 8),
                            new WorldPoint(1000, 70, 2000),
                            Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                            1.0),
                    new MassProperties(122_500.0, new ModelPoint(8, 9, 8)),
                    slab);
        }
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        ShieldSystem shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry,
                shields,
                allocation,
                topology,
                ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(),
                Optional.of(journal),
                Optional.empty());
        DamageEngine damage = new DamageEngine(
                world.directory(),
                world.state(),
                world.blocks(),
                registry,
                shields,
                shieldPower,
                ProductionMaterialCatalog.create(),
                DamageConfig.defaults(DamageTier.S),
                ProtectionPolicy.ALLOW_ALL,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                new BoundedInvalidationQueue(32),
                Optional.of(journal));
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        List<dev.voidcraft.model.damage.DamageRequest> submitted = new ArrayList<>();
        damage.addSubmitObserver((request, tick) -> submitted.add(request));
        world.suspend(ship);
        world.reload(ship);
        if (dorsal.fitted()) {
            fitDorsal(world, ship, registry, shields, dorsal);
        }
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
        DamageTickDriver driver = new DamageTickDriver(damage);
        driver.begin(world.tick());
        return new Fixture(world, ship, shields, driver, hull == Hull.STONE_PLATE ? 255 : 768, submitted);
    }

    /** One emitter on the plate's top face, and a DORSAL region in the state the test names. */
    private static void fitDorsal(
            FakeShipWorld world, ShipKey ship, ComponentRegistry registry, ShieldSystem shields, Face face) {
        var emitter = registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(1, 8, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        var bank = shields.snapshot(ship).orElseThrow();
        bank = shields.setEmitters(
                ship, bank.revision(), ShieldRegion.DORSAL, List.of(emitter.key())).orElseThrow();
        ShieldRegionState dorsal = bank.region(ShieldRegion.DORSAL);
        shields.replaceRegion(ship, bank.revision(), new ShieldRegionState(
                ShieldRegion.DORSAL,
                ShieldTuning.defaults().perEmitterCapacityWattTicks(),
                face.charge(),
                face.enabled(),
                face.collapsed(),
                dorsal.frequency(),
                dorsal.emitters(),
                dorsal.heat(),
                dorsal.overcharge(),
                dorsal.overchargeStress(),
                dorsal.tripTicksRemaining(),
                face.collapsed() ? ShieldTuning.defaults().collapseRecoveryTicks() : 0,
                dorsal.overchargeTargetPermille(),
                dorsal.targetFrequencyDeciGhz(),
                dorsal.modulationPhaseTicks(),
                dorsal.reinforcementPermille())).orElseThrow();
    }

    private record Fixture(
            FakeShipWorld world, ShipKey ship, ShieldSystem shields, DamageTickDriver driver, int hullCells,
            List<dev.voidcraft.model.damage.DamageRequest> submitted) {

        ExternalExplosionIngress ingress() {
            return new ExternalExplosionIngress(
                    world.locator(), world.state(), world.blocks(), driver, shields.fieldLookup());
        }

        ShipHandle handle() {
            return world.handleOf(ship);
        }

        WorldPoint targetWorldPoint() {
            return world.frameOf(ship).toWorld(TARGET.centreInModel());
        }

        WorldPoint exteriorOrigin(ShieldRegion region) {
            var geometry = shields.snapshot(ship).orElseThrow().geometry();
            ModelPoint entry = ShieldBubbleShape.around(geometry).surface(
                    region.outwardAxis().x(), region.outwardAxis().y(), region.outwardAxis().z());
            return world.frameOf(ship).toWorld(entry.plus(region.outwardAxis().scaled(2.0)));
        }

        double dorsalCharge() {
            return shields.snapshot(ship).orElseThrow().region(ShieldRegion.DORSAL).charge();
        }

        boolean dorsalCollapsed() {
            return shields.snapshot(ship).orElseThrow().region(ShieldRegion.DORSAL).collapsed();
        }

        double totalShieldCharge() {
            return shields.snapshot(ship).orElseThrow().regions().values().stream()
                    .mapToDouble(region -> region.charge())
                    .sum();
        }

        /** Hull cells that still sample as this block type. */
        int survivingCount(BlockTypeId type) {
            int surviving = 0;
            for (BlockCell cell : world.placedBlocks(ship).keySet()) {
                if (world.blocks().sample(handle(), cell).orElseThrow().type().equals(type)) {
                    surviving++;
                }
            }
            return surviving;
        }

        dev.voidcraft.model.block.BlockSample sampleTarget() {
            return world.blocks().sample(handle(), TARGET).orElseThrow();
        }
    }
}
