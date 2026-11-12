package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.block.BlockProperties;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The one place a Minecraft block state's properties other than its facing become Voidcraft {@link BlockProperties}
 * and back (ADR-0144).
 *
 * <p>The read half answers for <i>any</i> block, and names no Voidcraft block, for the reason
 * {@link VsBlockFacings#facingOf} gives: a boundary whose job is to report what was placed does not know what was
 * placed. Each property is spelled as Minecraft spells it ({@link Property#getName(Comparable)} for the value), which
 * is also what {@link Property#getValue(String)} parses, so the write half is the exact inverse and a value the block
 * type does not allow is not a state at all.
 *
 * <p>The write half follows the facing's rule: a property the block does not declare, or a value it refuses, is
 * <b>ignored</b>, not refused, because the plan was authored in a module that cannot know which properties a block
 * type declares. The facing property is skipped on the way out and never touched on the way in: it has its own field
 * and {@link VsBlockFacings} owns it.
 */
public final class VsBlockProperties {

    private VsBlockProperties() {
    }

    /**
     * The properties a block state carries, less its facing.
     *
     * @param state the state
     * @return its properties by name; {@link BlockProperties#NONE} for a block that declares none besides a facing
     */
    public static BlockProperties of(BlockState state) {
        Objects.requireNonNull(state, "state");
        Collection<Property<?>> declared = state.getProperties();
        if (declared.isEmpty()) {
            return BlockProperties.NONE;
        }
        Optional<DirectionProperty> facing = VsBlockFacings.facingProperty(declared);
        Map<String, String> values = new TreeMap<>();
        for (Property<?> property : declared) {
            if (facing.isPresent() && property.equals(facing.orElseThrow())) {
                continue;
            }
            values.put(property.getName(), valueName(state, property));
        }
        return BlockProperties.of(values);
    }

    /**
     * The same state with the named properties set, or unchanged where there is nothing to set.
     *
     * @param state the state to adjust, normally a default state already pointing the right way
     * @param properties the properties to apply
     * @return the adjusted state, {@code state} itself when {@code properties} names nothing it can take
     */
    public static BlockState apply(BlockState state, BlockProperties properties) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(properties, "properties");
        if (properties.isEmpty()) {
            return state;
        }
        BlockState adjusted = state;
        Optional<DirectionProperty> facing = VsBlockFacings.facingProperty(state.getProperties());
        for (Property<?> property : state.getProperties()) {
            String wanted = properties.values().get(property.getName());
            if (wanted == null || facing.isPresent() && property.equals(facing.orElseThrow())) {
                continue;
            }
            adjusted = withValue(adjusted, property, wanted);
        }
        return adjusted;
    }

    /**
     * Whether a block written to a world came out as the plan meant.
     *
     * <p>Exactly equal always counts. When the plan named state properties, a block of the same type and facing that
     * differs from the request only in those properties counts as well: some blocks rewrite their own state as they
     * are placed (a hopper resets {@code enabled} from the redstone beside it, redstone dust takes its
     * {@code power}), and ADR-0144 D3 says a property the platform will not hold is ignored, never refused. A plan that
     * named no properties is held to the old rule, so every existing caller is checked exactly as before.
     *
     * @param desired the state the plan asked for
     * @param actual the state the world holds after the write
     * @param requested the properties the plan named
     * @return true when the write took
     */
    public static boolean settledAs(BlockState desired, BlockState actual, BlockProperties requested) {
        Objects.requireNonNull(desired, "desired");
        Objects.requireNonNull(actual, "actual");
        Objects.requireNonNull(requested, "requested");
        if (desired.equals(actual)) {
            return true;
        }
        return !requested.isEmpty() && desired.getBlock() == actual.getBlock()
                && VsBlockFacings.facingOf(desired).equals(VsBlockFacings.facingOf(actual));
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static <T extends Comparable<T>> BlockState withValue(
            BlockState state, Property<T> property, String valueName) {
        return property.getValue(valueName).map(value -> state.setValue(property, value)).orElse(state);
    }
}
