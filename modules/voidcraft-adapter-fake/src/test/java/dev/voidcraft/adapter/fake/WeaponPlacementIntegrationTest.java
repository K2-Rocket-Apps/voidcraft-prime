package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #132 end to end through the fake Ship API: a placed beam or spinal mount block becomes a
 * fireable weapon, oriented by its facing, that draws power, charges, and — through the unmodified
 * production pipeline {@code WeaponFireIntegrationTest} already proves — damages a real block on a
 * target. Mirrors {@code ThrusterPlacementIntegrationTest}'s shape.
 */
class WeaponPlacementIntegrationTest {

    private static final BlockCell MOUNT_CELL = new BlockCell(-10, 8, 0);
    private static final BlockCell TARGET = new BlockCell(0, 8, 0);
    private static final ModelVector TOWARD_TARGET = new ModelVector(1, 0, 0);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private DamageEngine engine;
    private WeaponSystem weapons;
    private IncrementalComponentDiscovery discovery;
    private long plan = 500L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        shields = new ShieldSystem(registry, Optional.of(journal));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        BoundedInvalidationQueue invalidations = new BoundedInvalidationQueue(32);
        engine = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                invalidations, Optional.of(journal));
        weapons = new WeaponSystem(
                registry, allocation, engine, world.state(), world.blocks(), world.locator(),
                Optional.empty(), new ServerAutomationActors(world.directory()));
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(engine);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        WeaponDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
        engine.beginTick(world.tick());
    }

    @Test
    @DisplayName("placing a beam mount authors a weapon whose forward axis is the block's facing")
    void placingAuthorsAWeaponOrientedByItsFacing() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        drainDiscovery();

        ComponentRecord authored = onlyWeapon();
        assertEquals(WeaponTypes.BEAM_MOUNT, authored.typeId());
        assertEquals(MOUNT_CELL, authored.placement().cell());
        assertEquals(new ModelVector(1, 0, 0), authored.placement().forward(),
                "a mount facing east must aim toward +X, the facing itself");
        WeaponExtension extension = extensionOf(authored.key());
        assertEquals(WeaponKind.BEAM, extension.kind());
        assertEquals(WeaponDiscoveryRules.DEFAULT_FREQUENCY_DECI_GHZ, extension.frequencyDeciGhz());
    }

    @Test
    @DisplayName("every facing produces a distinct forward axis for a placed mount")
    void everyFacingProducesADifferentAxis() {
        for (BlockFacing facing : BlockFacing.values()) {
            place(WeaponTypes.SPINAL_MOUNT_BLOCK, facing);
            ComponentRecord authored = onlyWeapon();
            assertEquals(new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ()),
                    authored.placement().forward());
            commit(new BlockMutation.RemoveBlock(MOUNT_CELL));
            drainDiscovery();
        }
    }

    @Test
    @DisplayName("a mount block with no facing authors nothing rather than a guessed axis")
    void aMountWithNoFacingIsRefused() {
        commit(new BlockMutation.SetBlock(MOUNT_CELL, WeaponTypes.BEAM_MOUNT_BLOCK));
        drainDiscovery();

        assertTrue(registry.byCapability(key, WeaponTypes.WEAPON_MOUNT).isEmpty());
        assertTrue(discovery.refusedSamples(key) > 0);
    }

    @Test
    @DisplayName("rotating a placed mount re-authors it with the new axis")
    void rotatingChangesTheAuthoredAxis() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.NORTH);
        ComponentRecord before = onlyWeapon();

        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.UP);
        ComponentRecord after = onlyWeapon();

        assertEquals(new ModelVector(0, 1, 0), after.placement().forward());
        assertNotEquals(before.key(), after.key(), "placement is immutable; a rotation is a new component");
        assertEquals(1, registry.byCapability(key, WeaponTypes.WEAPON_MOUNT).size());
    }

    @Test
    @DisplayName("breaking a mount removes its component and stops it from being commandable")
    void breakingRemovesTheWeapon() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        ComponentRecord weapon = onlyWeapon();

        commit(new BlockMutation.RemoveBlock(MOUNT_CELL));
        drainDiscovery();

        assertTrue(registry.byCapability(key, WeaponTypes.WEAPON_MOUNT).isEmpty());
        assertFalse(registry.get(weapon.key(), key).isAvailable());
    }

    @Test
    @DisplayName("a placed mount beside a conduit is powered, matching a fixture-installed one")
    void powerFollowsAdjacencyForPlacedWeapons() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.GENERATOR_BLOCK));
        drainDiscovery();
        ComponentRecord weapon = onlyWeapon();

        chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());

        WeaponExtension charged = extensionOf(weapon.key());
        assertEquals(WeaponTuning.beamDefaults().capacitorCapacity(), charged.state().capacitorCharge(),
                "a placed mount beside a conduit-adjacent generator must charge exactly like a fixture one");
    }

    @Test
    @DisplayName("a block-built beam mount fires through the production pipeline and damages the target")
    void blockBuiltBeamFiresThroughTheRealPipelineAndDamagesTheTarget() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.GENERATOR_BLOCK));
        drainDiscovery();
        ComponentRecord weapon = onlyWeapon();
        chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());

        WeaponResult<Void> fired = weapons.requestFire(
                WeaponCommandOrigin.SERVER, world.handleOf(key), weapon.key(), TOWARD_TARGET, 1L, world.tick());
        assertTrue(fired.isAvailable(), () -> "fire request refused: " + fired.fault());
        weapons.resolveFire(world.handleOf(key), world.tick());
        engine.resolveQueued();
        engine.commitResolved();

        assertFalse(world.blocks().sample(world.handleOf(key), TARGET).orElseThrow().solid(),
                "a block-built weapon must destroy blocks through the real damage pipeline exactly "
                        + "like a fixture-installed one does");
    }

    @Test
    @DisplayName("a block-built weapon and the equivalent fixture-installed one charge identically")
    void blockBuiltMatchesTheFixtureOracleForCharging() {
        place(WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.EAST);
        commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.GENERATOR_BLOCK));
        drainDiscovery();
        ComponentRecord built = onlyWeapon();
        chargeUntilReady(built.key(), WeaponTuning.beamDefaults());
        WeaponExtension builtExtension = extensionOf(built.key());

        // A separate world, exactly like ThrusterPlacementIntegrationTest's own oracle comparison:
        // sharing one ship's registry would make the block-built and fixture-installed weapons
        // compete for the same generator's watts, comparing a split power budget rather than the
        // two rigs' own charge behaviour.
        WeaponPlacementIntegrationTest oracle = new WeaponPlacementIntegrationTest();
        oracle.setUp();
        ComponentRecord installed = oracle.registry.register(
                oracle.key, WeaponTypes.BEAM_MOUNT, built.placement(), WeaponDiscoveryRules.DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(WeaponDiscoveryRules.defaultExtension(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM)),
                ComponentCause.FIXTURE, oracle.world.tick()).orElseThrow();
        oracle.commit(new BlockMutation.SetBlock(MOUNT_CELL.offset(0, 1, 0), PowerTypes.GENERATOR_BLOCK));
        oracle.drainDiscovery();
        oracle.chargeUntilReady(installed.key(), WeaponTuning.beamDefaults());
        WeaponExtension installedExtension = oracle.extensionOf(installed.key());

        assertEquals(installedExtension.state(), builtExtension.state(),
                "a hand-built mount must charge exactly as fast as the fixture-installed one");
        assertEquals(installedExtension.kind(), builtExtension.kind());
        assertEquals(installedExtension.frequencyDeciGhz(), builtExtension.frequencyDeciGhz());
    }

    @Test
    @DisplayName("a placed weapon's rating survives an unload and reload of the ship")
    void placedWeaponSurvivesAReload() {
        place(WeaponTypes.SPINAL_MOUNT_BLOCK, BlockFacing.WEST);
        ComponentRecord before = onlyWeapon();

        world.suspend(key);
        world.reload(key);
        drainDiscovery();

        ComponentRecord after = onlyWeapon();
        assertEquals(before.key(), after.key(), "revalidation must match the same component on reload");
        assertEquals(before.placement(), after.placement());
        assertEquals(WeaponKind.SPINAL, extensionOf(after.key()).kind());
    }

    /**
     * Ticks power/heat until the capacitor reaches full charge. Bounded by attempts rather than a
     * fixed tick count derived from the tuning's own charge rate: a placed generator's declared
     * wattage ({@code PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY}) can be well below what the
     * weapon would draw at its rated charge rate, so charging takes as many ticks as the actually
     * delivered watts require, not the weapon's own maximum draw.
     */
    private void chargeUntilReady(ComponentKey weapon, WeaponTuning tuning) {
        drainTopology();
        for (int i = 0; i < 1_000; i++) {
            if (extensionOf(weapon).state().capacitorCharge() >= tuning.capacitorCapacity()) {
                return;
            }
            TickStamp stamp = world.tick();
            weapons.declareDemand(world.handleOf(key), stamp);
            topology.pumpTopology();
            allocation.solve(world.handleOf(key), stamp);
            weapons.solve(world.handleOf(key), stamp);
        }
        throw new IllegalStateException("weapon " + weapon + " never reached full charge");
    }

    private void drainTopology() {
        for (int attempt = 0; attempt < 1_000; attempt++) {
            var view = topology.published(key).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(key)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + key);
    }

    private ComponentRecord onlyWeapon() {
        var mounts = registry.byCapability(key, WeaponTypes.WEAPON_MOUNT);
        assertEquals(1, mounts.size(), "expected exactly one weapon mount, got " + mounts.size());
        return mounts.get(0);
    }

    private WeaponExtension extensionOf(ComponentKey component) {
        return (WeaponExtension) registry.get(component, key).orElseThrow().extension().orElseThrow();
    }

    private void place(BlockTypeId type, BlockFacing facing) {
        world.placeOriented(key, MOUNT_CELL, type, facing);
        drainDiscovery();
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private int drainDiscovery() {
        int passes = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++passes > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
        return passes;
    }
}
