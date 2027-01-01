package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.weapon.personal.PersonalWeaponSystem;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.PersonnelCauses;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalShotRequest;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0149: a handheld shot is resolved by the rules a ship's beam follows. Every setting is physical, stun included:
 * it meets terrain, bodies and hulls with its own energy, and only a living body treats that energy differently.
 */
class PersonalWeaponSystemTest {

    private static final UUID SHOOTER = new UUID(1L, 2L);
    private static final Optional<DamageProvenance> PERSON = Optional.of(
            new DamageProvenance(new ActorKey(42L), Optional.empty(), Optional.empty()));

    private WeaponRaycastFixture blocks;
    private WeaponFireTestShipPorts ports;
    private DamageEngine damage;
    private ShieldSystem shields;
    private ShipHandle handle;
    private final List<DamageRequest> submitted = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(registry, shields, allocation, topology,
                ShieldTuning.defaults(), ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        blocks = new WeaponRaycastFixture();
        handle = new ShipHandle(blocks.ship().ship(), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(WeaponRaycastFixture.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN,
                Rotation.IDENTITY, 1.0);
        ports = new WeaponFireTestShipPorts(handle, frame);
        MaterialCatalog materials = new MaterialCatalog();
        materials.register(WeaponRaycastFixture.STONE, new dev.voidcraft.model.damage.MaterialProfile(
                new dev.voidcraft.model.damage.MaterialId("test", "armor"), 1024, 4096, 500,
                new BlockTypeId("voidcraft", "slag")));
        damage = new DamageEngine(ports, ports, blocks, registry, shields, shieldPower, materials,
                DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        damage.addSubmitObserver((request, tick) -> submitted.add(request));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 5})
    void aSingleTorpedoUsesFreeBudgetAndFinishesUnderPressure(int stride) {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        system.observeAx(report -> { }, () -> stride);
        var profile = dev.voidcraft.model.personal.AxProfile.developer(3);
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM).stress(profile, false));
        int limit = stride == 1 ? 135 : 590;
        for (int tick = 1; tick <= limit; tick++) {
            if (tick > 1) {
                shields.bindActiveFrames(ports, ports, new TickStamp(tick));
                damage.beginTick(new TickStamp(tick));
            }
            system.resolve();
            damage.resolveQueued();
            damage.commitResolved();
        }
        var unique = submitted.stream().map(h -> h.blastShell().orElseThrow()).distinct().toList();
        assertEquals(submitted.size(), unique.size());
        assertEquals(dev.voidcraft.model.damage.ExplosionVolume.ballCellCount(16),
                unique.stream().mapToLong(dev.voidcraft.model.damage.ExplosionVolume::shellCellCount).sum());
        assertEquals(profile.multiplier() * shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM)
                .shot().energyEu(), submitted.stream().mapToInt(h -> h.energy()).sum());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 2, 3})
    void oneDeveloperContactOpensABreachInArmoredPlate(int mode) {
        for (int y = -16; y <= 16; y++) {
            for (int z = -16; z <= 16; z++) {
                blocks.placeSolid(new BlockCell(3, y, z));
            }
        }
        var system = system();
        var profile = dev.voidcraft.model.personal.AxProfile.developer(mode);
        int initial = blocks.solidCount();
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM).stress(profile, false));
        for (int tick = 1; tick <= 210; tick++) {
            if (tick > 1) {
                shields.bindActiveFrames(ports, ports, new TickStamp(tick));
                damage.beginTick(new TickStamp(tick));
            }
            system.resolve();
            damage.resolveQueued();
            damage.commitResolved();
        }
        int removed = initial - blocks.solidCount();
        assertTrue(removed >= new int[] {45, 45, 250, 750}[mode], "plate removals " + removed);
        assertTrue(submitted.stream().allMatch(hit -> hit.provenance().equals(PERSON)));
    }

    @Test
    void maximumRayCrossesCrewAndReportsBothWallsOnceBeforeOpeningTheBreach() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        blocks.placeSolid(new BlockCell(9, 0, 0));
        var system = system();
        var reports = new ArrayList<dev.voidcraft.model.personal.AxReport>();
        system.observeAx(reports::add, () -> 1);
        var crew = new Bodies(5, 6) {
            @Override
            public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to,
                    PersonnelEffect effect, Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
                if (from.x() >= 5 || to.x() <= 5) return List.of();
                double entry = (5 - from.x()) / (to.x() - from.x());
                var body = new BodyInterception.Body(4L, entry, 6);
                return List.of(new BodyHit(body, new WorldPoint(5, .5, .5)));
            }
        };
        damage.useEntities(crew);
        var maximum = dev.voidcraft.model.personal.AxProfile.developer(0);
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM).stress(maximum, false));
        assertTrue(system.resolve().get(0).submitted());
        damage.resolveQueued();
        damage.commitResolved();
        assertEquals(List.of(6), ((Bodies) crew).struck);
        assertEquals(1, reports.size());
        assertEquals(2, reports.get(0).destroyed());
        assertTrue(reports.get(0).through());
        assertTrue(reports.get(0).depth() >= 6);
        shields.bindActiveFrames(ports, ports, new TickStamp(2L));
        damage.beginTick(new TickStamp(2L));
        system.resolve();
        assertTrue(submitted.stream().anyMatch(r -> r.kind() == dev.voidcraft.model.damage.DamageKind.BLAST));
    }

    @Test
    void stressIsBoundedAndOnlyChangesShipContact() {
        var maximum = dev.voidcraft.model.personal.AxProfile.preset(3, 0);
        assertEquals(25, maximum.cellsPerTick());
        assertEquals(100, maximum.withMode(1).cellsPerTick());
        assertEquals(250, maximum.withMode(2).cellsPerTick());
        assertEquals(20000, maximum.withMode(3).totalLimit());
        assertThrows(IllegalArgumentException.class, () -> maximum.withMode(4));
        assertThrows(IllegalArgumentException.class,
                () -> dev.voidcraft.model.personal.AxProfile.decode(new int[11]));
        assertEquals(maximum, dev.voidcraft.model.personal.AxProfile.decode(maximum.encode()));
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        var rifle = shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM);
        system.submit(rifle.stress(maximum, false));
        assertTrue(system.resolve().get(0).submitted());
        var hit = submitted.get(0);
        assertEquals(maximum.multiplier() * rifle.shot().energyEu(), hit.energy());
        assertEquals(dev.voidcraft.model.damage.DamageIngress.PRIMARY, hit.ingress());
        assertTrue(hit.maxTravelCells() <= maximum.cellsPerTick());
        assertEquals(rifle.provenance(), hit.provenance());
    }

    @Test
    void aColdScatterFanWaitsForTheFirstSimulationOutcome() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        var profile = dev.voidcraft.model.personal.AxProfile.developer(1);
        for (int i = 0; i < 5; i++) {
            system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.STANDARD).stress(profile, false));
        }
        assertEquals(5, system.resolve().stream().filter(outcome -> outcome.submitted()).count());
        system.resolve();
        assertEquals(1, submitted.size());
    }

    @Test
    void torpedoUsesPrimaryBandedBlastAndWaitsForRealOutcomes() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        var rifle = shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM);
        system.submit(rifle.stress(dev.voidcraft.model.personal.AxProfile.preset(3, 3), false));
        assertTrue(system.resolve().get(0).submitted());
        system.resolve();
        assertEquals(1, submitted.size());
        assertEquals(dev.voidcraft.model.damage.DamageKind.BLAST, submitted.get(0).kind());
        assertTrue(submitted.get(0).blastShell().isPresent());
        assertEquals(16, submitted.get(0).blastRadiusCells());
        assertEquals(dev.voidcraft.model.damage.DamageIngress.PRIMARY, submitted.get(0).ingress());
    }

    private PersonalWeaponSystem system() {
        PersonalWeaponSystem system = new PersonalWeaponSystem(damage, ports, blocks, new OneShip(), ShieldFieldLookup
                .none());
        shields.bindActiveFrames(ports, ports, new TickStamp(1L));
        damage.beginTick(new TickStamp(1L));
        return system;
    }

    private static PersonalShotRequest shot(PersonalWeaponFamily family, PersonalFireSetting setting) {
        PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(family);
        return new PersonalShotRequest(SHOOTER, 7, PERSON, WeaponRaycastFixture.OVERWORLD,
                new WorldPoint(-2.5, 0.5, 0.5), new WorldVector(1, 0, 0), family, setting,
                tuning.shot(setting).orElseThrow(), 1L);
    }

    @Test
    @DisplayName("a stun shot is a physical shot: it stops at a hull and is submitted with its own energy")
    void aStunShotMeetsTheHullWithItsEnergy() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        PersonalWeaponSystem system = system();
        system.submit(shot(PersonalWeaponFamily.PISTOL, PersonalFireSetting.STUN));
        PersonalShotOutcome outcome = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.HULL, outcome.end());
        assertTrue(outcome.submitted());
        assertEquals(1, submitted.size());
        DamageRequest request = submitted.get(0);
        assertEquals(4, request.energy());
        assertEquals(PersonnelEffect.STUN, PersonnelCauses.effectOf(request.causeRef()));
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.PHASER, request.shieldSource());
        assertTrue(request.provenance().orElseThrow().sourceShip().isEmpty(),
                "a person's shot names no source ship, so a boarder is judged as a person");
        assertEquals(PersonalWeaponSystem.PERSONAL_FREQUENCY_DECI_GHZ, request.attackerFrequencyDeciGhz());
        assertEquals(3.0, outcome.endpoint().x(), 1.0e-6);
    }

    @Test
    @DisplayName("a body in the way takes a stun shot as a dose and nothing reaches the hull behind it")
    void aBodyStopsAStunShot() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        PersonalWeaponSystem system = system();
        Bodies bodies = new Bodies(0.5, 12);
        system.useEntities(bodies);
        system.submit(shot(PersonalWeaponFamily.PISTOL, PersonalFireSetting.STUN));
        PersonalShotOutcome outcome = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.PERSONNEL, outcome.end());
        assertEquals(List.of(4), bodies.struck);
        assertEquals(PersonnelEffect.STUN, bodies.effect);
        assertTrue(submitted.isEmpty());
    }

    @Test
    @DisplayName("a rifle's maximum shot through a body it kills carries the rest on to the hull")
    void aLethalShotCarriesOnPastABodyItKills() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        PersonalWeaponSystem system = system();
        Bodies bodies = new Bodies(0.5, 10);
        system.useEntities(bodies);
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM));
        PersonalShotOutcome outcome = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.HULL, outcome.end());
        assertEquals(List.of(10), bodies.struck);
        assertTrue(outcome.firstBody().isPresent());
        assertTrue(outcome.firstBody().orElseThrow().x() < outcome.endpoint().x());
        assertEquals(12, submitted.get(0).energy());
    }

    @Test
    @DisplayName("terrain: a stun shot's 4 EU breaks glass and leaves stone, by the material's own resistance")
    void terrainIsDecidedByMaterial() {
        for (String material : List.of("glass", "stone")) {
            PersonalWeaponSystem system = system();
            Terrain terrain = new Terrain(material);
            system.useWorldBlocks(terrain);
            system.submit(shot(PersonalWeaponFamily.PISTOL, PersonalFireSetting.STUN));
            PersonalShotOutcome outcome = system.resolve().get(0);
            assertEquals(PersonalShotOutcome.End.TERRAIN, outcome.end());
            assertEquals("glass".equals(material) ? 1 : 0, terrain.broken, material);
        }
    }

    @Test
    @DisplayName("a shot that meets nothing is a miss and submits nothing")
    void aMissSubmitsNothing() {
        PersonalWeaponSystem system = system();
        system.submit(shot(PersonalWeaponFamily.PISTOL, PersonalFireSetting.STANDARD));
        PersonalShotOutcome outcome = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.MISS, outcome.end());
        assertFalse(outcome.hit());
        assertTrue(submitted.isEmpty());
    }

    /** One fixture ship, found by every box query. */
    private final class OneShip implements ShipLocatorPort {
        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            return Optional.empty();
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
            return Optional.empty();
        }

        @Override
        public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
            return ShipResult.of(List.of(handle));
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return 256.0;
        }
    }

    @Test
    void projectorGrazeCarriesExactlyTheRemainderOntoTheHull() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        var hits = new ArrayList<Integer>();
        system.useEntities(new Field(16, hits));
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM));
        var result = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.HULL, result.end());
        assertTrue(result.firstBody().isEmpty());
        assertEquals(List.of(16), hits);
        assertEquals(6, submitted.get(0).energy());
    }

    @Test
    void projectorBehindThePlateIsUntouched() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        var hits = new ArrayList<Integer>();
        system.useEntities(new Field(60, hits, 5.5));
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.STUN));
        assertEquals(PersonalShotOutcome.End.HULL, system.resolve().get(0).end());
        assertTrue(hits.isEmpty());
        assertEquals(8, submitted.get(0).energy());
    }

    @Test
    void projectorStopsStunWithoutPersonnelHit() {
        var system = system();
        var hits = new ArrayList<Integer>();
        system.useEntities(new Field(60, hits));
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.STUN));
        var result = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.SHIELD, result.end());
        assertEquals(0, result.bodies());
        assertEquals(List.of(8), hits);
        assertTrue(result.firstBody().isEmpty());
        assertTrue(submitted.isEmpty());
    }

    @Test
    void grazeOnAFreeSegmentCannotRefillTheNextSweep() {
        var system = system();
        var hits = new ArrayList<Integer>();
        system.useEntities(new Field(16, hits));
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM).playerAx());
        var result = system.resolve().get(0);
        assertEquals(PersonalShotOutcome.End.MISS, result.end());
        assertEquals(6, result.continuationEu());
        assertEquals(List.of(16), hits);
    }

    @Test
    void refusedCommitPassesTheFullEnergyToThePlate() {
        blocks.placeSolid(new BlockCell(3, 0, 0));
        var system = system();
        system.useEntities(new Field(60, new ArrayList<>()) {
            @Override
            public boolean commit(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
                    WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam, boolean ax) {
                return false;
            }
        });
        system.submit(shot(PersonalWeaponFamily.RIFLE, PersonalFireSetting.MAXIMUM));
        assertEquals(PersonalShotOutcome.End.HULL, system.resolve().get(0).end());
        assertEquals(22, submitted.get(0).energy());
    }

    private static class Field extends Bodies {
        private final List<Integer> paid;

        Field(int available, List<Integer> paid) {
            this(available, paid, .5);
        }

        Field(int available, List<Integer> paid, double at) {
            super(at, available);
            this.paid = paid;
        }

        @Override
        public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to, PersonnelEffect effect,
                Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
            var hit = super.bodiesOn(dimension, from, to, effect, shooter, provenance).get(0);
            var body = hit.body();
            var field = new BodyInterception.Contact(new UUID(1, 3), hit.point());
            return List.of(new BodyHit(new BodyInterception.Body(body.id(), body.entry(), body.capacity(),
                    Optional.of(field)), hit.point()));
        }

        @Override
        public boolean commit(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
                WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam, boolean ax) {
            assertTrue(share.body().field().isPresent());
            paid.add(share.absorbed());
            return true;
        }
    }

    /** One body on the +X line at a fixed entry. */
    private static class Bodies implements EntityImpactPort {
        private final double x;
        private final int capacity;
        private final List<Integer> struck = new ArrayList<>();
        private PersonnelEffect effect;

        Bodies(double x, int capacity) {
            this.x = x;
            this.capacity = capacity;
        }

        @Override
        public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to, PersonnelEffect effect,
                Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
            assertEquals(Optional.of(SHOOTER), shooter, "the shooter is never their own target");
            double entry = (x - from.x()) / (to.x() - from.x());
            return List.of(new BodyHit(new BodyInterception.Body(3L, entry, capacity), new WorldPoint(x, 0.5, 0.5)));
        }

        @Override
        public boolean strike(DimensionKey dimension, long bodyId, int energy, PersonnelEffect effect,
                WorldPoint from, Optional<DamageProvenance> provenance, boolean shipBeam) {
            assertFalse(shipBeam);
            this.effect = effect;
            struck.add(energy);
            return true;
        }
    }

    /** One world block at x = 1. */
    private static final class Terrain implements WorldBlockImpactPort {
        private final String material;
        private int broken;

        Terrain(String material) {
            this.material = material;
        }

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            double entry = (1.0 - from.x()) / (to.x() - from.x());
            return Optional.of(new Hit(new WorldPoint(1.0, 0.5, 0.5), entry, new BlockCell(1, 0, 0),
                    Optional.of(new BlockTypeId("minecraft", material)), true));
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            broken++;
            return true;
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            throw new AssertionError("a phaser does not explode terrain");
        }
    }
}
