package dev.voidcraft.adapter.fabric.space;

import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.BedBlock;

/**
 * ADR-0107 D4: a bed in voidcraft:space does nothing but say so — no sleep, no respawn point, and
 * no explosion.
 *
 * <p>The refusal is a use-block callback, which runs before {@code BedBlock.use} and so before any
 * of vanilla's bed logic. A review found the first revision listening on the sleep event, which
 * vanilla only reaches after its own {@code natural} check has already refused silently, so the
 * message never showed. The dimension type keeps {@code bed_works: true} as a second guard: if
 * anything ever reached vanilla's bed logic here, it would refuse rather than explode.
 */
public final class SpaceBeds {

    private SpaceBeds() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.dimension().equals(SpaceDimension.LEVEL)
                    || !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof BedBlock)
                    || player.isSecondaryUseActive()) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide()) {
                player.displayClientMessage(Component.translatable("voidcraft.space.cannot_sleep"), true);
            }
            return InteractionResult.SUCCESS;
        });
    }

    /** What a bed answers in a world where nobody can sleep; empty where beds are vanilla's own business. */
    static Optional<String> refusal(ResourceLocation dimension) {
        return dimension.equals(SpaceDimension.ID) ? Optional.of("voidcraft.space.cannot_sleep") : Optional.empty();
    }
}
