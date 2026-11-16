package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.client.projectile.FlakFxRenderer;
import dev.voidcraft.adapter.fabric.client.projectile.FlakFxState;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.client.weapon.FlakBurstPlan;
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
            ComponentGrade grade = ComponentGrade.values()[shot.grade()];
            client.execute(() -> {
                FlakTurretClientState.shot(BlockPos.asLong(shot.x(), shot.y(), shot.z()), shot.barrageIndex(),
                        shot.headingX(), shot.headingY(), shot.headingZ(), grade);
                FlakFxState.shell(shot.shellId(), grade);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(FlakTurretPackets.BURST_CHANNEL, (client, handler, buf, sender) -> {
            FlakTurretPackets.Burst burst;
            try {
                burst = FlakTurretPackets.readBurst(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            if (burst.grade() < 0 || burst.grade() >= ComponentGrade.values().length) {
                return;
            }
            ComponentGrade grade = ComponentGrade.values()[burst.grade()];
            client.execute(() -> FlakFxState.burst(burst.shellId(), burst.x(), burst.y(), burst.z(), grade,
                    quality()));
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
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(FlakTurretClient::reset));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(FlakTurretClient::reset));
        FlakCannonRenderer.registerAll();
        FlakFxRenderer.registerAll();
    }

    /** @return the flak effect quality the player's graphics preset stands for */
    public static FlakBurstPlan.Quality quality() {
        return FlakBurstPlan.Quality.fromImpactSequences(
                GraphicsSettingsHolder.get().profile().targets().impactSequences());
    }

    private static void reset() {
        FlakTurretClientState.reset();
        FlakFxState.reset();
    }

    private static void tick(Minecraft client) {
        if (client.isPaused()) {
            return;
        }
        FlakFxState.advance();
        var level = client.level;
        FlakTurretClientState.advance(pos -> level == null ? null
                : FlakCannonRenderer.mountOf(level.getBlockState(BlockPos.of(pos))),
                AccessibilityHolder.get().motionReduced());
    }
}
