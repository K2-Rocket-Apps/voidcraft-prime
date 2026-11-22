package dev.voidcraft.adapter.vs.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.client.camera.VsPickBounds;
import net.minecraft.world.level.Level;
import org.joml.primitives.AABBdc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;

/**
 * ADR-0064 Amendment 1: a client pick judges each ship by where she is drawn ({@link VsPickBounds}).
 *
 * <p>Valkyrien Skies 2.4.11's {@code RaycastUtilsKt.clipIncludeShips} keeps ships whose newest world box meets the ray
 * and then casts into each through her render transform. On a client the first test used a box her speed times the
 * interpolation delay ahead of the second, so a hull climbing fast was skipped and the crosshair missed her deck. Both
 * filters now use the drawn box for a client ship; a server pick is unchanged. The target is named by string and the
 * call sites by owner and name only, so no Valkyrien Skies implementation type is linked and no Minecraft type has to
 * be remapped in a target. {@code VsPickBoundsContractTest} pins both call sites against the pinned jar.
 */
@Mixin(targets = "org.valkyrienskies.mod.common.world.RaycastUtilsKt", remap = false)
public abstract class RaycastRenderBoundsMixin {

    @WrapOperation(method = "clipIncludeShips", at = @At(value = "INVOKE",
            target = "Lorg/valkyrienskies/mod/common/VSGameUtilsKt;getShipsIntersecting"), remap = false)
    private static Iterable<Ship> voidcraft$drawnShipsToo(Level level, AABBdc pick,
            Operation<Iterable<Ship>> original) {
        Iterable<Ship> found = original.call(level, pick);
        if (level == null || !level.isClientSide()) {
            return found;
        }
        return VsPickBounds.candidates(found, original.call(level, VsPickBounds.searchBox(pick)),
                RaycastRenderBoundsMixin::voidcraft$drawn, pick);
    }

    @WrapOperation(method = "clipIncludeShips", at = @At(value = "INVOKE",
            target = "Lorg/valkyrienskies/core/api/ships/Ship;getWorldAABB()Lorg/joml/primitives/AABBdc;"),
            remap = false)
    private static AABBdc voidcraft$drawnBox(Ship ship, Operation<AABBdc> original) {
        return VsPickBounds.boundsFor(voidcraft$drawn(ship), original.call(ship));
    }

    private static AABBdc voidcraft$drawn(Ship ship) {
        return ship instanceof ClientShip client ? client.getRenderAABB() : null;
    }
}
