package dev.voidcraft.replication.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.damage.DamageShipProjection;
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
import dev.voidcraft.model.damage.PartitionVerdict;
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
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageReplicationTest {

    private static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");

    @Test
    @DisplayName("owners and allies see aggregates; unauthorized observers see nothing at all")
    void twoObserversIgnoreSpoofedCells() {
        Fixture fx = fixture();
        for (int x = 0; x < 3; x++) {
            fx.hull.put(new BlockCell(x, 0, 0), THIN);
        }
        assertTrue(fx.commands.claimCells(
                DamageOrigin.CLIENT, fx.handle, List.of(new BlockCell(9, 9, 9))).fault().isPresent());
        DamagePlan plan = fx.commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.of(new WorldVector(1, 0, 0)),
                        4, 1, 0, DamageKind.RAY, 0, "rep", 1L)).orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();

        DamageProjector projector = new DamageProjector();
        DamageShipProjection owner = projector.project(fx.pipeline, fx.handle.ship(), ObserverRelation.OWNER);
        DamageShipProjection allied = projector.project(fx.pipeline, fx.handle.ship(), ObserverRelation.ALLIED);
        DamageShipProjection enemy = projector.project(
                fx.pipeline, fx.handle.ship(), ObserverRelation.UNAUTHORIZED);

        assertTrue(owner.available());
        assertEquals(owner, allied);
        assertEquals(1L, owner.sequence());
        assertEquals(4, owner.incomingEnergy());
        assertEquals(3, owner.residualEnergy());
        assertEquals(3, owner.mutationUnits());
        assertEquals(Optional.of(PartitionVerdict.CONNECTED), owner.partition());
        assertEquals(DamageShipProjection.omitted(), enemy);
        assertTrue(enemy.partition().isEmpty());
    }

    @Test
    @DisplayName("the projection has no field that could carry a cell or a component outcome")
    void projectionShapeCarriesNoCells() {
        List<String> names = Arrays.stream(DamageShipProjection.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        assertTrue(names.stream().noneMatch(name -> name.contains("cell")
                || name.contains("mutation") && !name.equals("mutationUnits")
                || name.contains("component")
                || name.contains("strike")));
        // An omitted projection cannot be built carrying anything either.
        assertThrows(IllegalArgumentException.class,
                () -> new DamageShipProjection(false, 7L, 0, 0, 0, Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageShipProjection(false, 0L, 0, 0, 0, Optional.of(PartitionVerdict.CONNECTED)));
    }

    @Test
    @DisplayName("two clients receive only entitled changed aggregates and no hidden internals")
    void twoClientChangeOnlyProjection() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), THIN);
        DamagePlan plan = fx.commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.empty(), 1, 0, 0, DamageKind.RAY, 0, "hit", 1L))
                .orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        DamageProjector projector = new DamageProjector();

        DamageShipProjection owner = projector.projectChanged(
                fx.pipeline, fx.handle.ship(), ObserverRelation.OWNER, 0L).orElseThrow();
        DamageShipProjection hidden = projector.projectChanged(
                fx.pipeline, fx.handle.ship(), ObserverRelation.UNAUTHORIZED, 0L).orElseThrow();
        assertTrue(owner.available());
        assertFalse(hidden.available());
        assertTrue(projector.projectChanged(
                fx.pipeline, fx.handle.ship(), ObserverRelation.OWNER, owner.sequence()).isEmpty());
        assertEquals(0, hidden.mutationUnits());
        assertTrue(hidden.partition().isEmpty());
    }

    @Test
    @DisplayName("another ship's observer earns nothing from this ship's commit")
    void otherShipIsNotAnOracle() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), THIN);
        DamagePlan plan = fx.commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "rep", 1L)).orElseThrow();
        fx.commands.commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        DamageProjector projector = new DamageProjector();
        assertEquals(DamageShipProjection.omitted(),
                projector.project(fx.pipeline, new ShipKey(77L), ObserverRelation.OWNER));
    }

    @Test
    @DisplayName("before any commit even the owner is told nothing")
    void nothingBeforeACommit() {
        Fixture fx = fixture();
        fx.hull.put(new BlockCell(0, 0, 0), THIN);
        fx.commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "rep", 1L)).orElseThrow();
        DamageProjector projector = new DamageProjector();
        assertFalse(projector.project(
                fx.pipeline, fx.handle.ship(), ObserverRelation.OWNER).available());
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
