package dev.voidcraft.adapter.fabric.shield;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.shield.ShieldEmitterMount;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * A shield emitter block that remembers a player put it there (ADR-0048 Amendment 1).
 *
 * <p>An emitter a player places helps the face of the hull it is on: anywhere on top of the ship, her Dorsal face;
 * anywhere on her bow, her Forward face. Which way the block is turned does not matter, and it has no facing.
 * {@code ShieldSystem} reads the hull around the emitter to decide ({@link ShieldEmitterMount}).
 *
 * <p>{@link #PLACED} is what keeps every existing emitter where it was. Its default is {@code false}: an emitter a hull
 * generator builds, and every emitter of a world saved before this block had the property, loads with it false and
 * keeps the face its position against the field box implies, exactly as before.
 */
public final class ShieldEmitterBlock extends ComponentClassBlock {

    /** Whether a player placed this emitter, so the hull around it decides its face. */
    public static final BooleanProperty PLACED = BooleanProperty.create(ShieldEmitterMount.PLACED_PROPERTY);

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public ShieldEmitterBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(stateDefinition.any().setValue(PLACED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PLACED);
    }

    /** Placed by a player: it helps whichever face of the hull it is on. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(PLACED, true);
    }
}
