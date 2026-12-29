package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.vs.VsEntityDragging;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.internal.ships.VsiQueryableShipData;
import org.valkyrienskies.core.internal.world.VsiPlayer;
import org.valkyrienskies.mod.common.networking.PacketEntityShipMotion;
import org.valkyrienskies.mod.common.networking.PacketPlayerShipMotion;
import org.valkyrienskies.mod.common.util.MinecraftPlayer;

/**
 * ADR-0171 Amendment 9: a position on a ship, reported in one of her frames, is never applied in another.
 *
 * <p>While Valkyrien Skies 2.4.11 drags a client's player (for 25 ticks after it last stood on a ship) the client sends
 * its position in that ship's frame ({@code PacketPlayerShipMotion}), made with the transform the client holds, and the
 * server's handler puts the player where the ship's <em>current</em> server transform takes that point. Between a warp
 * move on the server and the client receiving her new transform, every such report was made in the frame she left: a
 * player who had climbed off her just before the jump was put beside her in the corridor, and one placed aboard before
 * the client heard of her move was put a second jump further on. Valkyrien Skies switches the server's own movement
 * checks off, so nothing stopped either. A player driving a vehicle the ship drags (a boat or a minecart on her deck)
 * sends the vehicle's position the same way ({@code PacketEntityShipMotion}), and its handler has the same flaw.
 *
 * <p>Each handler looks the ship up once before it moves anyone and moves nobody when she is not found. A report that
 * would move a player or their vehicle further than any ship flies in a tick
 * ({@link VsEntityDragging#TELEPORT_METRES}) was made in another of her frames: the lookup is answered as not found,
 * so the handler leaves them where the server has them, and they forget her as the dragger would.
 * {@code VsTeleportDragContractTest} pins both handlers' shape.
 */
@Mixin(targets = "org.valkyrienskies.mod.common.networking.VSGamePackets", remap = false)
abstract class VsShipReportFrameMixin {

    @Unique
    private static final Logger VOIDCRAFT$LOGGER = LoggerFactory.getLogger("voidcraft/drag");
    @Unique
    private static final long VOIDCRAFT$LOG_NANOS = 1_000_000_000L;
    /**
     * When each player's last refused report was logged; a refusal lasts until their client hears of her move. Written
     * on the server thread, where {@code VsPacketServerThreadMixin} (ADR-0080) hands every Valkyrien Skies packet, and
     * concurrent all the same, so that a handler run anywhere else could not corrupt it.
     */
    @Unique
    private static final Map<UUID, long[]> VOIDCRAFT$LOGGED = new ConcurrentHashMap<>();

    @WrapOperation(method = "registerHandlers$lambda$11$lambda$8", remap = false, at = @At(value = "INVOKE",
            target = "Lorg/valkyrienskies/core/internal/ships/VsiQueryableShipData;getById(J)"
                    + "Lorg/valkyrienskies/core/api/ships/Ship;", remap = false))
    private static Ship voidcraft$onlyInHerFrame(VsiQueryableShipData<?> ships, long id, Operation<Ship> original,
            @Local(argsOnly = true) PacketPlayerShipMotion motion, @Local(argsOnly = true) VsiPlayer reporter) {
        Ship ship = original.call(ships, id);
        Player player = voidcraft$player(reporter);
        return ship == null || player == null ? ship
                : voidcraft$inHerFrame(ship, id, player, player, motion.getX(), motion.getY(), motion.getZ());
    }

    @WrapOperation(method = "registerHandlers$lambda$11$lambda$9", remap = false, at = @At(value = "INVOKE",
            target = "Lorg/valkyrienskies/core/internal/ships/VsiQueryableShipData;getById(J)"
                    + "Lorg/valkyrienskies/core/api/ships/Ship;", remap = false))
    private static Ship voidcraft$vehicleOnlyInHerFrame(VsiQueryableShipData<?> ships, long id,
            Operation<Ship> original, @Local(argsOnly = true) PacketEntityShipMotion motion,
            @Local(argsOnly = true) VsiPlayer reporter) {
        Ship ship = original.call(ships, id);
        Player player = voidcraft$player(reporter);
        Entity vehicle = player == null ? null : player.level().getEntity(motion.getEntityID());
        return ship == null || vehicle == null ? ship
                : voidcraft$inHerFrame(ship, id, player, vehicle, motion.getX(), motion.getY(), motion.getZ());
    }

    @Unique
    private static Player voidcraft$player(VsiPlayer reporter) {
        return reporter instanceof MinecraftPlayer wrapper ? wrapper.getPlayer() : null;
    }

    /** @return the ship, or null when the reported point, in her frame, is a jump from where the server has it */
    @Unique
    private static Ship voidcraft$inHerFrame(Ship ship, long id, Player reporter, Entity moved, double x, double y,
            double z) {
        Vector3d to = ship.getShipToWorld().transformPosition(new Vector3d(x, y, z));
        Vector3d at = new Vector3d(moved.getX(), moved.getY(), moved.getZ());
        if (!VsEntityDragging.teleported(to, at)) {
            return ship;
        }
        VsEntityDragging.forget(moved);
        voidcraft$log(reporter, moved == reporter ? "player" : "vehicle " + moved.getType().toShortString(), id, at,
                to);
        return null;
    }

    @Unique
    private static void voidcraft$log(Player player, String what, long ship, Vector3d at, Vector3d to) {
        long now = System.nanoTime();
        long[] last = VOIDCRAFT$LOGGED.computeIfAbsent(player.getUUID(), ignored -> new long[] {now
                - VOIDCRAFT$LOG_NANOS, 0});
        last[1]++;
        if (now - last[0] < VOIDCRAFT$LOG_NANOS) {
            return;
        }
        VOIDCRAFT$LOGGER.info(String.format(Locale.ROOT, "VS-REPORT player=%s moved=%s ship=%d refused=%d: a position"
                + " in another of her frames would have put them %.0f m away at (%.1f, %.1f, %.1f); kept at"
                + " (%.1f, %.1f, %.1f)", player.getScoreboardName(), what, ship, last[1], at.distance(to),
                to.x, to.y, to.z, at.x, at.y, at.z));
        last[0] = now;
        last[1] = 0;
        if (VOIDCRAFT$LOGGED.size() > 256) {
            VOIDCRAFT$LOGGED.clear();
        }
    }
}
