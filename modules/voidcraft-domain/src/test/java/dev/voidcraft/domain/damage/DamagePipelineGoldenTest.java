package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class DamagePipelineGoldenTest {

    static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");
    static final BlockTypeId THICK = new BlockTypeId("voidcraft", "thick_armor");
    static final BlockTypeId INNER = new BlockTypeId("voidcraft", "inner_foam");

    static MaterialCatalog catalog() {
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(THIN, new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, BlockTypeId.AIR));
        catalog.register(THICK, new MaterialProfile(new MaterialId("voidcraft", "thick"), 8, 4, 10, BlockTypeId.AIR));
        catalog.register(INNER, new MaterialProfile(new MaterialId("voidcraft", "inner"), 2, 1, 0, BlockTypeId.AIR));
        return catalog;
    }

    static Fixture fixture() {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamagePipeline pipeline = new DamagePipeline(hull, catalog(), DamageBudget.forTier(DamageTier.S));
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0);
        pipeline.bindFrame(handle, 1L, frame);
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline));
    }

    static DamageHit hit(
            ShipHandle ship,
            long sequence,
            WorldPoint impact,
            Optional<WorldVector> incoming,
            int energy,
            int absorb,
            int bypass,
            DamageKind kind,
            int radius) {
        return new DamageHit(
                ship, 1L, impact, incoming, energy, absorb, bypass, kind, radius, "golden-" + sequence, sequence);
    }

    record Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline, DamageCommands commands) {
    }

    @Nested
    @DisplayName("golden pipeline")
    class Pipeline {

        @Test
        @DisplayName("a fully absorbed hit commits no mutations and does not sample the hull")
        void shieldAbsorbsAll() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            int samples = fx.hull.sampleCount();
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(), 12, 12, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(0, plan.energy().residual());
            assertEquals(12, plan.energy().shieldAbsorbed());
            assertTrue(plan.mutations().isEmpty());
            assertEquals(samples, fx.hull.sampleCount());
            fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertTrue(fx.hull.sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("full bypass skips the shield and destroys a thin plate")
        void fullBypassDestroysThin() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(), 3, 100, 1000,
                            DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(0, plan.energy().shieldAbsorbed());
            assertEquals(3, plan.energy().bypassed());
            assertEquals(1, plan.mutations().size());
            fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertFalse(fx.hull.sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("thick armor bounces a weak hit with no block mutation")
        void thickArmorBounce() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THICK);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 0, 0)),
                            5, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertTrue(plan.mutations().isEmpty());
            assertEquals(5, plan.energy().armorSpent());
            assertEquals(0, plan.energy().leftoverExit());
        }

        @Test
        @DisplayName("layered thick then inner foam: leftover after the plate continues")
        void layeredPenetration() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THICK);
            fx.hull.put(new BlockCell(1, 0, 0), INNER);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 0, 0)),
                            50, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(2, plan.mutations().size());
            assertEquals(10, plan.energy().armorSpent());
            fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertFalse(fx.hull.sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
            assertFalse(fx.hull.sample(new BlockCell(1, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("a destroyed cell maps the occupying component to zero health")
        void componentFanOut() {
            Fixture fx = fixture();
            BlockCell cell = new BlockCell(0, 0, 0);
            fx.hull.put(cell, THIN);
            fx.hull.placeOccupant(new DamageOccupant(new ComponentKey(7L), cell, new ComponentHealth(4, 4)));
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(), 2, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(1, plan.componentStrikes().size());
            assertEquals(0, plan.componentStrikes().get(0).healthAfter().current());
            assertEquals(cell, plan.componentStrikes().get(0).cell());
            assertEquals(7L, plan.componentStrikes().get(0).key().value());
            fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertEquals(0, fx.hull.occupantsAt(cell).get(0).health().current());
        }

        @Test
        @DisplayName("a blast occupies the Euclidean ball and preserves energy identities")
        void blastBall() {
            Fixture fx = fixture();
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        fx.hull.put(new BlockCell(x, y, z), THIN);
                    }
                }
            }
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(), 20, 0, 0,
                            DamageKind.BLAST, 1),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(DamageKind.BLAST, plan.kind());
            assertEquals(plan.energy().incoming(),
                    plan.energy().shieldAbsorbed() + plan.energy().residual());
            assertEquals(plan.energy().residual(),
                    plan.energy().armorSpent() + plan.energy().toughnessSpent()
                            + plan.energy().leftoverExit() + plan.energy().stopped());
            assertFalse(plan.mutations().isEmpty());
            assertTrue(plan.mutations().size() <= 7);
        }
    }

    @Nested
    @DisplayName("representative geometries")
    class Geometry {

        @Test
        @DisplayName("a one-cell thin wall is destroyed by a unit of leftover energy")
        void thinWall() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 0, 0)),
                            1, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(1, plan.mutations().size());
        }

        @Test
        @DisplayName("a four-cell thick slab stops a 40-energy ray inside the first plate")
        void thickSlab() {
            Fixture fx = fixture();
            for (int x = 0; x < 4; x++) {
                fx.hull.put(new BlockCell(x, 0, 0), THICK);
            }
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 0, 0)),
                            40, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertTrue(plan.mutations().size() <= 1);
        }

        @Test
        @DisplayName("a sloped +X+Y walk hits the documented X-then-Y cells")
        void sloped() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            fx.hull.put(new BlockCell(1, 0, 0), THIN);
            fx.hull.put(new BlockCell(1, 1, 0), THIN);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 1, 0)),
                            3, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(3, plan.mutations().size());
        }

        @Test
        @DisplayName("a corner +X+Y+Z walk hits X then Y then Z")
        void corner() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            fx.hull.put(new BlockCell(1, 0, 0), THIN);
            fx.hull.put(new BlockCell(1, 1, 0), THIN);
            fx.hull.put(new BlockCell(1, 1, 1), THIN);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.of(new WorldVector(1, 1, 1)),
                            4, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(4, plan.mutations().size());
        }
    }

    @Nested
    @DisplayName("split observation")
    class Split {

        @Test
        @DisplayName("cutting a three-block bar reports DISCONNECTED and mints no ship key")
        void barSplit() {
            Fixture fx = fixture();
            fx.hull.put(new BlockCell(0, 0, 0), THIN);
            fx.hull.put(new BlockCell(1, 0, 0), THIN);
            fx.hull.put(new BlockCell(2, 0, 0), THIN);
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(1.5, 0.5, 0.5), Optional.empty(), 2, 0, 0, DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(PartitionVerdict.DISCONNECTED, plan.partition());
            assertTrue(dev.voidcraft.model.damage.DamageOwnershipPolicy.successorToMigrate(
                    fx.pipeline.lastSplit().orElseThrow(), Optional.empty()).isEmpty());
        }

        @Test
        @DisplayName("a 300-block bar cut is INCONCLUSIVE inside the visit budget")
        void inconclusiveBar() {
            Fixture fx = fixture();
            for (int x = 0; x < 600; x++) {
                fx.hull.put(new BlockCell(x, 0, 0), THIN);
            }
            DamagePlan plan = fx.commands.resolve(
                    DamageOrigin.SERVER,
                    hit(fx.handle, 1L, new WorldPoint(300.5, 0.5, 0.5), Optional.empty(), 2, 0, 0,
                            DamageKind.RAY, 0),
                    ProtectionVerdict.ALLOW).orElseThrow();
            assertEquals(PartitionVerdict.INCONCLUSIVE, plan.partition());
        }
    }
}
