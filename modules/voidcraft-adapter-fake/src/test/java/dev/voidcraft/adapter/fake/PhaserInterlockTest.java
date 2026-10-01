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
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.OwnHullInterlock;
import dev.voidcraft.domain.weapon.OwnHullLine;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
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
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): the own-hull interlock, against real hulls through the Ship API fake.
 *
 * <p>The geometry is {@code CrossHullBeamIntegrationTest}'s: a four-by-four deck at world
 * {@code (1000, 70, 2000)} with a mount standing at its west edge facing ship-local {@code -X}, and a
 * two-cell wall forty metres further west on another ship. A test that wants the shooter's own hull
 * in the way puts one block two cells west of the mount, on the line.
 */
class PhaserInterlockTest {

    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final BlockCell MOUNT = new BlockCell(0, 0, 1);
    private static final ModelVector WEST = new ModelVector(-1, 0, 0);
    private static final BlockCell OCCLUDER = new BlockCell(-2, 0, 1);

    @Test
    @DisplayName("a phaser array whose line meets its own hull is refused OWN_HULL_IN_LINE; nothing is spent or struck")
    void aPhaserIntoItsOwnHullIsRefused() {
        Fixture fixture = fixture(List.of(OCCLUDER));
        ComponentRecord phaser = fixture.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);
        int chargeBefore = fixture.charge(phaser.key());

        WeaponResult<Void> result = fixture.fire(phaser.key(), WEST, OwnHullInterlock.OFF);

        assertFalse(result.isAvailable(), "a phaser is interlocked whatever the caller asked");
        assertEquals(WeaponFaultCode.OWN_HULL_IN_LINE, result.fault().orElseThrow().code());
        assertEquals(chargeBefore, fixture.charge(phaser.key()), "a refused shot spends nothing");
        assertTrue(fixture.resolveAndCommit().isEmpty(), "nothing was queued, so nothing is submitted");
        assertTrue(fixture.shooterSolid(OCCLUDER), "the ship's own block is untouched");
    }

    @Test
    @DisplayName("a phaser array with a clear line strikes the other ship")
    void aClearPhaserLineStrikesTheOtherShip() {
        Fixture fixture = fixture(List.of());
        ComponentRecord phaser = fixture.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);

        assertTrue(fixture.fire(phaser.key(), WEST, OwnHullInterlock.OFF).isAvailable());
        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertEquals(1, requests.size());
        assertEquals(fixture.target(), requests.get(0).ship().ship(), "the clear shot lands on the other hull");
    }

    @Test
    @DisplayName("a phaser array aims anywhere inside its class arc, and nowhere outside it")
    void theArcIsTheClasses() {
        Fixture fixture = fixture(List.of());
        ComponentRecord phaser = fixture.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);
        // 70 degrees off its facing, inside a standard array's 75 (ADR-0090): fires.
        ModelVector inside = new ModelVector(-Math.cos(Math.toRadians(70)), 0, Math.sin(Math.toRadians(70)));
        assertTrue(fixture.fire(phaser.key(), inside, OwnHullInterlock.OFF).isAvailable());
        fixture.resolveAndCommit();

        Fixture wide = fixture(List.of());
        ComponentRecord other = wide.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);
        // 80 degrees: outside the standard arc.
        ModelVector outside = new ModelVector(-Math.cos(Math.toRadians(80)), 0, Math.sin(Math.toRadians(80)));
        WeaponResult<Void> refused = wide.fire(other.key(), outside, OwnHullInterlock.OFF);
        assertEquals(WeaponFaultCode.OUT_OF_ARC, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an array facing into its own deck cannot fire at all; the deck is its own hull")
    void anArrayFacingIntoItsDeckIsRefused() {
        Fixture fixture = fixture(List.of());
        ComponentRecord ventral = fixture.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY,
                new ModelVector(0, -1, 0), new BlockCell(1, 0, 1));

        WeaponResult<Void> result = fixture.fire(ventral.key(), new ModelVector(0, -1, 0), OwnHullInterlock.OFF);

        assertEquals(WeaponFaultCode.OWN_HULL_IN_LINE, result.fault().orElseThrow().code());
        assertTrue(fixture.shooterSolid(new BlockCell(1, -1, 1)), "the deck under it stands");
    }

    @Test
    @DisplayName("ADR-0067 unchanged: a turret still strikes its own hull on single fire; a bank-fire request does not")
    void aTurretIsOnlyInterlockedWhenAsked() {
        Fixture unguarded = fixture(List.of(OCCLUDER));
        ComponentRecord beam = unguarded.readyMount(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, WEST);
        assertTrue(unguarded.fire(beam.key(), WEST, OwnHullInterlock.OFF).isAvailable());
        List<DamageRequest> requests = unguarded.resolveAndCommit();
        assertEquals(1, requests.size());
        assertEquals(unguarded.shooter(), requests.get(0).ship().ship(), "the turret strikes its own hull, as before");

        Fixture guarded = fixture(List.of(OCCLUDER));
        ComponentRecord banked = guarded.readyMount(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, WEST);
        WeaponResult<Void> refused = guarded.fire(banked.key(), WEST, OwnHullInterlock.ENFORCED);
        assertEquals(WeaponFaultCode.OWN_HULL_IN_LINE, refused.fault().orElseThrow().code());
        assertTrue(guarded.shooterSolid(OCCLUDER));
    }

    @Test
    @DisplayName("a block that appears on a clear line after the shot was queued is still never struck")
    void theResolutionGuardHolds() {
        Fixture fixture = fixture(List.of());
        ComponentRecord phaser = fixture.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);
        assertTrue(fixture.fire(phaser.key(), WEST, OwnHullInterlock.OFF).isAvailable());
        // Between the queue-time trace and P7, the ship's own hull grows onto the line.
        fixture.world().authorBlockChange(fixture.shooter(),
                new BlockMutation.SetBlock(OCCLUDER, STONE, Optional.empty()));

        List<DamageRequest> requests = fixture.resolveAndCommit();

        assertTrue(requests.isEmpty(), "an interlocked shot submits nothing against its own hull: " + requests);
        assertEquals(List.of(WeaponShotObserver.End.INTERLOCKED), fixture.ends());
        assertTrue(fixture.shooterSolid(OCCLUDER));
    }

    @Test
    @DisplayName("the verdict a planner reads is the trace the interlock runs")
    void theLineOfFireVerdict() {
        Fixture blocked = fixture(List.of(OCCLUDER));
        ComponentRecord phaser = blocked.readyMount(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, WEST);
        assertEquals(OwnHullLine.Verdict.OWN_HULL,
                blocked.weapons().lineOfFire(blocked.handle(blocked.shooter()), phaser, WEST));
        assertEquals(OwnHullLine.Verdict.CLEAR, blocked.weapons().lineOfFire(
                blocked.handle(blocked.shooter()), phaser, new ModelVector(-1, 0, 0.6)));
    }

    // ------------------------------------------------------------------------------ fixture

    private static Fixture fixture(List<BlockCell> extraShooterCells) {
        FakeShipWorld world = new FakeShipWorld();
        Map<BlockCell, BlockTypeId> deck = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                deck.put(new BlockCell(x, -1, z), STONE);
            }
        }
        extraShooterCells.forEach(cell -> deck.put(cell, STONE));
        ShipKey shooter = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(0, 0, 0), new WorldPoint(1000, 70, 2000),
                        Rotation.IDENTITY, 1.0),
                new MassProperties(20_000.0, new ModelPoint(2, -0.5, 2)), deck);
        Map<BlockCell, BlockTypeId> wall = new LinkedHashMap<>();
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    wall.put(new BlockCell(x, y, z), STONE);
                }
            }
        }
        ShipKey target = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, new ModelPoint(0, 2, 2), new WorldPoint(960, 70, 2000),
                        Rotation.IDENTITY, 1.0),
                new MassProperties(40_000.0, new ModelPoint(1, 2.5, 2.5)), wall);

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        ShieldSystem shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        DamageEngine engine = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                new BoundedInvalidationQueue(32), Optional.of(journal));
        List<DamageRequest> submitted = new ArrayList<>();
        engine.addSubmitObserver((request, tick) -> submitted.add(request));
        ServerAutomationActors automationActors = new ServerAutomationActors(world.directory());
        WeaponSystem weapons = new WeaponSystem(
                registry, allocation, engine, world.state(), world.blocks(), world.locator(),
                Optional.empty(), automationActors, shields.fieldLookup());
        List<WeaponShotObserver.End> ends = new ArrayList<>();
        weapons.addShotObserver(shot -> ends.add(shot.end()));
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
        return new Fixture(world, shooter, target, registry, topology, allocation, shields, engine, weapons,
                submitted, ends);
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
            List<DamageRequest> submitted,
            List<WeaponShotObserver.End> ends) {

        ShipHandle handle(ShipKey ship) {
            return world.handleOf(ship);
        }

        ComponentRecord readyMount(ComponentTypeId type, WeaponKind kind, ModelVector facing) {
            return readyMount(type, kind, facing, MOUNT);
        }

        /** A mount of one kind on the shooter's deck, facing one way, charged and ready. */
        ComponentRecord readyMount(ComponentTypeId type, WeaponKind kind, ModelVector facing, BlockCell cell) {
            registry.register(shooter, PowerTypes.GENERATOR,
                    new ComponentPlacement(cell.offset(1, 0, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 4000, 16, true)),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            ComponentRecord mount = registry.register(shooter, type,
                    new ComponentPlacement(cell, facing), new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new WeaponExtension(type, kind, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                            WeaponState.initial())),
                    ComponentCause.FIXTURE, world.tick()).orElseThrow();
            WeaponTuning tuning = WeaponTuning.forKind(kind);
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
            ComponentRecord charged = registry.get(mount.key(), shooter).orElseThrow();
            assertEquals(tuning.capacitorCapacity(),
                    ((WeaponExtension) charged.extension().orElseThrow()).state().capacitorCharge(),
                    "the fixture's mount is fully charged");
            return charged;
        }

        int charge(ComponentKey mount) {
            return ((WeaponExtension) registry.get(mount, shooter).orElseThrow().extension().orElseThrow())
                    .state().capacitorCharge();
        }

        WeaponResult<Void> fire(ComponentKey mount, ModelVector aim, OwnHullInterlock interlock) {
            return weapons.requestFire(WeaponCommandOrigin.SERVER, handle(shooter), mount, aim,
                    1L, world.tick(), interlock);
        }

        List<DamageRequest> resolveAndCommit() {
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
            weapons.resolveFire(handle(shooter), world.tick());
            engine.resolveQueued();
            engine.commitResolved();
            return List.copyOf(submitted);
        }

        boolean shooterSolid(BlockCell cell) {
            return world.blocks().sample(handle(shooter), cell).orElseThrow().solid();
        }
    }
}
