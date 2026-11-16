package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.model.component.ComponentGrade;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * The flak turret's client side (Issue #716): its two receivers, its once-a-tick advance and its renderer.
 */
public final class FlakTurretClient {

    private FlakTurretClient() {
    }

    /** Registers everything. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.SHOT_CHANNEL, (client, handler, buf, sender) -> {
            FlakTurretPackets.Shot shot;
            try {
                shot = FlakTurretPackets.readShot(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            if (shot.grade() < 0 || shot.grade() >= ComponentGrade.values().length) {
                return;
            }
            client.execute(() -> FlakTurretClientState.shot(BlockPos.asLong(shot.x(), shot.y(), shot.z()),
                    shot.barrageIndex(), shot.headingX(), shot.headingY(), shot.headingZ(),
                    ComponentGrade.values()[shot.grade()]));
        });
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.STATUS_CHANNEL,
                (client, handler, buf, sender) -> {
                    FlakTurretPackets.Status status;
                    try {
                        status = FlakTurretPackets.readStatus(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> {
                        for (FlakTurretPackets.Turret turret : status.turrets()) {
                            FlakTurretClientState.status(BlockPos.asLong(turret.x(), turret.y(), turret.z()),
                                    turret.aimX(), turret.aimY(), turret.aimZ(), turret.tracking(), turret.charge());
                        }
                    });
                });
        ClientTickEvents.END_CLIENT_TICK.register(FlakTurretClient::tick);
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(FlakTurretClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(FlakTurretClientState::reset));
        FlakCannonRenderer.registerAll();
    }

    private static void tick(Minecraft client) {
        if (client.isPaused()) {
            return;
        }
        var level = client.level;
        FlakTurretClientState.advance(pos -> level == null ? null
                : FlakCannonRenderer.mountOf(level.getBlockState(BlockPos.of(pos))),
                AccessibilityHolder.get().motionReduced());
    }
}
