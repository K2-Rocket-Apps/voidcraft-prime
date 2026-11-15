package dev.voidcraft.adapter.fabric.appearance;

import java.util.Objects;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The rules for which blocks can be restyled, which blocks can be worn as an appearance, and how a worn appearance
 * follows the real block's own state.
 *
 * <p>Both sides use these: the server to decide a request, the client to draw what the server decided and to count
 * and preview a selection before it is sent.
 */
public final class AppearanceStates {

    private AppearanceStates() {
    }

    /**
     * Whether a placed block can be given another appearance. Only blocks drawn as a baked model can: the chunk
     * mesh is what an appearance replaces, so a block drawn some other way (a fluid, a chest drawn by its block
     * entity renderer, an invisible block) has nothing to replace.
     *
     * @param real the placed block
     * @return true when it can be restyled
     */
    public static boolean canRestyle(BlockState real) {
        return !real.isAir() && real.getRenderShape() == RenderShape.MODEL;
    }

    /**
     * Whether a block can be worn as an appearance: any registered block, vanilla, Voidcraft or another mod's,
     * that is drawn as a baked model.
     *
     * @param appearance the candidate
     * @return true when it can be worn
     */
    public static boolean canWear(BlockState appearance) {
        return !appearance.isAir() && appearance.getRenderShape() == RenderShape.MODEL;
    }

    /**
     * The state to draw for a restyled block: the appearance, with every property the real block shares by name
     * and value copied onto it. A log worn as another log keeps its axis, stairs keep their facing and shape, and a
     * door worn as another door still opens.
     *
     * @param appearance the worn appearance
     * @param real the block the cell holds
     * @return the state to draw
     */
    public static BlockState merged(BlockState appearance, BlockState real) {
        Objects.requireNonNull(appearance, "appearance");
        Objects.requireNonNull(real, "real");
        BlockState result = appearance;
        for (Property<?> property : appearance.getProperties()) {
            Property<?> source = real.getBlock().getStateDefinition().getProperty(property.getName());
            if (source == null) {
                continue;
            }
            result = copy(result, property, real.getValue(source));
        }
        return result;
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState state, Property<T> property, Object value) {
        if (!property.getValueClass().isInstance(value) || !property.getPossibleValues().contains(value)) {
            return state;
        }
        return state.setValue(property, property.getValueClass().cast(value));
    }
}
