package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.vs.client.camera.VsDrawnShips;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard;
import dev.voidcraft.adapter.vs.client.farhull.VsClientNearHulls;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.space.VsClientShipContact;
import dev.voidcraft.adapter.vs.client.space.VsNearHullBoxes;
import dev.voidcraft.adapter.vs.client.warp.VsWarpRenderMotion;
import dev.voidcraft.adapter.vs.client.warp.WarpRenderMatrix;
import dev.voidcraft.client.space.HullBox;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * {@link ClientShipEngine} on Valkyrien Skies: the one class of the client modules that names
 * {@code voidcraft-adapter-vs-client}. It forwards and decides nothing, so what an answer means is documented on the
 * interface and how Valkyrien Skies gives it on the class it forwards to.
 */
final class VsClientShipEngine implements ClientShipEngine {

    @Override
    public Optional<Matrix4dc> renderShipToWorld(Level level, long shipId) {
        return VsClientShipTransforms.renderShipToWorld(level, shipId);
    }

    @Override
    public Optional<Matrix4dc> tickShipToWorld(Level level, long shipId) {
        return VsClientShipTransforms.tickShipToWorld(level, shipId);
    }

    @Override
    public Optional<Vector3d> worldVelocityAt(Level level, long shipId, double worldX, double worldY, double worldZ) {
        return VsClientShipTransforms.worldVelocityAt(level, shipId, worldX, worldY, worldZ);
    }

    @Override
    public Optional<BlockRegion> blockExtent(Level level, long shipId) {
        return VsClientShipTransforms.blockExtent(level, shipId);
    }

    @Override
    public boolean isLoaded(Level level, long shipId) {
        return VsClientShipTransforms.isLoaded(level, shipId);
    }

    @Override
    public Optional<Long> shipOwningPlacedBlock(Level level, BlockPos placement) {
        return VsClientShipTransforms.shipOwningPlacedBlock(level, placement);
    }

    @Override
    public Optional<Long> shipCarrying(Entity entity) {
        return VsClientShipTransforms.shipCarrying(entity);
    }

    @Override
    public Optional<Motion> carryingMotion(Entity entity) {
        return VsClientShipTransforms.carryingMotion(entity).map(motion ->
                new Motion(motion.shipId(), motion.position(), motion.velocity()));
    }

    @Override
    public Optional<Touch> touching(Level level, AABB box) {
        return VsClientShipContact.touching(level, box).map(touch ->
                new Touch(touch.shipId(), touch.velocityX(), touch.velocityY(), touch.velocityZ()));
    }

    @Override
    public List<ShipSolid> solidsOfOtherShips(Level level, long shipId, AABB box) {
        List<ShipSolid> solids = new ArrayList<>();
        VsClientShipContact.solidsOfOthers(level, shipId, box, (shipToWorld, solid) ->
                solids.add(new ShipSolid(shipToWorld, solid)));
        return solids;
    }

    @Override
    public void visitDrawnShips(Level level, DrawnShipVisitor visitor) {
        VsDrawnShips.visit(level, visitor::visit);
    }

    @Override
    public void hideShips(LongPredicate hiddenShips, BooleanSupplier anyHiddenNow) {
        VsShipHide.install(hiddenShips, anyHiddenNow);
        VsShipHide.registerAll();
    }

    @Override
    public void refreshHiddenShips() {
        VsShipHide.refresh();
    }

    @Override
    public boolean hides(long shipId) {
        return VsShipHide.hides(shipId);
    }

    @Override
    public boolean hidesBlock(Level level, BlockPos pos) {
        return VsShipHide.hidesBlock(level, pos);
    }

    @Override
    public boolean hidesEntity(Entity entity) {
        return VsShipHide.hidesEntity(entity);
    }

    @Override
    public boolean hidesPoint(Level level, double x, double y, double z) {
        return VsShipHide.hidesPoint(level, x, y, z);
    }

    @Override
    public String hidingDiagnostics() {
        return VsShipHide.sodiumPath();
    }

    @Override
    public OptionalLong releaseFromTeleportedShip(Entity entity) {
        return VsClientDragGuard.guard(entity);
    }

    @Override
    public List<String> describeShips(Minecraft client) {
        return VsClientDragGuard.describe(client);
    }

    @Override
    public Optional<Long> shipAt(Level level, double x, double y, double z) {
        return VsClientShipTransforms.shipAt(level, x, y, z);
    }

    @Override
    public void installDrawnFar(LongPredicate drawnFar) {
        VsShipHide.installDrawnFar(drawnFar);
    }

    @Override
    public boolean nearHullLoaded(Level level, long shipId) {
        return VsClientNearHulls.loaded(level, shipId);
    }

    @Override
    public double nearHullCoverage(Level level, long shipId) {
        return VsClientNearHulls.coverage(level, shipId);
    }

    @Override
    public List<HullBox> nearbyHulls(Level level, Vec3 at, double reach) {
        return VsNearHullBoxes.near(level, at, reach, HullBox::new);
    }

    @Override
    public void rememberWarpPlace(Level level, long shipId) {
        VsWarpRenderMotion.remember(level, shipId);
    }

    @Override
    public void forgetWarpPlace() {
        VsWarpRenderMotion.forgetPlace();
    }

    @Override
    public boolean startWarp(Level level, long shipId, WarpRenderMotion motion) {
        return VsWarpRenderMotion.start(level, shipId, motion);
    }

    @Override
    public void warpClock(LongSupplier frame) {
        VsWarpRenderMotion.clock(frame);
    }

    @Override
    public Optional<Matrix4dc> restShipToWorld(Level level, long shipId) {
        return VsWarpRenderMotion.restShipToWorld(level, shipId);
    }

    @Override
    public List<Long> shipsNear(Level level, double x, double y, double z, double within) {
        return VsClientShipTransforms.shipsNear(level, x, y, z, within);
    }

    @Override
    public LongSet activeColumns(Level level, long shipId) {
        return VsClientNearHulls.activeColumns(level, shipId);
    }

    @Override
    public boolean warpMoving(long shipId) {
        return VsWarpRenderMotion.moving(shipId);
    }

    @Override
    public void tidyWarpMotions(Level level) {
        VsWarpRenderMotion.tidy(level);
    }

    @Override
    public void clearWarpMotions(Level level) {
        VsWarpRenderMotion.clear(level);
    }

    @Override
    public Matrix4d warpToWorld(Vector3dc position, Vector3dc pivot, Quaterniondc rotation, Vector3dc scale,
            double[] offsets, Matrix4d dest) {
        return WarpRenderMatrix.toWorld(position, pivot, rotation, scale, offsets, dest);
    }
}
