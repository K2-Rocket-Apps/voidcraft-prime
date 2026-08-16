package dev.voidcraft.replication.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.damage.DamageShipProjection;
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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageReplicationTest {

    @Test
    @DisplayName("owners see aggregates; unauthorized observers see nothing; spoofed cells never appear")
    void twoObserversIgnoreSpoofedCells() {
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
        assertTrue(commands.claimCells(
                DamageOrigin.CLIENT, handle, List.of(new BlockCell(9, 9, 9))).fault().isPresent());
        DamagePlan plan = commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "rep", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();

        DamageProjector projector = new DamageProjector();
        DamageShipProjection owner = projector.project(pipeline, handle.ship(), ObserverRelation.OWNER);
        DamageShipProjection allied = projector.project(pipeline, handle.ship(), ObserverRelation.ALLIED);
        DamageShipProjection enemy = projector.project(
                pipeline, handle.ship(), ObserverRelation.UNAUTHORIZED);

        assertTrue(owner.available());
        assertEquals(owner, allied);
        assertEquals(1L, owner.sequence());
        assertEquals(4, owner.incomingEnergy());
        assertTrue(owner.mutationUnits() >= 1);
        assertEquals(DamageShipProjection.omitted(), enemy);
        assertTrue(enemy.partition().isEmpty());
    }
}
