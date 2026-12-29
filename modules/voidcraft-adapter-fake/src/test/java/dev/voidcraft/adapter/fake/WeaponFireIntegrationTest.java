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
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Production composition against the real Ship API fake: proves a beam/spinal weapon's fire
 * pipeline (charge, validate, raycast, resolve through the shared shield/damage pipeline) does
 * exactly what {@code DamageEngineIntegrationTest} already proves the shared pipeline itself does,
 * sourced from a real weapon fire instead of a hand-built {@code DamageRequest}.
 */
class WeaponFireIntegrationTest {

    private static final BlockCell TARGET = new BlockCell(0, 8, 0);
    private static final ModelVector TOWARD_TARGET = new ModelVector(1, 0, 0);

    @Test
    void serverAutomationShotCarriesItsActorIntoProductionStyleProtection() {
        ActorKey actor = new ActorKey(81L);
        Fixture fixture = fixture(Optional.empty(), hit -> hit.provenance().isPresent()
                && hit.provenance().orElseThrow().actor().equals(actor)
                ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("ATTACKER_UNKNOWN"));
        BlockCell mount = new BlockCell(-10, 8, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                mount, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);
        fixture.registerPower(mount.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());

        assertFalse(fixture.requestFireAutomation(weapon.key(), TOWARD_TARGET).isAvailable());
        fixture.automationActors().register(fixture.handle(), actor);
        fixture.requestFireAutomation(weapon.key(), TOWARD_TARGET).orElseThrow();
        fixture.resolveFireAndCommit();

        assertFalse(fixture.sampleTarget().solid());
    }

    @Test
    void chargedBeamHittingThePlateDamagesTheHullThroughTheRealPipeline() {
        Fixture fixture = fixture();
        BlockCell mount = new BlockCell(-10, 8, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                mount, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);
        fixture.registerPower(mount.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());

        fixture.requestFire(weapon.key(), TOWARD_TARGET).orElseThrow();
        fixture.resolveFireAndCommit();

        assertFalse(fixture.sampleTarget().solid(), "a hit through the real pipeline must mutate the Ship API cell");
    }

    @Test
    void firingWithNothingInPathConsumesResourcesButDamagesNothing() {
        Fixture fixture = fixture();
        BlockCell aboveThePlate = new BlockCell(-10, 20, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                aboveThePlate, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);
        fixture.registerPower(aboveThePlate.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());
        WeaponTuning tuning = WeaponTuning.beamDefaults();

        fixture.requestFire(weapon.key(), TOWARD_TARGET).orElseThrow();
        WeaponExtension afterFire = fixture.extensionOf(weapon.key());
        assertEquals(tuning.capacitorCapacity() - tuning.shotEnergyCost(), afterFire.state().capacitorCharge(),
                "a miss still costs the shot");

        fixture.resolveFireAndCommit();

        assertTrue(fixture.sampleTarget().solid(), "nothing was in the weapon's path");
    }

    @Test
    void spinalMountRefusesAFireRequestOffItsFixedAxisWithoutSpendingResources() {
        Fixture fixture = fixture();
        BlockCell mount = new BlockCell(-10, 8, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                mount, WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL, TOWARD_TARGET);
        fixture.registerPower(mount.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.spinalDefaults());

        WeaponResult<Void> result = fixture.requestFire(weapon.key(), new ModelVector(0, 1, 0));

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.OUT_OF_ARC, result.fault().orElseThrow().code());
        WeaponExtension unchanged = fixture.extensionOf(weapon.key());
        assertEquals(WeaponTuning.spinalDefaults().capacitorCapacity(), unchanged.state().capacitorCharge(),
                "a refused request must not spend the capacitor");
    }

    @Test
    void insufficientChargeRefusesFireWithoutMutatingAnything() {
        Fixture fixture = fixture();
        ComponentRecord weapon = fixture.registerWeapon(
                new BlockCell(-10, 8, 0), WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);

        WeaponResult<Void> result = fixture.requestFire(weapon.key(), TOWARD_TARGET);

        assertFalse(result.isAvailable());
        assertEquals(WeaponFaultCode.INSUFFICIENT_CHARGE, result.fault().orElseThrow().code());
    }

    @Test
    void weaponOnCooldownRefusesASecondImmediateFire() {
        Fixture fixture = fixture();
        BlockCell mount = new BlockCell(-10, 8, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                mount, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);
        fixture.registerPower(mount.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());
        fixture.requestFire(weapon.key(), TOWARD_TARGET).orElseThrow();

        WeaponResult<Void> secondShot = fixture.requestFire(weapon.key(), TOWARD_TARGET);

        assertFalse(secondShot.isAvailable());
        assertEquals(WeaponFaultCode.ON_COOLDOWN, secondShot.fault().orElseThrow().code());
    }

    @Test
    void chargedExternalBeamHittingAShieldedPlateFiresTheExistingShieldImpactHookUnmodified() {
        List<ShieldImpactEvent> impacts = new ArrayList<>();
        ShieldFailureEffectHook recordingHook = new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };
        Fixture fixture = fixture(Optional.of(recordingHook));
        // The unified boundary only admits a source outside the target field. This fixture's
        // standard field ends at x=-16, so mount the firing point beyond it rather than creating
        // an artificial internal friendly-fire interaction that must now bypass shields.
        BlockCell mount = new BlockCell(-20, 8, 0);
        ComponentRecord weapon = fixture.registerWeapon(
                mount, WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, TOWARD_TARGET);
        fixture.registerPower(mount.offset(0, 1, 0), 4000);
        fixture.chargeUntilReady(weapon.key(), WeaponTuning.beamDefaults());

        fixture.requestFire(weapon.key(), TOWARD_TARGET).orElseThrow();
        fixture.resolveFireAndCommit();

        assertEquals(1, impacts.size(),
                "a beam-sourced hit must reach the unmodified Issue #22/#23 shield-impact chain "
                        + "without any new production code");
        assertEquals(fixture.ship(), impacts.get(0).ship());
        // ADR-0063, 2026-12-28: the committed impact names what struck it, from the mount's own kind.
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.BEAM, impacts.get(0).source());
        assertTrue(impacts.get(0).absorbedEnergy() > 0);
    }

    private static Fixture fixture() {
        return fixture(Optional.empty());
    }

    private static Fixture fixture(Optional<ShieldFailureEffectHook> shieldHook) {
        return fixture(shieldHook, ProtectionPolicy.ALLOW_ALL);
    }

    private static Fixture fixture(
            Optional<ShieldFailureEffectHook> shieldHook, ProtectionPolicy protection) {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        ShieldSystem shields = new ShieldSystem(
                registry, Optional.of(journal), Optional.of(world.blocks()));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), shieldHook);
        BoundedInvalidationQueue invalidations = new BoundedInvalidationQueue(32);
        DamageEngine engine = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), protection,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                invalidations, Optional.of(journal));
        ServerAutomationActors automationActors = new ServerAutomationActors(world.directory());
        WeaponSystem weapons = new WeaponSystem(
                registry, allocation, engine, world.state(), world.blocks(), world.locator(),
                Optional.empty(), automationActors);
        registry.addListener(topology);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(topology);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(engine);
        world.lifecycle().addLifecycleListener(automationActors);
        world.suspend(ship);
        world.reload(ship);

        Fixture fixture = new Fixture(
                world, ship, registry, topology, allocation, shields, engine, weapons,
                automationActors);
        fixture.bindTick();
        return fixture;
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey ship,
            ComponentRegistry registry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ShieldSystem shields,
            DamageEngine engine,
            WeaponSystem weapons,
            ServerAutomationActors automationActors) {

        ShipHandle handle() {
            return world.handleOf(ship);
        }

        ComponentRecord registerPower(BlockCell cell, int declaredWatts) {
            return registry.register(
                    ship,
                    PowerTypes.GENERATOR,
                    new ComponentPlacement(cell, new ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, declaredWatts, 16, true)),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
        }

        ComponentRecord registerWeapon(
                BlockCell cell, ComponentTypeId type, WeaponKind kind, ModelVector forward) {
            WeaponExtension extension = new WeaponExtension(
                    type, kind, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, WeaponState.initial());
            return registry.register(
                    ship,
                    type,
                    new ComponentPlacement(cell, forward),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(extension),
                    ComponentCause.FIXTURE,
                    world.tick()).orElseThrow();
        }

        WeaponExtension extensionOf(ComponentKey key) {
            return (WeaponExtension) registry.get(key, ship).orElseThrow().extension().orElseThrow();
        }

        /** Ticks power/heat until the capacitor reaches full charge, mirroring WeaponSystemTest. */
        void chargeUntilReady(ComponentKey weapon, WeaponTuning tuning) {
            drainTopology();
            int ticksToFill = (tuning.capacitorCapacity() / tuning.chargeRateWattsPerTick()) + 2;
            for (int i = 0; i < ticksToFill; i++) {
                TickStamp stamp = world.tick();
                weapons.declareDemand(handle(), stamp);
                topology.pumpTopology();
                allocation.solve(handle(), stamp);
                weapons.solve(handle(), stamp);
            }
        }

        WeaponResult<Void> requestFire(ComponentKey weapon, ModelVector aim) {
            return weapons.requestFire(
                    WeaponCommandOrigin.SERVER, handle(), weapon, aim, 1L, world.tick());
        }

        WeaponResult<Void> requestFireAutomation(ComponentKey weapon, ModelVector aim) {
            return weapons.requestFireAutomation(
                    WeaponCommandOrigin.SERVER, handle(), weapon, aim, 1L, world.tick());
        }

        void resolveFireAndCommit() {
            weapons.resolveFire(handle(), world.tick());
            engine.resolveQueued();
            engine.commitResolved();
        }

        void bindTick() {
            shields.bindActiveFrames(world.directory(), world.state(), world.tick());
            engine.beginTick(world.tick());
        }

        dev.voidcraft.model.block.BlockSample sampleTarget() {
            return world.blocks().sample(handle(), TARGET).orElseThrow();
        }

        private void drainTopology() {
            for (int attempt = 0; attempt < 1_000; attempt++) {
                var view = topology.published(ship).orElse(null);
                if (view != null && !view.dirty() && !topology.dirty(ship)) {
                    return;
                }
                topology.pumpTopology();
            }
            throw new IllegalStateException("topology did not settle for " + ship);
        }
    }
}
