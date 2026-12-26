package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.vs.client.camera.VsDrawnShips;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.space.VsClientShipContact;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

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
    public List<Long> shipsNear(Level level, double x, double y, double z, double reach) {
        return VsClientShipTransforms.shipsNear(level, x, y, z, reach);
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
}
