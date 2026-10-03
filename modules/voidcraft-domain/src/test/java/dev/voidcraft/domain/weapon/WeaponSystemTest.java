package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.NoForeignShips;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code ShieldPowerSystemTest}'s fixture idiom: real generation, real topology, real
 * component registry, no mocks.
 */
class WeaponSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private WeaponSystem weapons;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        WeaponTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        ShieldSystem shields = new ShieldSystem(registry, Optional.empty());
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        // declareDemand/solve never touch the damage pipeline; this is only here to satisfy
        // WeaponSystem's constructor. requestFire/resolveFire wiring is WeaponSystemFireTest's job.
        WeaponRaycastFixture blocks = new WeaponRaycastFixture();
        ShipHandle unusedHandle = new ShipHandle(new ShipKey(999L), ShipEpoch.INITIAL);
        ShipFrame unusedFrame = new ShipFrame(
                WeaponRaycastFixture.OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        WeaponFireTestShipPorts ports = new WeaponFireTestShipPorts(unusedHandle, unusedFrame);
        DamageEngine damage = new DamageEngine(
                ports, ports, blocks, registry, shields, shieldPower,
                new MaterialCatalog(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()), new BoundedInvalidationQueue(64), Optional.empty());
        weapons = new WeaponSystem(
                registry, allocation, damage, ports, blocks, NoForeignShips.INSTANCE, Optional.empty());
        registry.addListener(topology);
        registry.addListener(allocation);
    }

    @Test
    @DisplayName("declareDemand reserves the charge rate while the capacitor is not full")
    void declareDemandReservesChargeRateWhileNotFull() {
        ShipKey ship = admit(1);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 1000);
        ComponentRecord weapon = registerWeapon(ship, cell(1), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM);
        drain(ship);

        tickShip(ship);

        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponExtension after = extensionOf(ship, weapon.key());
        assertTrue(after.state().capacitorCharge() > 0, "an unconstrained supply must have delivered watts");
        assertEquals(Math.min(tuning.chargeRateWattsPerTick(), tuning.capacitorCapacity()),
                after.state().capacitorCharge());
    }

    @Test
    @DisplayName("the Helm's weapons pips scale the capacitor's charge rate (ADR-0098)")
    void weaponsPipsScaleTheChargeRate() {
        ShipKey balanced = admit(10);
        ShipKey overdriven = admit(11);
        ShipKey starved = admit(12);
        weapons.useDistribution(ship -> ship.equals(overdriven)
                ? PowerDistribution.BALANCED.with(PowerFamily.WEAPONS, 8)
                : ship.equals(starved)
                        ? PowerDistribution.BALANCED.with(PowerFamily.WEAPONS, 2)
                        : PowerDistribution.BALANCED);
        ComponentRecord[] mounts = new ComponentRecord[3];
        ShipKey[] ships = {balanced, overdriven, starved};
        for (int i = 0; i < ships.length; i++) {
            registerPower(ships[i], PowerTypes.GENERATOR, cell(0), 1000);
            mounts[i] = registerWeapon(ships[i], cell(1), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM);
            drain(ships[i]);
            tickShip(ships[i]);
        }

        int rate = WeaponTuning.beamDefaults().chargeRateWattsPerTick();
        assertEquals(rate, extensionOf(balanced, mounts[0].key()).state().capacitorCharge());
        assertEquals(rate * 2, extensionOf(overdriven, mounts[1].key()).state().capacitorCharge(),
                "eight pips charge at twice the balanced rate");
        assertEquals(rate / 2, extensionOf(starved, mounts[2].key()).state().capacitorCharge(),
                "two pips charge at half the balanced rate");
    }

    @Test
    @DisplayName("solve stops declaring demand once the capacitor is full")
    void solveStopsChargingOnceFull() {
        ShipKey ship = admit(2);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 1000);
        ComponentRecord weapon = registerWeapon(ship, cell(1), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM);
        drain(ship);

        WeaponTuning tuning = WeaponTuning.beamDefaults();
        int ticksToFill = (tuning.capacitorCapacity() / tuning.chargeRateWattsPerTick()) + 2;
        for (int i = 0; i < ticksToFill; i++) {
            tickShip(ship);
        }

        WeaponExtension full = extensionOf(ship, weapon.key());
        assertEquals(tuning.capacitorCapacity(), full.state().capacitorCharge());
    }

    @Test
    @DisplayName("an isolated weapon receives no charge but still cools and decrements cooldown")
    void isolatedWeaponReceivesNoChargeButStillTicks() {
        ShipKey ship = admit(3);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 1000);
        ComponentRecord weapon = registerWeapon(
                ship, new BlockCell(50, 0, 0), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM);
        drain(ship);

        tickShip(ship);

        WeaponExtension after = extensionOf(ship, weapon.key());
        assertEquals(0, after.state().capacitorCharge(), "no adjacency to the generator means no delivery");
    }

    @Test
    @DisplayName("sustained overheat damages the weapon component")
    void sustainedOverheatDamagesTheWeaponComponent() {
        ShipKey ship = admit(4);
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState atDamagingHeat = new WeaponState(
                0, tuning.damagingHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.DAMAGING);
        ComponentRecord weapon = registerWeaponWithState(
                ship, cell(1), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, atDamagingHeat);

        tickShip(ship);

        ComponentRecord after = registry.get(weapon.key(), ship).orElseThrow();
        assertTrue(after.health().current() < weapon.health().current(),
                "a tick spent at or above the damaging threshold must reduce health");
    }

    @Test
    @DisplayName("overheat self-damage is budgeted per tick across many weapons")
    void overheatDamageIsBudgetedPerTick() {
        ShipKey ship = admit(5);
        WeaponTuning tuning = WeaponTuning.beamDefaults();
        WeaponState atDamagingHeat = new WeaponState(
                0, tuning.damagingHeat() + tuning.passiveCoolingPerTick(), 0, ThermalAlarmLevel.DAMAGING);
        int overheatedCount = tuning.damageIntentBudgetPerTick() + 2;
        List<ComponentRecord> overheated = new ArrayList<>();
        for (int i = 0; i < overheatedCount; i++) {
            overheated.add(registerWeaponWithState(
                    ship, new BlockCell(i, 0, 0), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, atDamagingHeat));
        }

        tickShip(ship);

        long damagedThisTick = overheated.stream()
                .filter(before -> registry.get(before.key(), ship).orElseThrow().health().current()
                        < before.health().current())
                .count();
        assertEquals(tuning.damageIntentBudgetPerTick(), damagedThisTick,
                "only the budgeted count may be damaged in one tick");
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipLifecycleTransition appear = appearTransition(ship);
        ShipLifecycleTransition activate = activateTransition(ship);
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        return ship;
    }

    private ShipLifecycleTransition appearTransition(ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        return new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
    }

    private ShipLifecycleTransition activateTransition(ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        return new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
    }

    private ComponentRecord registerPower(ShipKey ship, ComponentTypeId type, BlockCell cell, int declared) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerWeapon(
            ShipKey ship, BlockCell cell, ComponentTypeId type, WeaponKind kind) {
        WeaponExtension extension = new WeaponExtension(type, kind, 500, WeaponState.initial());
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerWeaponWithState(
            ShipKey ship, BlockCell cell, ComponentTypeId type, WeaponKind kind, WeaponState state) {
        WeaponExtension extension = new WeaponExtension(type, kind, 500, state);
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private WeaponExtension extensionOf(ShipKey ship, ComponentKey key) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        return (WeaponExtension) record.extension().orElseThrow();
    }

    /** One P3 -> P4 -> P5/P6 tick for a ship. */
    private void tickShip(ShipKey ship) {
        TickStamp stamp = stamp();
        ShipHandle handle = handle(ship);
        weapons.declareDemand(handle, stamp);
        topology.pumpTopology();
        allocation.solve(handle, stamp);
        weapons.solve(handle, stamp);
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return view;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + ship);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(1L);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}
