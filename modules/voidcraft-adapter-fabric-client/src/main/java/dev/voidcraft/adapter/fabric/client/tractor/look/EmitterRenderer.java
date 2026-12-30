package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.tractor.TractorBeamClientState;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Stands in for a tractor emitter in the game's pass over block entities: it notes where the emitter is, and
 * {@link EmitterViews} draws it once the pass is over. Its block model is what is seen when our shaders cannot be had.
 *
 * @param <T> the emitter's block entity
 */
public final class EmitterRenderer<T extends BlockEntity> implements BlockEntityRenderer<T> {

    /** The end of each class's block name, by class; the standard one has none. */
    private static final List<String> GRADES = List.of("_light", "", "_capital", "_supercapital", "_strategic");
    private static final int SEEN_FROM = 256;

    /** What the server says of an emitter now. */
    @FunctionalInterface
    public interface Watch {
        EmitterMotion.Told told(BlockEntity emitter, float partialTick);
    }

    private final Watch watch;

    EmitterRenderer(Watch watch) {
        this.watch = watch;
    }

    @Override
    public void render(T emitter, float partialTick, PoseStack poses, MultiBufferSource buffers, int light,
            int overlay) {
        BlockState state = emitter.getBlockState();
        if (emitter.getLevel() == null || !TractorShaders.loaded() || !state.hasProperty(BlockStateProperties.FACING)) {
            return;
        }
        EmitterViews.see(emitter.getLevel(), emitter.getBlockPos(), state.getValue(BlockStateProperties.FACING),
                grade(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()), watch.told(emitter, partialTick),
                poses, TractorBeamClientState.seconds(partialTick), AccessibilityHolder.get().flashReduced());
    }

    static int grade(String block) {
        return Math.max(0, GRADES.indexOf(block.replaceFirst("^tractor_emitter", "")));
    }

    @Override
    public int getViewDistance() {
        return SEEN_FROM;
    }

    /** It is wider than its block. */
    @Override
    public boolean shouldRenderOffScreen(T emitter) {
        return true;
    }
}
