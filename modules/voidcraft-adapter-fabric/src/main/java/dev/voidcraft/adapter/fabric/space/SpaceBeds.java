package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BedBlock;

/**
 * ADR-0107 D4: a bed in voidcraft:space, and on the surface of Luna or Mars, does nothing but say so — no sleep, no
 * respawn point, and no explosion. A bed aboard a ship is in the world the ship is in, so it answers the same way.
 *
 * <p>The refusal is a use-block callback, which runs before {@code BedBlock.use} and so before any
 * of vanilla's bed logic. A review found the first revision listening on the sleep event, which
 * vanilla only reaches after its own {@code natural} check has already refused silently, so the
 * message never showed. These dimension types keep {@code bed_works: true} as a second guard: if
 * anything ever reached vanilla's bed logic here, it would refuse rather than explode.
 */
public final class SpaceBeds {

    private SpaceBeds() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(level.getBlockState(hit.getBlockPos()).getBlock() instanceof BedBlock) || placesInstead(player)) {
                return InteractionResult.PASS;
            }
            Optional<String> refusal = refusal(level.dimension().location());
            if (refusal.isEmpty()) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide()) {
                player.displayClientMessage(Component.translatable(refusal.get()), true);
            }
            return InteractionResult.SUCCESS;
        });
    }

    /**
     * What a bed answers in a world where nobody can sleep.
     *
     * @param dimension the world the bed is in
     * @return the message's translation key, empty where beds are vanilla's own business
     */
    static Optional<String> refusal(ResourceLocation dimension) {
        if (dimension.equals(SpaceDimension.ID)) {
            return Optional.of("voidcraft.space.cannot_sleep");
        }
        return PlanetProfiles.bySurface(new DimensionKey(dimension.getNamespace(), dimension.getPath()))
                .map(profile -> "voidcraft.planet.cannot_sleep");
    }

    /** Vanilla's own rule: a sneaking player uses what they hold on the bed, but with empty hands they use the bed. */
    private static boolean placesInstead(Player player) {
        return player.isSecondaryUseActive()
                && !(player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty());
    }
}
