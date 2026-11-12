package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.NoForeignShips;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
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
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.PersonnelEffect;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link WeaponSystem#requestFire} (validation + synchronous resource commit) and
 * {@link WeaponSystem#resolveFire} (the P7 raycast into {@link DamageEngine#submit}). Whether a
 * submitted request actually mutates a block or shield is {@code WeaponFireIntegrationTest}'s job
 * (Task 9, in {@code voidcraft-adapter-fake}, against the real Ship API) — this suite proves this
 * class builds a well-formed request and calls the pipeline at the right time, not that the shared
 * damage pipeline works, which {@code DamageEngineIntegrationTest} already covers.
 */
class WeaponSystemFireTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    private ComponentRegistry registry;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private WeaponFireTestShipPorts ports;
    private WeaponRaycastFixture blocks;
    private DamageEngine damage;
    private WeaponSystem weapons;
    private ShipHandle handle;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());

        blocks = new WeaponRaycastFixture();
        handle = new ShipHandle(blocks.ship().ship(), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                WeaponRaycastFixture.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ports = new WeaponFireTestShipPorts(handle, frame);

        damage = new DamageEngine(
                ports, ports, blocks, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(64), Optional.empty());

        weapons = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
    }

    @Test
    @DisplayName("requestFire refuses a CLIENT origin")
    void requestFireRefusesClientOrigin() {
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.CLIENT, handle, weapon.key(), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
    }

    @Test
    @DisplayName("requestFire refuses an unknown weapon key")
    void requestFireRefusesUnknownWeapon() {
        ComponentRecord unrelated = registerBeam(FORWARD, readyBeamState());
        registry.remove(unrelated.key(), unrelated.ship(), unrelated.revision(), ComponentCause.FIXTURE, stamp());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, handle, unrelated.key(), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.WEAPON_UNKNOWN, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("requestFire refuses an inoperative weapon")
    void requestFireRefusesInoperativeWeapon() {
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        registry.update(
                weapon.key(), weapon.ship(), weapon.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, weapon.extension(), ComponentCause.DAMAGE, stamp());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.INOPERATIVE, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("requestFire refuses an out-of-arc aim for a spinal mount")
    void requestFireRefusesOutOfArcForSpinalMount() {
        ComponentRecord weapon = registerSpinal(FORWARD, readySpinalState());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, handle, weapon.key(), new ModelVector(0, 1, 0), 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.OUT_OF_ARC, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("requestFire accepts exact alignment for a spinal mount")
    void requestFireAcceptsExactAlignmentForSpinalMount() {
        ComponentRecord weapon = registerSpinal(FORWARD, readySpinalState());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp());

        assertTrue(result.isAvailable());
    }

    @Test
    @DisplayName("requestFire refuses without enough capacitor charge")
    void requestFireRefusesInsufficientCharge() {
        ComponentRecord weapon = registerBeam(FORWARD, WeaponState.initial());

        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp());

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.INSUFFICIENT_CHARGE, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("requestFire consumes capacitor charge and sets cooldown immediately, before resolveFire runs")
    void requestFireConsumesCapacitorAndSetsCooldownImmediately() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());

        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();

        WeaponExtension after = (WeaponExtension) registry.get(weapon.key(), weapon.ship())
                .orElseThrow().extension().orElseThrow();
        assertEquals(tuning.capacitorCapacity() - tuning.shotEnergyCost(), after.state().capacitorCharge());
        assertEquals(tuning.cooldownTicks(), after.state().cooldownRemainingTicks());
    }

    @Test
    @DisplayName("resolveFire submits a DamageRequest when the raycast finds a solid cell")
    void resolveFireSubmitsADamageRequestOnHit() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertEquals(1, submitted.size());
        assertTrue(submitted.get(0).isAvailable(), "a well-formed request against a bound frame must queue");
    }

    @Test
    @DisplayName("a shot whose fire command restarted at sequence 1 is not refused by the struck ship's watermark")
    void aShotAfterARestartIsNotRefusedAsAReplay() {
        // ADR-0055 D5: the struck ship's durable watermark already stands at 500, as it would after a
        // restart; the fire command's own counter is back at 1. The request must carry a sequence the
        // damage pipeline mints, not the command's.
        damage.state().enqueue(
                new DamageRequest(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5), new WorldPoint(0.5, 2.5, 0.5),
                        Optional.empty(), 1, 10,
                        dev.voidcraft.model.damage.DamageKind.RAY,
                        dev.voidcraft.model.damage.DamageIngress.PRIMARY, 0, 1, "before-restart", 500L),
                new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(0.5, 2.5, 0.5), Optional.empty(), stamp()).orElseThrow();
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertTrue(submitted.get(0).isAvailable(), "refused: " + submitted.get(0).fault());
        assertTrue(submitted.get(0).orElseThrow().request().sequence() > 500L);
    }

    @Test
    @DisplayName("an accepted request is reported to submit observers, and a refused one is not (Issue #224)")
    void submitObserversHearOnlyAcceptedRequests() {
        List<DamageRequest> heard = new ArrayList<>();
        List<TickStamp> when = new ArrayList<>();
        damage.addSubmitObserver((request, tick) -> {
            heard.add(request);
            when.add(tick);
        });
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertTrue(submitted.get(0).isAvailable());
        // This fixture's beam strikes its own hull with no provenance, which IffAssessor ignores; the
        // cross-hull cases are ProjectileSystemTest's and CrossHullBeamIntegrationTest's. What is
        // proved here is the hook's contract.
        assertEquals(1, heard.size(), "an accepted request is reported, whatever a shield later does to it");
        assertEquals(stamp(), when.get(0));
        assertFalse(damage.submit(DamageOrigin.CLIENT, heard.get(0)).isAvailable());
        assertEquals(1, heard.size(), "a refused request attacked nobody and must not be reported");
    }

    @Test
    @DisplayName("resolveFire submits nothing for a weapon destroyed after requestFire queued it")
    void resolveFireSkipsAWeaponDestroyedBetweenRequestAndResolve() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        ComponentRecord afterRequest = registry.get(weapon.key(), weapon.ship()).orElseThrow();
        registry.update(
                weapon.key(), weapon.ship(), afterRequest.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, afterRequest.extension(),
                ComponentCause.DAMAGE, stamp());
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertTrue(submitted.isEmpty(), "a weapon destroyed before P7 must not land the shot it queued in P3");
    }

    @Test
    @DisplayName("resolveFire discards a shot queued by a retired ship incarnation")
    void resolveFireDiscardsShotFromRetiredShipIncarnation() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp())
                .orElseThrow();
        ShipHandle successor = new ShipHandle(handle.ship(), handle.epoch().next());
        ports.advanceTo(successor);
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(successor, stamp());

        assertTrue(submitted.isEmpty(), "a successor incarnation must not resolve its predecessor's shot");
    }

    @Test
    @DisplayName("resolveFire submits nothing when nothing is in the weapon's path")
    void resolveFireSubmitsNothingOnMiss() {
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertTrue(submitted.isEmpty());
    }

    @Test
    @DisplayName("a world block in front of own hull stops a beam at the block and reports the world hit")
    void worldBlockBeforeOwnHullStopsBeam() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        WorldBlocks world = new WorldBlocks(hit(3.0, "stone", true));
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        List<WeaponFireEvent> effects = new ArrayList<>();
        WeaponSystem observed = new WeaponSystem(registry, allocation, damage, ports, blocks,
                NoForeignShips.INSTANCE, Optional.of(effects::add));
        observed.useWorldBlocks(world);
        observed.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        observed.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        assertTrue(observed.resolveFire(handle, stamp()).isEmpty(), "world terrain is not a ship damage request");
        assertEquals(WeaponShotObserver.End.WORLD_BLOCK, shots.get(0).end());
        assertTrue(shots.get(0).struck().isEmpty());
        assertEquals(1, world.breakAttempts);
        assertEquals(new ModelPoint(3.0, 0.5, 0.5), effects.get(0).endpointModel());
        assertTrue(effects.get(0).hit());
    }

    @Test
    @DisplayName("an own-hull boundary wins over a world block a fraction behind it")
    void ownHullBoundaryWinsBeforeLaterWorldBlock() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        WorldBlocks world = new WorldBlocks(hit(5.00005, "stone", true));
        weapons.useWorldBlocks(world);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        weapons.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        weapons.resolveFire(handle, stamp());

        assertEquals(WeaponShotObserver.End.OWN_HULL, shots.get(0).end());
        assertEquals(0, world.breakAttempts);
    }

    @Test
    @DisplayName("a resistant world block stops a beam without accumulating partial damage")
    void resistantWorldBlockStopsBeamWithoutBreaking() {
        WorldBlocks world = new WorldBlocks(hit(3.0, "voidcraft:capital_armor", true));
        weapons.useWorldBlocks(world);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        weapons.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        assertTrue(weapons.resolveFire(handle, stamp()).isEmpty());
        assertEquals(WeaponShotObserver.End.WORLD_BLOCK, shots.get(0).end());
        assertEquals(0, world.breakAttempts);
    }

    @Test
    @DisplayName("a world block at the beam's range endpoint still receives the shot")
    void worldBlockAtRangeEndpointIsNotMissed() {
        WorldBlocks world = new WorldBlocks(hit(128.5, "stone", true));
        weapons.useWorldBlocks(world);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        weapons.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        weapons.resolveFire(handle, stamp());

        assertEquals(WeaponShotObserver.End.WORLD_BLOCK, shots.get(0).end());
    }

    @Test
    @DisplayName("an unbreakable world block stops even a spinal shot without mutation")
    void unbreakableWorldBlockStopsSpinalWithoutBreaking() {
        WorldBlocks world = new WorldBlocks(hit(3.0, "stone", false));
        weapons.useWorldBlocks(world);
        ComponentRecord weapon = registerSpinal(FORWARD, readySpinalState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        assertTrue(weapons.resolveFire(handle, stamp()).isEmpty());
        assertEquals(0, world.breakAttempts);
    }

    private static WorldBlockImpactPort.Hit hit(double x, String path, boolean breakable) {
        String namespace = path.contains(":") ? path.substring(0, path.indexOf(':')) : "minecraft";
        String name = path.contains(":") ? path.substring(path.indexOf(':') + 1) : path;
        return new WorldBlockImpactPort.Hit(new WorldPoint(x, 0.5, 0.5),
                0.0, new BlockCell((int) x, 0, 0), Optional.of(new BlockTypeId(namespace, name)), breakable);
    }

    private static final class WorldBlocks implements WorldBlockImpactPort {
        private final Hit hit;
        private int breakAttempts;

        private WorldBlocks(Hit hit) {
            this.hit = hit;
        }

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            double entry = (hit.point().x() - from.x()) / (to.x() - from.x());
            return Optional.of(new Hit(hit.point(), entry, hit.cell(), hit.blockType(), hit.breakable()));
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            breakAttempts++;
            return true;
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
            throw new AssertionError("energy weapons do not explode terrain");
        }
    }

    @Test
    @DisplayName("resolveFire notifies the fire hook with the beam's origin and hit endpoint")
    void resolveFireNotifiesHookOnHit() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        List<WeaponFireEvent> firedEvents = new ArrayList<>();
        WeaponSystem hooked = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.of(firedEvents::add));
        hooked.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp())
                .orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        hooked.resolveFire(handle, stamp());

        assertEquals(1, firedEvents.size());
        WeaponFireEvent event = firedEvents.get(0);
        assertEquals(handle.ship(), event.ship());
        assertEquals(weapon.key(), event.weapon());
        assertEquals(WeaponKind.BEAM, event.kind());
        ModelPoint origin = weapon.placement().cell().centreInModel();
        assertEquals(origin, event.originModel());
        assertTrue(event.hit());
        assertEquals(1L, event.sequence());
        WeaponRaycast.Hit expected = WeaponRaycast.cast(
                blocks, handle, ports.frameOf(handle).orElseThrow(), origin, FORWARD,
                WeaponTuning.beamDefaults().maxRangeCells()).orElseThrow();
        assertEquals(expected.localImpact(), event.endpointModel());
    }

    @Test
    @DisplayName("resolveFire notifies the fire hook with a max-range endpoint on a miss")
    void resolveFireNotifiesHookOnMiss() {
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        List<WeaponFireEvent> firedEvents = new ArrayList<>();
        WeaponSystem hooked = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.of(firedEvents::add));
        hooked.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp())
                .orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        hooked.resolveFire(handle, stamp());

        assertEquals(1, firedEvents.size());
        WeaponFireEvent event = firedEvents.get(0);
        assertFalse(event.hit());
        ModelPoint origin = weapon.placement().cell().centreInModel();
        ModelPoint expectedEndpoint =
                origin.plus(FORWARD.scaled(WeaponTuning.beamDefaults().maxRangeCells()));
        assertEquals(expectedEndpoint, event.endpointModel());
    }

    @Test
    @DisplayName("resolveFire swallows a throwing fire hook and still submits the DamageRequest")
    void resolveFireSwallowsThrowingHook() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        WeaponSystem hooked = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE,
                Optional.of(event -> {
                    throw new IllegalStateException("boom");
                }));
        hooked.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp())
                .orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = hooked.resolveFire(handle, stamp());

        assertEquals(1, submitted.size());
        assertTrue(submitted.get(0).isAvailable());
    }

    @Test
    @DisplayName("ADR-0149: a body on the line takes what would kill it and the rest strikes the hull behind it")
    void aBodyOnTheLineTakesItsShareAndTheRestGoesOn() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        Bodies bodies = new Bodies(3.0, 34);
        weapons.useEntities(bodies);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        weapons.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertEquals(List.of(34), bodies.struck);
        assertEquals(WeaponTuning.beamDefaults().shotEnergyCost() - 34,
                submitted.get(0).orElseThrow().request().energy());
        assertEquals(WeaponShotObserver.End.OWN_HULL, shots.get(0).end());
    }

    @Test
    @DisplayName("ADR-0149: a body that stops the whole shot ends the beam there and nothing else is struck")
    void aBodyThatStopsTheShotEndsTheBeam() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        Bodies bodies = new Bodies(3.0, 100_000);
        List<WeaponFireEvent> effects = new ArrayList<>();
        WeaponSystem observed = new WeaponSystem(registry, allocation, damage, ports, blocks,
                NoForeignShips.INSTANCE, Optional.of(effects::add));
        observed.useEntities(bodies);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        observed.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        observed.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        assertTrue(observed.resolveFire(handle, stamp()).isEmpty());
        assertEquals(List.of(WeaponTuning.beamDefaults().shotEnergyCost()), bodies.struck);
        assertEquals(WeaponShotObserver.End.PERSONNEL, shots.get(0).end());
        assertTrue(effects.get(0).hit());
        assertEquals(3.0, effects.get(0).endpointModel().x(), 1.0e-6);
    }

    @Test
    @DisplayName("ADR-0149: a body behind the first hull the beam meets is not reached from outside")
    void aBodyBehindTheHullIsNotReached() {
        blocks.placeSolid(new BlockCell(5, 0, 0));
        Bodies bodies = new Bodies(7.0, 34);
        weapons.useEntities(bodies);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        List<DamageResult<QueuedDamage>> submitted = weapons.resolveFire(handle, stamp());

        assertTrue(bodies.struck.isEmpty());
        assertEquals(WeaponTuning.beamDefaults().shotEnergyCost(), submitted.get(0).orElseThrow().request().energy());
    }

    @Test
    @DisplayName("ADR-0149: a body in front of a world block shares the shot before the block is tested")
    void aBodyInFrontOfTerrainTakesItsShareFirst() {
        WorldBlocks world = new WorldBlocks(hit(6.0, "voidcraft:capital_armor", true));
        Bodies bodies = new Bodies(3.0, 240);
        weapons.useWorldBlocks(world);
        weapons.useEntities(bodies);
        List<WeaponShotObserver.Shot> shots = new ArrayList<>();
        weapons.addShotObserver(shots::add);
        ComponentRecord weapon = registerBeam(FORWARD, readyBeamState());
        weapons.requestFire(WeaponCommandOrigin.SERVER, handle, weapon.key(), FORWARD, 1L, stamp()).orElseThrow();
        shields.bindActiveFrames(ports, ports, stamp());
        damage.beginTick(stamp());

        weapons.resolveFire(handle, stamp());

        assertEquals(List.of(240), bodies.struck);
        assertEquals(WeaponShotObserver.End.WORLD_BLOCK, shots.get(0).end());
    }

    /** One body on the +X line at a fixed x, with a fixed capacity. */
    private static final class Bodies implements EntityImpactPort {
        private final double x;
        private final int capacity;
        private final List<Integer> struck = new ArrayList<>();

        private Bodies(double x, int capacity) {
            this.x = x;
            this.capacity = capacity;
        }

        @Override
        public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to,
                PersonnelEffect effect, Optional<java.util.UUID> shooter, Optional<DamageProvenance> provenance) {
            double entry = (x - from.x()) / (to.x() - from.x());
            if (entry < 0.0 || entry > 1.0) {
                return List.of();
            }
            return List.of(new BodyHit(new BodyInterception.Body(7L, entry, capacity), new WorldPoint(x, 0.5, 0.5)));
        }

        @Override
        public boolean strike(DimensionKey dimension, long bodyId, int energy, PersonnelEffect effect,
                WorldPoint from, Optional<DamageProvenance> provenance, boolean shipBeam) {
            assertTrue(shipBeam);
            assertEquals(PersonnelEffect.LETHAL, effect);
            struck.add(energy);
            return true;
        }
    }

    private ComponentRecord registerBeam(ModelVector forward, WeaponState state) {
        return registerWeapon(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, forward, state);
    }

    private ComponentRecord registerSpinal(ModelVector forward, WeaponState state) {
        return registerWeapon(WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, forward, state);
    }

    private ComponentRecord registerWeapon(
            ComponentTypeId type, WeaponKind kind, ModelVector forward, WeaponState state) {
        WeaponExtension extension = new WeaponExtension(type, kind, 500, state);
        return registry.register(
                blocks.ship().ship(),
                type,
                new ComponentPlacement(ModelPoint.ORIGIN.containingCell(), forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private static WeaponState readyBeamState() {
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private static WeaponState readySpinalState() {
        WeaponTuning tuning = WeaponTuning.spinalDefaults();
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private TickStamp stamp() {
        return new TickStamp(1L);
    }
}
