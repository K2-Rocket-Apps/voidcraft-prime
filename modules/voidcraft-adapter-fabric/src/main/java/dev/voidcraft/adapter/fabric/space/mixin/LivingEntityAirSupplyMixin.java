package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem;
import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0107: in vacuum the air bar shows the suit's tank, set by the life-support hook only when it
 * changes. Vanilla adds four air a tick to anyone out of water, on both sides:
 *
 * <ul>
 *   <li>On the <b>server</b>, the hook and vanilla changing it twice a tick sent an entity-data packet
 *       every tick (a review found it), so in vacuum vanilla's refill is held.
 *   <li>On the <b>client</b>, refilling locally between the server's updates showed a full bar to a
 *       player being killed by vacuum (a second review found it), so in voidcraft:space a player's
 *       own client never refills: the server's value, refill included, is the only one.
 * </ul>
 *
 * <p>Vanilla also takes one air a tick from anyone whose head is under water, on both sides, and hurts them when it
 * runs out. A player in a sealed suit with air in its tank breathes that instead, so neither side takes any: the
 * server knows from the hook, a player's own client from the suit it sees them wear.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityAirSupplyMixin {

    @Inject(method = "increaseAirSupply", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noRefillInVacuum(int air, CallbackInfoReturnable<Integer> callback) {
        Object self = this;
        if (self instanceof ServerPlayer player && SpaceWeightless.isInVacuum(player)) {
            callback.setReturnValue(air);
        } else if (self instanceof Player player && player.level().isClientSide()
                && (player.level().dimension().equals(SpaceDimension.LEVEL) || airlessPlanet(player))) {
            callback.setReturnValue(air);
        }
    }

    @Inject(method = "decreaseAirSupply", at = @At("HEAD"), cancellable = true)
    private void voidcraft$breathesTheTank(int air, CallbackInfoReturnable<Integer> callback) {
        if ((Object) this instanceof Player player && breathesTank(player)) {
            callback.setReturnValue(air);
        }
    }

    private static boolean breathesTank(Player player) {
        if (player instanceof ServerPlayer onServer) {
            return SpaceWeightless.isOnTank(onServer);
        }
        return SpaceSuitRegistrations.isSealed(player) && SpaceSuitRegistrations.wornTank(player)
                .filter(tank -> SpaceSuitItem.tankTicks(tank) > 0).isPresent();
    }

    /** A planet surface whose open air cannot be breathed (ADR-0176): the client must not refill there either. */
    private static boolean airlessPlanet(Player player) {
        var level = player.level().dimension().location();
        return dev.voidcraft.model.planet.PlanetProfiles.bySurface(
                new dev.voidcraft.model.space.DimensionKey(level.getNamespace(), level.getPath()))
                .map(profile -> !profile.breathable()).orElse(false);
    }
}
