package dev.voidcraft.adapter.fabric.orientation;

import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * The orientation dialog's menu: which block, which facings it allows, and — on the server — the
 * one thing a click may do, which is to turn that block.
 *
 * <p>A button id is a {@link Direction}'s ordinal. The server never trusts the client for anything
 * but the choice: it re-reads the block at the position the dialog opened on, refuses a facing the
 * block does not allow, refuses a player who may not build there or is out of reach of where the block
 * is now — aboard a flying ship, its current world position, not where the dialog was opened — and
 * then sets the block state exactly as placing the block turned that way would have.
 */
public final class OrientationMenu extends AbstractContainerMenu {

    private final BlockPos pos;
    private final Block block;
    private final boolean onShip;
    private final List<Direction> choices;
    private final Level level;

    private OrientationMenu(int syncId, BlockPos pos, Block block, boolean onShip, List<Direction> choices,
            Level level) {
        super(OrientationRegistrations.menuType(), syncId);
        this.pos = pos;
        this.block = block;
        this.onShip = onShip;
        this.choices = List.copyOf(choices);
        this.level = level;
    }

    /**
     * The server's menu, for a block the player just used.
     *
     * @param syncId the sync id
     * @param player the player
     * @param pos where the block is stored (a shipyard position when it is aboard a ship)
     * @param onShip whether the block belongs to a ship
     * @return the menu, or empty when the block has no facing the dialog may turn
     */
    static Optional<OrientationMenu> server(int syncId, Player player, BlockPos pos, boolean onShip) {
        BlockState state = player.level().getBlockState(pos);
        return OrientationChoices.facingOf(state).map(property -> new OrientationMenu(syncId, pos.immutable(),
                state.getBlock(), onShip, OrientationChoices.choices(property), player.level()));
    }

    /**
     * The client's menu, from what the server wrote when it opened it.
     *
     * @param syncId the sync id
     * @param inventory the player's inventory
     * @param buf the opening data
     * @return the menu
     */
    static OrientationMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        boolean onShip = buf.readBoolean();
        Level level = inventory.player.level();
        BlockState state = level.getBlockState(pos);
        List<Direction> choices = OrientationChoices.facingOf(state).map(OrientationChoices::choices)
                .orElse(List.of());
        return new OrientationMenu(syncId, pos, state.getBlock(), onShip, choices, level);
    }

    /** @return where the block is stored */
    public BlockPos pos() {
        return pos;
    }

    /** @return whether the block is aboard a ship, so its sides are named by the ship's */
    public boolean onShip() {
        return onShip;
    }

    /** @return the facings the block allows, in the order the dialog offers them */
    public List<Direction> choices() {
        return choices;
    }

    /** @return the block being turned */
    public Block block() {
        return block;
    }

    /** @return the block's live state, which shows the facing the server last committed */
    public BlockState liveState() {
        return level.getBlockState(pos);
    }

    /** @return the block's current facing, empty once it is no longer the block the dialog opened on */
    public Optional<Direction> currentFacing() {
        BlockState state = liveState();
        if (state.getBlock() != block) {
            return Optional.empty();
        }
        return OrientationChoices.facingOf(state).map(state::getValue);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id < 0 || id >= Direction.values().length) {
            return false;
        }
        Direction wanted = Direction.values()[id];
        if (!choices.contains(wanted) || !stillValid(player) || !player.mayBuild()
                || !player.mayInteract(level, pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        Optional<DirectionProperty> property = OrientationChoices.facingOf(state);
        if (property.isEmpty() || state.getValue(property.orElseThrow()) == wanted) {
            return false;
        }
        if (!level.isClientSide()) {
            level.setBlock(pos, state.setValue(property.orElseThrow(), wanted), Block.UPDATE_ALL);
        }
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        if (level.getBlockState(pos).getBlock() != block) {
            return false;
        }
        if (!(level instanceof ServerLevel server)) {
            // Reach is the server's call: it closes the dialog, and it refuses the click.
            return true;
        }
        return withinReach(player.getX(), player.getY(), player.getZ(),
                OrientationRegistrations.worldCentre(server, pos, onShip));
    }

    /**
     * Whether a player is in reach of the block where it is now.
     *
     * @param playerX the player, metres east
     * @param playerY the player, metres up
     * @param playerZ the player, metres south
     * @param blockCentre the block centre's current world position, empty when it cannot be placed
     * @return true within {@link OrientationChoices#MAXIMUM_REACH_METRES}; false when the block cannot be
     *     placed in the world (its ship unloaded), since reach then cannot be established
     */
    static boolean withinReach(double playerX, double playerY, double playerZ, Optional<WorldPoint> blockCentre) {
        if (blockCentre.isEmpty()) {
            return false;
        }
        WorldPoint centre = blockCentre.orElseThrow();
        double dx = playerX - centre.x();
        double dy = playerY - centre.y();
        double dz = playerZ - centre.z();
        double reach = OrientationChoices.MAXIMUM_REACH_METRES;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
