package dev.voidcraft.diagnostics.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.DamageCommands;
import dev.voidcraft.domain.damage.DamageHull;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.damage.DamageWorkBudget;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageInspectorTest {

    private static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");

    @Test
    @DisplayName("inspection reports every queue counter and names no cell")
    void boundedInspection() {
        Fixture fx = fixture();
        for (int x = 0; x < 4; x++) {
            fx.hull.put(new BlockCell(x, 0, 0), THIN);
        }
        DamagePlan plan = fx.commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.of(new WorldVector(1, 0, 0)),
                        4, 0, 0, DamageKind.RAY, 0, "insp", 1L)).orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();

        DamageInspector inspector = new DamageInspector(fx.pipeline);
        DamageInspector.ShipInspection inspection = inspector.inspect(fx.handle.ship()).orElseThrow();
        List<String> phrases = inspection.phrases();
        // Exactly the six phrases the inspector can emit, all present and none of them a cell list.
        assertEquals(6, phrases.size());
        assertEquals("occupied=0", phrases.get(0));
        assertTrue(phrases.get(1).startsWith("samples="));
        assertEquals(
                "admitted=1:units=4:deferred=0:serverDeferred=0:truncated=0:rateLimited=0",
                phrases.get(2));
        assertEquals("serverUnits=4/768", phrases.get(3));
        assertEquals(
                "commit:seq=1:units=4:incoming=4:residual=4:partition=CONNECTED"
                        + ":truncated=false:secondaries=0:topics=7",
                phrases.get(4));
        assertEquals("split:CONNECTED:visited=0:budget=256", phrases.get(5));
        assertTrue(phrases.stream().noneMatch(phrase -> phrase.contains("cell(")));
        assertTrue(inspection.lastCommit().isPresent());
        assertEquals(4, inspection.queue().unitsUsed());
        assertEquals(fx.handle.ship(), inspection.ship());
    }

    @Test
    @DisplayName("a ship the pipeline is not bound to is not inspectable through it")
    void wrongShipIsNotAnOracle() {
        Fixture fx = fixture();
        assertTrue(new DamageInspector(fx.pipeline).inspect(new ShipKey(99L)).isEmpty());
    }

    @Test
    @DisplayName("an inspection payload larger than the bound cannot be constructed")
    void payloadIsBounded() {
        List<String> tooMany = List.of("a", "b", "c", "d", "e", "f", "g", "h", "i");
        assertTrue(tooMany.size() > 8);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new DamageInspector.ShipInspection(
                        new ShipKey(1L), tooMany, Optional.empty(),
                        dev.voidcraft.model.damage.DamageQueueMetrics.empty()));
    }

    private static Fixture fixture() {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(THIN,
                new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, BlockTypeId.AIR));
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(
                hull, catalog, config, ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline));
    }

    private record Fixture(
            ShipHandle handle, DamageHull hull, DamagePipeline pipeline, DamageCommands commands) {
    }
}
