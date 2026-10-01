package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Contract tests for engine-facing source-engine explosion admission. */
class ExternalExplosionIngressTest {

    private static final BlockCell TARGET = new BlockCell(0, 8, 0);
    private static final BlockCell ORDINARY_WORLD_BLOCK = new BlockCell(512, 70, 512);

    @Test
    void exteriorTntSuppressesVanillaHullMutationAndUsesTheSharedShieldBoundary() {
        Fixture fixture = fixture();
        List<BlockCell> vanillaAffected = new ArrayList<>(List.of(TARGET, ORDINARY_WORLD_BLOCK));
        double before = fixture.shields().snapshot(fixture.ship()).orElseThrow()
                .region(ShieldRegion.DORSAL).charge();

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
        assertTrue(fixture.shields().snapshot(fixture.ship()).orElseThrow()
                        .region(ShieldRegion.DORSAL).charge() < before,
                "the intercepted TNT must drain the face its world-space path crossed");
    }

    @Test
    void interiorTntStillSuppressesVanillaMutationButBypassesTheShieldBoundary() {
        Fixture fixture = fixture();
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

    private static Fixture fixture() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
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
        world.suspend(ship);
        world.reload(ship);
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
                ShieldTuning.defaults().perEmitterCapacityWattTicks(),
                true,
                false,
                dorsal.frequency(),
                dorsal.emitters(),
                dorsal.heat(),
                dorsal.overcharge(),
                dorsal.overchargeStress(),
                dorsal.tripTicksRemaining(),
                0,
                dorsal.overchargeTargetPermille(),
                dorsal.targetFrequencyDeciGhz(),
                dorsal.modulationPhaseTicks(),
                dorsal.reinforcementPermille())).orElseThrow();
        shields.bindActiveFrames(world.directory(), world.state(), world.tick());
        DamageTickDriver driver = new DamageTickDriver(damage);
        driver.begin(world.tick());
        return new Fixture(world, ship, shields, driver);
    }

    private record Fixture(
            FakeShipWorld world, ShipKey ship, ShieldSystem shields, DamageTickDriver driver) {

        ExternalExplosionIngress ingress() {
            return new ExternalExplosionIngress(world.locator(), world.state(), driver);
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

        double totalShieldCharge() {
            return shields.snapshot(ship).orElseThrow().regions().values().stream()
                    .mapToDouble(region -> region.charge())
                    .sum();
        }

        dev.voidcraft.model.block.BlockSample sampleTarget() {
            return world.blocks().sample(handle(), TARGET).orElseThrow();
        }
    }
}
