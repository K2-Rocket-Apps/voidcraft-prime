package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsEntityDragging;
import dev.voidcraft.adapter.vs.profile.VsServerWork;
import java.util.Locale;
import java.util.OptionalDouble;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * ADR-0171 Amendment 9: a ship's teleport drags nobody. Valkyrien Skies 2.4.11's {@code EntityDragger} moves every
 * entity that stood on a ship in the last 25 ticks by the change between her previous and current transform, on the
 * server ({@code MinecraftServer.tickServer}'s tail) and on each client ({@code Minecraft.tick}'s tail, right after the
 * client ship world's {@code postTick} has put her network transform in place). After a warp move that change is the
 * whole jump, so whoever had just stepped off her was carried into the corridor with her. Here, at the head of the
 * dragger and so after the transforms are in place, an entity whose ship has just teleported forgets her; whoever her
 * move carries is placed by the server. The target is named by string, so no Valkyrien Skies implementation type is
 * linked; {@code VsTeleportDragContractTest} pins it and the order of the calls round it against 2.4.11.
 */
@Mixin(targets = "org.valkyrienskies.mod.common.util.EntityDragger", remap = false)
abstract class VsTeleportDragMixin {

    @Unique
    private static final Logger VOIDCRAFT$LOGGER = LoggerFactory.getLogger("voidcraft/drag");

    @Inject(method = "dragEntitiesWithShips(Ljava/lang/Iterable;Z)V", at = @At("HEAD"), remap = false)
    private void voidcraft$noTeleportDrags(Iterable<Entity> entities, boolean preTick, CallbackInfo callback) {
        VsServerWork.voidcraftEnter();
        try {
            voidcraft$forgetTeleports(entities);
        } finally {
            VsServerWork.voidcraftLeave();
        }
    }

    @Unique
    private static void voidcraft$forgetTeleports(Iterable<Entity> entities) {
        for (Entity entity : entities) {
            Long ship = entity instanceof Player ? voidcraft$shipOf(entity) : null;
            int since = ship == null ? 0 : voidcraft$ticksSince(entity);
            OptionalDouble jump = VsEntityDragging.forgetTeleported(entity);
            if (jump.isPresent() && ship != null) {
                VOIDCRAFT$LOGGER.info(String.format(Locale.ROOT, "VS-DRAG side=%s player=%s ship=%d jump=%.0f m"
                        + " ticksSinceOnHer=%d at=(%.1f, %.1f, %.1f): not carried by her teleport",
                        entity.level().isClientSide() ? "client" : "server",
                        ((Player) entity).getScoreboardName(), ship,
                        jump.getAsDouble(), since, entity.getX(), entity.getY(), entity.getZ()));
            }
        }
    }

    @Unique
    private static Long voidcraft$shipOf(Entity entity) {
        return entity instanceof IEntityDraggingInformationProvider provider
                ? provider.getDraggingInformation().getLastShipStoodOn() : null;
    }

    @Unique
    private static int voidcraft$ticksSince(Entity entity) {
        return entity instanceof IEntityDraggingInformationProvider provider
                ? provider.getDraggingInformation().getTicksSinceStoodOnShip() : 0;
    }
}
