package dev.voidcraft.adapter.fabric.shield;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * A shield emitter block that remembers which face of the hull a player put it on (ADR-0048 Amendment 1).
 *
 * <p>An emitter a player places is aimed at the side of the block it was placed against: set on the roof it faces
 * up, and serves the Dorsal face; set on the port wall it faces port. Before this, every emitter's face was derived
 * from its position against the ship's fitted field box, and on a flat hull such as the Endeavour that box gives
 * the roof's middle strip to Dorsal and the rest of the roof to her sides, bow and stern: thirty emitters set on her
 * roof made a Dorsal face of nineteen.
 *
 * <p>{@link #AIMED} is what keeps every existing emitter where it was. Its default is {@code false}, so an emitter
 * from a world saved before this block had a facing, and every emitter a hull generator builds without naming a
 * facing, loads unaimed: the adapter reports no facing for it and its face is still derived from its position,
 * exactly as before. Only a placement, the orientation dialog, or a restoration that names a facing aims one.
 */
public final class ShieldEmitterBlock extends ComponentClassBlock {

    /** The side of the hull the emitter shields, in the ship's own frame aboard a ship. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** Whether {@link #FACING} was chosen, by a placement or the orientation dialog; false means "by position". */
    public static final BooleanProperty AIMED = BooleanProperty.create("aimed");

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public ShieldEmitterBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, net.minecraft.core.Direction.UP)
                .setValue(AIMED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, AIMED);
    }

    /** Placed against a face, the emitter shields that side: the clicked face points away from what it sits on. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getClickedFace()).setValue(AIMED, true);
    }
}
