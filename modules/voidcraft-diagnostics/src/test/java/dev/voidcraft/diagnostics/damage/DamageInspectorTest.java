package dev.voidcraft.diagnostics.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.DamageCommands;
import dev.voidcraft.domain.damage.DamageHull;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageInspectorTest {

    @Test
    @DisplayName("inspection is bounded to eight phrases and names no cell list")
    void boundedInspection() {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        hull.put(new BlockCell(0, 0, 0), new BlockTypeId("voidcraft", "thin_plate"));
        DamagePipeline pipeline = new DamagePipeline(
                hull, new MaterialCatalog(), DamageBudget.forTier(DamageTier.S));
        pipeline.bindFrame(handle, 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0));
        pipeline.beginTick(new TickStamp(1L));
        DamageCommands commands = new DamageCommands(pipeline);
        DamagePlan plan = commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "insp", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        DamageInspector inspector = new DamageInspector(pipeline);
        DamageInspector.ShipInspection inspection = inspector.inspect(handle.ship()).orElseThrow();
        assertTrue(inspection.phrases().size() <= 8);
        assertTrue(inspection.phrases().stream().noneMatch(phrase -> phrase.contains("cell(")));
        assertTrue(inspection.lastCommit().isPresent());
        assertTrue(inspector.inspect(new ShipKey(99L)).isEmpty());
        assertEquals(handle.ship(), inspection.ship());
    }
}
