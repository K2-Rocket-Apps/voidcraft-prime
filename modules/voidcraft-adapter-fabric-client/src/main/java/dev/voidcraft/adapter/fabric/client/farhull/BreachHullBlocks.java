package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.client.farhull.FarHullBlockStore;
import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * ADR-0182 Amendment 2: the outside blocks of one ship a break-in shows this client, as the game's own block states,
 * for the picture to draw in her far hull's place once they are {@link #complete()}. Made from what
 * {@link FarHullBlockStore} holds, which is keyed by her engine id and incarnation as the break-in store is and
 * dropped with it ({@link FarHullClient#breachBlocks}). Cells are ship-local: the grid her far hull's levels are on,
 * block {@code (x, y, z)} filling {@code [x, x + 1)} on each axis.
 *
 * <p>Only her exterior shell is here, and one block more behind every see-through one: where nothing was sent,
 * {@link #at} answers air, inside her as outside her. No block entity, inventory or name ever comes. A kind of block
 * this client's registry does not know (it would not have joined such a server) is air too, and counted.
 *
 * <p>Immutable once made; the client thread's, which is the render thread.
 */
public final class BreachHullBlocks {

    /**
     * One section of her that holds at least one block.
     *
     * @param min its lowest cell, ship-local, a multiple of 16 on each axis
     * @param blocks how many blocks it holds
     */
    public record Section(BlockCell min, int blocks) {
        public Section {
            Objects.requireNonNull(min, "min");
        }
    }

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private final FarHullBlockStore.Blocks blocks;
    private final long version;
    private final BlockState[] states;
    private final List<Section> sections;
    private final int unknown;

    private BreachHullBlocks(FarHullBlockStore.Blocks blocks, long version) {
        this.blocks = blocks;
        this.version = version;
        List<FarHullBlocksWire.State> palette = blocks.palette();
        this.states = new BlockState[palette.size()];
        int strangers = 0;
        for (int i = 0; i < palette.size(); i++) {
            Optional<BlockState> state = stateOf(palette.get(i));
            states[i] = state.orElse(AIR);
            strangers += state.isEmpty() ? 1 : 0;
        }
        this.unknown = strangers;
        List<Section> list = new ArrayList<>();
        for (FarHullBlocksWire.Cells cells : blocks.sections()) {
            list.add(new Section(cells.min(), cells.blocks()));
        }
        this.sections = List.copyOf(list);
    }

    /**
     * @param shown what the store holds of her now
     * @return her blocks as block states
     */
    static BreachHullBlocks of(FarHullBlockStore.Shown shown) {
        Objects.requireNonNull(shown, "shown");
        return new BreachHullBlocks(shown.blocks(), shown.version());
    }

    /**
     * One state as the server sent it, made the game's own: its block by id, then each property it names that the
     * block has, at the value it names when that is one of the property's. A property the block lacks, or a value it
     * does not take, is left at the block's default.
     *
     * @param state the wire's state
     * @return the block state, or empty when the registry does not know the block
     */
    static Optional<BlockState> stateOf(FarHullBlocksWire.State state) {
        ResourceLocation id = ResourceLocation.tryParse(state.block());
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
            return Optional.empty();
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        BlockState made = block.defaultBlockState();
        for (Map.Entry<String, String> property : state.properties().entrySet()) {
            Property<?> named = block.getStateDefinition().getProperty(property.getKey());
            if (named != null) {
                made = with(made, named, property.getValue());
            }
        }
        return Optional.of(made);
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(state);
    }

    /** @return her engine id */
    public long id() {
        return blocks.id();
    }

    /** @return the incarnation these are of, the break-in store's */
    public int incarnation() {
        return blocks.incarnation();
    }

    /** @return her shell's revision: a newer one fills in beside a complete one and takes its place once whole */
    public int revision() {
        return blocks.revision();
    }

    /** @return the lowest cell of her bounds, ship-local */
    public BlockCell min() {
        return blocks.min();
    }

    /** @return the highest cell of her bounds, ship-local, inclusive */
    public BlockCell max() {
        return blocks.max();
    }

    /**
     * @param x a ship-local cell
     * @param y a ship-local cell
     * @param z a ship-local cell
     * @return the block there, or air where nothing was sent (inside her, outside her bounds, or a kind unknown here)
     */
    public BlockState at(int x, int y, int z) {
        BlockCell min = blocks.min();
        BlockCell max = blocks.max();
        if (x < min.x() || y < min.y() || z < min.z() || x > max.x() || y > max.y() || z > max.z()) {
            return AIR;
        }
        int value = blocks.value(x, y, z);
        return value == 0 ? AIR : states[value - 1];
    }

    /** @return her sections that hold blocks and have come, in the order they came: the ones to mesh */
    public List<Section> sections() {
        return sections;
    }

    /** @return how many blocks have come */
    public int blocks() {
        return blocks.blocks();
    }

    /**
     * @return a number that changes whenever more of her comes, or a newer revision takes her place: a mesh made at
     *     one version is current while it holds
     */
    public long version() {
        return version;
    }

    /** @return whether every piece of this revision has come: until then her far hull is drawn, not these */
    public boolean complete() {
        return blocks.complete();
    }

    /** @return how many of her kinds of block this client's registry does not know, drawn as air */
    public int unknownKinds() {
        return unknown;
    }
}
