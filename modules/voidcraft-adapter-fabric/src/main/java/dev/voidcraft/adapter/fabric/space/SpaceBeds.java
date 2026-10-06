package dev.voidcraft.adapter.fabric.space;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

/**
 * ADR-0107 D4: a bed in voidcraft:space does nothing but say so — no sleep, no respawn point, and
 * no explosion.
 *
 * <p>The dimension type sets {@code bed_works: true} only so vanilla does not blow the bed up (it
 * would hole the hull it stands on); this refusal is then what actually decides, ahead of
 * vanilla's own checks and before a respawn point could be set.
 */
public final class SpaceBeds {

    private SpaceBeds() {
    }

    public static void register() {
        EntitySleepEvents.ALLOW_SLEEPING.register((player, pos) -> {
            if (!player.level().dimension().equals(SpaceDimension.LEVEL)) {
                return null;
            }
            player.displayClientMessage(Component.translatable("voidcraft.space.cannot_sleep"), true);
            return Player.BedSleepingProblem.OTHER_PROBLEM;
        });
    }
}
