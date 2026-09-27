package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponFireEvent;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #226: an energy weapon's shot strikes the first solid cell on its path on <em>any</em> ship,
 * through the real Ship API fake's locator, frames, and block reads.
 *
 * <p>Two ships. The shooter is a four-by-four deck with identity rotation, anchored at world
 * {@code (1000, 70, 2000)}, with a beam mount standing on it that faces ship-local {@code -X}. The
 * target is a wall two cells thick and five by five across, forty metres further along world
 * {@code -X}. The wall's two layers are what let a test tell the frames apart: the beam enters the
 * layer nearer the shooter first, and which ship-local layer that is depends on how the target is
 * rotated. Nothing in this class converts a coordinate by hand except to state the expected cell.
 */
class CrossHullBeamIntegrationTest {

    private static final BlockTypeId STONE = FakeShipWorld.STONE;

    /** The beam mount, ship-local to the shooter: standing on the deck at its west edge. */
    private static final BlockCell MOUNT = new BlockCell(0, 0, 1);

    /** Ship-local {@code -X} on the shooter, which is world {@code -X} under identity rotation. */
    private static final ModelVector WEST = new ModelVector(-1, 0, 0);

    /** Where the shooter's own hull stands in the shot's way when a test puts it there. */
    private static final BlockCell SHOOTER_OCCLUDER = new BlockCell(-2, 0, 1);

    private static final WorldPoint TARGET_ANCHOR = new WorldPoint(960, 70, 2000);
    private static final ModelPoint TARGET_MODEL_ANCHOR = new ModelPoint(0, 2, 2);

    @Test
    @DisplayName("a beam aimed at another ship strikes that ship's nearer layer and leaves the shooter intact")
    void aBeamStrikesTheOtherHull() {
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty());
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        // Identity: the beam runs along world -X at y=70.5, z=2001.5, which is the target's model
        // y=2.5, z=3.5, and it enters model x in [1, 2) before model x in [0, 1).
        BlockCell nearer = new BlockCell(1, 2, 3);
        BlockCell farther = new BlockCell(0, 2, 3);
        assertEquals(1, requests.size(), "one shot, one request");
        assertEquals(fixture.target(), requests.get(0).ship().ship(),
                "the request must name the ship the ray struck, not the one that fired it");
        assertEquals(nearer, fixture.struckCell(requests.get(0)),
                "the ray stops at the first solid cell, and the request is anchored in it");
        assertFalse(fixture.targetSolid(nearer), "the nearer layer must be struck");
        // Whatever penetrates on into the farther layer is the damage pipeline's business, not the
        // ray's: the ray's own answer is only which cell it met first.
        assertFalse(farther.equals(fixture.struckCell(requests.get(0))));
        assertTrue(fixture.shooterSolid(new BlockCell(0, -1, 1)), "the shooter's own deck is untouched");
    }

    @Test
    @DisplayName("a rotated target is walked in its own frame, so the other layer is the one struck")
    void aRotatedTargetIsWalkedInItsOwnFrame() {
        Fixture fixture = fixture(Rotation.ofAxisAngle(0, 1, 0, Math.PI), Optional.empty());
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        // Turned half a revolution about Y, model x and z both run against world x and z: world
        // x in (959, 960] is model x in [0, 1), and z = 2001.5 is model z = 0.5.
        assertEquals(1, requests.size());
        assertEquals(fixture.target(), requests.get(0).ship().ship());
        assertEquals(new BlockCell(0, 2, 0), fixture.struckCell(requests.get(0)),
                "the rotated target's model-x-0 layer now faces the shooter and must be struck first");
        assertFalse(fixture.targetSolid(new BlockCell(0, 2, 0)));
    }

    @Test
    @DisplayName("the shooter's own hull still occludes its own shot")
    void theShootersOwnHullStillOccludes() {
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty(), true);
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size());
        assertEquals(fixture.shooter(), requests.get(0).ship().ship(),
                "a shot that meets its own hull first strikes its own hull");
        assertFalse(fixture.shooterSolid(SHOOTER_OCCLUDER));
        assertTrue(fixture.targetSolid(new BlockCell(1, 2, 3)), "nothing reaches the other ship");
    }

    @Test
    @DisplayName("a target inside the shooter's own bounding box is still struck (review of #226)")
    void aTargetInsideTheShootersBoxIsStillStruck() {
        // One shooter block well off the ray stretches the shooter's box over the whole target. A
        // locator that names only the first ship holding a point then answered "the shooter" all
        // along the target, the sweep filtered the shooter out, and the beam went straight through.
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty(), List.of(new BlockCell(-45, 5, 5)));
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size());
        assertEquals(fixture.target(), requests.get(0).ship().ship());
        assertEquals(new BlockCell(1, 2, 3), fixture.struckCell(requests.get(0)));
    }

    @Test
    @DisplayName("another hull nearer than the shooter's own is the one struck")
    void aNearerForeignHullBeatsAFartherOwnHull() {
        // The shooter's own block stands on the ray ten metres beyond the target.
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty(), List.of(new BlockCell(-50, 0, 1)));
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size());
        assertEquals(fixture.target(), requests.get(0).ship().ship(),
                "the ray meets the other ship first, so the other ship is struck");
        assertTrue(fixture.shooterSolid(new BlockCell(-50, 0, 1)), "and the shooter's own block is untouched");
    }

    @Test
    @DisplayName("ships whose model spaces are far-off shipyards, as on Valkyrien Skies, still strike and are struck")
    void shipyardScaleModelSpaces() {
        // Issue #171's live run: on a real server each ship's model space is a shipyard tens of
        // millions of metres out, and every fixture here keeps it at the origin.
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty(), List.of(),
                new BlockCell(-28_669_958, 129, 12_290_043), new BlockCell(-28_665_856, 128, 12_290_047));
        // And a live server's residency: only the shipyard a hull occupies can be read. The beam's
        // own-hull walk leaves its hull within a cell, and the struck hull's damage ray walks its
        // whole budget out the far side; both used to refuse on the first unreadable cell.
        fixture.world().residentOnlyWithinHull(fixture.shooter());
        fixture.world().residentOnlyWithinHull(fixture.target());
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size());
        assertEquals(fixture.target(), requests.get(0).ship().ship());
        assertEquals(new BlockCell(1, 2, 3), fixture.struckCell(requests.get(0)));
        assertFalse(fixture.targetSolid(new BlockCell(1, 2, 3)), "and the hit commits against the struck cell");
    }

    @Test
    @DisplayName("the tracer ends at the struck face, in the shooter's own space")
    void theTracerEndsAtTheStruckFace() {
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty());
        ComponentRecord beam = fixture.readyBeam();

        fixture.fire(beam.key());
        fixture.resolveAndCommit();

        WeaponFireEvent event = fixture.fired().get(0);
        assertTrue(event.hit());
        assertEquals(fixture.shooter(), event.ship());
        // The target's model x=2 face is world x=962, which is the shooter's model x=-38.
        assertEquals(-38.0, event.endpointModel().x(), 1.0e-6);
        assertEquals(0.5, event.endpointModel().y(), 1.0e-6);
        assertEquals(1.5, event.endpointModel().z(), 1.0e-6);
    }

    @Test
    @DisplayName("the target's charged shield absorbs the shot, and frequency decides how much bypasses")
    void theTargetsShieldsAndFrequencyApply() {
        List<ShieldImpactEvent> impacts = new ArrayList<>();
        ShieldFailureEffectHook recording = new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };

        Fixture matched = fixture(Rotation.IDENTITY, Optional.of(recording));
        matched.chargeTargetShields(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ);
        matched.fire(matched.readyBeam().key());
        matched.resolveAndCommit();

        assertEquals(1, impacts.size(), "the struck ship's shield must record the impact");
        ShieldImpactEvent onFrequency = impacts.get(0);
        assertEquals(matched.target(), onFrequency.ship(),
                "the shield that reacts is the target's, not the shooter's");
        assertTrue(onFrequency.absorbedEnergy() > 0, "a charged region absorbs: " + onFrequency);
        assertTrue(onFrequency.bypassPermille() > 0,
                "a beam on the shield's own frequency bypasses part of it: " + onFrequency);

        impacts.clear();
        Fixture offFrequency = fixture(Rotation.IDENTITY, Optional.of(recording));
        offFrequency.chargeTargetShields(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ);
        offFrequency.fire(offFrequency.readyBeam().key());
        offFrequency.resolveAndCommit();

        assertEquals(1, impacts.size());
        assertEquals(0, impacts.get(0).bypassPermille(),
                "a beam far off the shield's frequency bypasses nothing: " + impacts.get(0));
        assertTrue(offFrequency.targetSolid(new BlockCell(1, 2, 3)),
                "a fully charged, mistuned shield holds the whole shot off the hull");
    }

    @Test
    @DisplayName("a charged field stops a beam whose line runs through a hole in the hull")
    void aChargedFieldStopsABeamDownAHoleInTheHull() {
        List<ShieldImpactEvent> impacts = new ArrayList<>();
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.of(recordingInto(impacts)));
        // Bore the beam's line clean through both layers of the wall: no block stands in its way.
        fixture.boreTargetLine();
        fixture.fitTargetEmitter(ShieldRegion.PORT);
        fixture.chargeTargetShields(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ);
        fixture.fire(fixture.readyBeam().key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size(), "the field is struck even though no block is");
        assertEquals(fixture.target(), requests.get(0).ship().ship());
        assertEquals(1, impacts.size(), "the target's shield records the strike");
        assertEquals(ShieldRegion.PORT, impacts.get(0).region(),
                "a beam travelling world -X enters the target's +X face, her port face");
        assertTrue(impacts.get(0).absorbedEnergy() > 0, "the charged face absorbs it: " + impacts.get(0));
        // The beam is drawn to the field, short of the wall's x=2 face at the shooter's x=-38.
        WeaponFireEvent event = fixture.fired().get(0);
        assertTrue(event.hit());
        assertTrue(event.endpointModel().x() > -38.0, "the tracer stops at the field: " + event.endpointModel());
        assertTrue(fixture.targetSolid(new BlockCell(1, 2, 2)), "nothing beside the hole is touched");
    }

    @Test
    @DisplayName("a face that is down stops nothing: a beam down a hole still passes through")
    void aDownedFaceLetsABeamThroughAHole() {
        List<ShieldImpactEvent> impacts = new ArrayList<>();
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.of(recordingInto(impacts)));
        fixture.boreTargetLine();
        fixture.fitTargetEmitter(ShieldRegion.PORT);
        fixture.collapseTargetShields();
        fixture.fire(fixture.readyBeam().key());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertTrue(requests.isEmpty(), "no field holds and no block stands on the line: " + requests);
        assertTrue(impacts.isEmpty());
        assertFalse(fixture.fired().get(0).hit(), "the beam goes on past the target");
    }

    private static ShieldFailureEffectHook recordingInto(List<ShieldImpactEvent> impacts) {
        return new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };
    }

    @Test
    @DisplayName("the struck crew reads the shooter as hostile through the real engine")
    void theStruckCrewReadsTheShooterAsHostile() {
        Fixture fixture = fixture(Rotation.IDENTITY, Optional.empty());
        fixture.automationActors().register(fixture.handle(fixture.shooter()), new ActorKey(81L));
        ComponentRecord beam = fixture.readyBeam();
        fixture.iff().refresh(fixture.world().tick());
        assertEquals(IffRelation.NEUTRAL, fixture.iff().assess(fixture.shooter(), fixture.target()),
                "nothing has happened yet");

        fixture.weapons().requestFireAutomation(WeaponCommandOrigin.SERVER,
                fixture.handle(fixture.shooter()), beam.key(), WEST, 1L, fixture.world().tick()).orElseThrow();
        fixture.resolveAndCommit();
        fixture.iff().refresh(fixture.world().tick());

        assertEquals(IffRelation.HOSTILE, fixture.iff().assess(fixture.shooter(), fixture.target()),
                "a beam that struck the target through the engine marks its shooter hostile");
        assertEquals(IffRelation.NEUTRAL, fixture.iff().assess(fixture.target(), fixture.shooter()),
                "and says nothing about the ship that was hit");
    }

    private static Fixture fixture(Rotation targetRotation, Optional<ShieldFailureEffectHook> shieldHook) {
        return fixture(targetRotation, shieldHook, List.of());
    }

    private static Fixture fixture(
            Rotation targetRotation, Optional<ShieldFailureEffectHook> shieldHook, boolean occluded) {
        return fixture(targetRotation, shieldHook, occluded ? List.of(SHOOTER_OCCLUDER) : List.of());
    }

    private static Fixture fixture(
            Rotation targetRotation, Optional<ShieldFailureEffectHook> shieldHook, List<BlockCell> extraShooterCells) {
        return fixture(targetRotation, shieldHook, extraShooterCells, new BlockCell(0, 0, 0), new BlockCell(0, 0, 0));
    }

    /**
     * The fixture with each ship's model space moved to a far-off yard, as a Valkyrien Skies ship's
     * is: every cell, the model anchor, and the centre of mass are offset by {@code shooterYard} or
     * {@code targetYard}, and nothing in world space moves.
     */
    private static Fixture fixture(
            Rotation targetRotation, Optional<ShieldFailureEffectHook> shieldHook, List<BlockCell> extraShooterCells,
            BlockCell shooterYard, BlockCell targetYard) {
        FakeShipWorld world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                deck.put(yard(shooterYard, new BlockCell(x, -1, z)), STONE);
            }
        }
        extraShooterCells.forEach(cell -> deck.put(yard(shooterYard, cell), STONE));
        ShipKey shooter = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, yard(shooterYard, new ModelPoint(0, 0, 0)),
                        new WorldPoint(1000, 70, 2000), Rotation.IDENTITY, 1.0),
                new MassProperties(20_000.0, yard(shooterYard, new ModelPoint(2, -0.5, 2))), deck);
        Map<BlockCell, BlockTypeId> wall = new LinkedHashMap<>();
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    wall.put(yard(targetYard, new BlockCell(x, y, z)), STONE);
                }
            }
        }
        ShipKey target = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, yard(targetYard, TARGET_MODEL_ANCHOR), TARGET_ANCHOR,
                        targetRotation, 1.0),
                new MassProperties(40_000.0, yard(targetYard, new ModelPoint(1, 2.5, 2.5))), wall);

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        // With the block port, as VoidcraftBootstrap composes it: each bank's field box fits its own
        // hull, which is what makes a hit on a hull far from its model origin classifiable at all.
        ShieldSystem shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), shieldHook);
        DamageEngine engine = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                new BoundedInvalidationQueue(32), Optional.of(journal));
        List<DamageRequest> submitted = new ArrayList<>();
        engine.addSubmitObserver((request, tick) -> submitted.add(request));
        IffAssessor iff = new IffAssessor(
                new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT),
                new LockRegistry(LockTuning.DEFAULT), new TargetDesignationRegistry(), Map::of,
                IffTuning.DEFAULTS);
        engine.addSubmitObserver(iff);
        ServerAutomationActors automationActors = new ServerAutomationActors(world.directory());
        List<WeaponFireEvent> fired = new ArrayList<>();
        WeaponSystem weapons = new WeaponSystem(
                registry, allocation, engine, world.state(), world.blocks(), world.locator(),
                Optional.of(fired::add), automationActors, shields.fieldLookup());
        registry.addListener(topology);
        registry.addListener(allocation);
        for (var listener : List.of(topology, allocation, shields, shieldPower, engine)) {
            world.lifecycle().addLifecycleListener(listener);
        }
        world.lifecycle().addLifecycleListener(automationActors);
        for (ShipKey ship : List.of(shooter, target)) {
            world.suspend(ship);
            world.reload(ship);
        }
        return new Fixture(world, shooter, target, registry, topology, allocation, shields, engine,
                weapons, automationActors, iff, submitted, fired, shooterYard, targetYard);
    }

    private static BlockCell yard(BlockCell yard, BlockCell cell) {
        return cell.offset(yard.x(), yard.y(), yard.z());
    }

    private static ModelPoint yard(BlockCell yard, ModelPoint point) {
        return new ModelPoint(point.x() + yard.x(), point.y() + yard.y(), point.z() + yard.z());
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey shooter,
            ShipKey target,
            ComponentRegistry registry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ShieldSystem shields,
            DamageEngine engine,
            WeaponSystem weapons,
            ServerAutomationActors automationActors,
            IffAssessor iff,
            List<DamageRequest> submitted,
            List<WeaponFireEvent> fired,
            BlockCell shooterYard,
            BlockCell targetYard) {

        ShipHandle handle(ShipKey ship) {
            return world.handleOf(ship);
        }

        /** A beam mount on the shooter's deck, facing ship-local -X, charged and ready. */
        ComponentRecord readyBeam() {
            registry.register(shooter, PowerTypes.GENERATOR,
                    new ComponentPlacement(yard(shooterYard, MOUNT.offset(1, 0, 0)), new ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 4000, 16, true)),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            ComponentRecord beam = registry.register(shooter, WeaponTypes.BEAM_MOUNT,
                    new ComponentPlacement(yard(shooterYard, MOUNT), WEST), new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new WeaponExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM,
                            ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, WeaponState.initial())),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            WeaponTuning tuning = WeaponTuning.beamDefaults();
            for (int attempt = 0; attempt < 1_000 && topology.dirty(shooter); attempt++) {
                topology.pumpTopology();
            }
            topology.pumpTopology();
            int ticks = tuning.capacitorCapacity() / tuning.chargeRateWattsPerTick() + 2;
            for (int i = 0; i < ticks; i++) {
                TickStamp stamp = world.tick();
                weapons.declareDemand(handle(shooter), stamp);
                topology.pumpTopology();
                allocation.solve(handle(shooter), stamp);
                weapons.solve(handle(shooter), stamp);
            }
            return beam;
        }

        void fire(ComponentKey beam) {
            weapons.requestFire(WeaponCommandOrigin.SERVER, handle(shooter), beam, WEST, 1L, world.tick())
                    .orElseThrow();
        }

        /** Every region of the target enabled and full, tuned to one frequency. */
        void chargeTargetShields(int frequencyDeciGhz) {
            ShieldBankSnapshot bank = shields.snapshot(target).orElseThrow();
            Map<ShieldRegion, ShieldRegionState> charged = new EnumMap<>(ShieldRegion.class);
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldRegionState current = bank.region(region);
                double capacity = 100_000.0;
                charged.put(region, new ShieldRegionState(
                        region, capacity, capacity, true, false, frequencyDeciGhz / 10.0, current.emitters(),
                        current.heat(), current.overcharge(), current.overchargeStress(), 0, 0,
                        current.overchargeTargetPermille(), frequencyDeciGhz, 0, 0));
            }
            shields.replaceRegions(target, bank.revision(), charged).orElseThrow();
        }

        /** P7 and P8 for one tick: bind frames, resolve the shooter's shots, commit the damage. */
        List<DamageRequest> resolveAndCommit() {
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
            weapons.resolveFire(handle(shooter), world.tick());
            engine.resolveQueued();
            engine.commitResolved();
            return List.copyOf(submitted);
        }

        /** The cell a request is anchored in, read back through the struck ship's own frame. */
        BlockCell struckCell(DamageRequest request) {
            BlockCell cell = world.frameOf(request.ship().ship()).toModel(request.impact()).containingCell();
            BlockCell yard = request.ship().ship().equals(target) ? targetYard : shooterYard;
            return cell.offset(-yard.x(), -yard.y(), -yard.z());
        }

        /** An emitter on the target, associated with one face as a fixture installs it. */
        void fitTargetEmitter(ShieldRegion region) {
            ComponentRecord emitter = registry.register(target, ShieldEmitterTypes.EMITTER,
                    new ComponentPlacement(yard(targetYard, new BlockCell(1, 4, 4)), new ModelVector(1, 0, 0)),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            ShieldBankSnapshot bank = shields.snapshot(target).orElseThrow();
            shields.setEmitters(target, bank.revision(), region, List.of(emitter.key())).orElseThrow();
        }

        /** Every face of the target down, as a collapse leaves it. */
        void collapseTargetShields() {
            ShieldBankSnapshot bank = shields.snapshot(target).orElseThrow();
            Map<ShieldRegion, ShieldRegionState> down = new EnumMap<>(ShieldRegion.class);
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldRegionState current = bank.region(region);
                down.put(region, new ShieldRegionState(
                        region, 1_000.0, 0.0, true, true, current.frequency(), current.emitters(),
                        current.heat(), current.overcharge(), current.overchargeStress(), 0, 200,
                        current.overchargeTargetPermille(), current.targetFrequencyDeciGhz(), 0, 0));
            }
            shields.replaceRegions(target, bank.revision(), down).orElseThrow();
        }

        /** Removes both wall cells on the beam's identity-rotation line, model y=2, z=3. */
        void boreTargetLine() {
            world.blocks().commit(new dev.voidcraft.model.block.BlockMutationPlan(handle(target),
                    new dev.voidcraft.model.block.PlanId(9_001L), List.of(
                            new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                                    yard(targetYard, new BlockCell(0, 2, 3))),
                            new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                                    yard(targetYard, new BlockCell(1, 2, 3)))))).orElseThrow();
        }

        boolean targetSolid(BlockCell cell) {
            return world.blocks().sample(handle(target), yard(targetYard, cell)).orElseThrow().solid();
        }

        boolean shooterSolid(BlockCell cell) {
            return world.blocks().sample(handle(shooter), yard(shooterYard, cell)).orElseThrow().solid();
        }
    }
}
