package dev.voidcraft.adapter.fabric.orientation;

import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The orientation dialog's menu: which block, which facings it allows, and, on the server, the
 * one thing a click may do, which is to turn that block.
 *
 * <p>A button id is a {@link Direction}'s ordinal. The server never trusts the client for anything
 * but the choice: it re-reads the block at the position the dialog opened on, refuses a facing the
 * block does not allow, refuses a player who may not build there or is out of reach of where the block
 * is now, aboard a flying ship, its current world position, not where the dialog was opened, and
 * then sets the block state exactly as placing the block turned that way would have.
 */
public final class OrientationMenu extends AbstractContainerMenu {

    private final BlockPos pos;
    private final Block block;
    private final boolean onShip;
    private final List<Direction> choices;
    private final Level level;
    private final Placement placement;

    record Placement(InteractionHand hand, BlockHitResult hit, BlockPos targetPos, BlockState targetState,
            BlockPos placementPos, ItemStack stack, BlockState state) {
    }

    private OrientationMenu(int syncId, BlockPos pos, Block block, boolean onShip, List<Direction> choices,
            Level level, Placement placement) {
        super(OrientationRegistrations.menuType(), syncId);
        this.pos = pos;
        this.block = block;
        this.onShip = onShip;
        this.choices = List.copyOf(choices);
        this.level = level;
        this.placement = placement;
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
                state.getBlock(), onShip, OrientationChoices.choices(property), player.level(), null));
    }

    static ExtendedScreenHandlerFactory placementFactory(ServerPlayer player, InteractionHand hand,
            BlockHitResult hit, BlockItem item) {
        ItemStack stack = player.getItemInHand(hand).copy();
        BlockPlaceContext context = new BlockPlaceContext(player, hand, player.getItemInHand(hand), hit);
        BlockState proposed = item.getBlock().getStateForPlacement(context);
        BlockPos targetPos = hit.getBlockPos().immutable();
        BlockState targetState = player.level().getBlockState(targetPos);
        BlockPos placementPos = context.getClickedPos().immutable();
        boolean onShip = OrientationRegistrations.onShip((ServerLevel) player.level(), hit.getBlockPos());
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                buf.writeBlockPos(targetPos);
                buf.writeBoolean(onShip);
                buf.writeBoolean(true);
                buf.writeVarInt(Block.getId(proposed));
                buf.writeVarInt(Block.getId(targetState));
                buf.writeBlockPos(placementPos);
                buf.writeEnum(hand);
                buf.writeBlockPos(hit.getBlockPos());
                buf.writeEnum(hit.getDirection());
                buf.writeDouble(hit.getLocation().x);
                buf.writeDouble(hit.getLocation().y);
                buf.writeDouble(hit.getLocation().z);
                buf.writeBoolean(hit.isInside());
                buf.writeItem(stack);
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.orientation.place.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new OrientationMenu(syncId, targetPos, item.getBlock(), onShip,
                        OrientationChoices.facingOf(proposed).map(OrientationChoices::choices).orElse(List.of()),
                    opener.level(), new Placement(hand, hit, targetPos, targetState, placementPos, stack, proposed));
            }
        };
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
        if (buf.readBoolean()) {
            BlockState state = Block.stateById(buf.readVarInt());
            BlockState targetState = Block.stateById(buf.readVarInt());
            BlockPos placementPos = buf.readBlockPos();
            InteractionHand hand = buf.readEnum(InteractionHand.class);
            BlockPos clicked = buf.readBlockPos();
            Direction face = buf.readEnum(Direction.class);
            Vec3 location = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            BlockHitResult hit = new BlockHitResult(location, face, clicked, buf.readBoolean());
            ItemStack stack = buf.readItem();
            List<Direction> choices = OrientationChoices.facingOf(state).map(OrientationChoices::choices)
                    .orElse(List.of());
            return new OrientationMenu(syncId, pos, state.getBlock(), onShip, choices, level,
                    new Placement(hand, hit, pos, targetState, placementPos, stack, state));
        }
        BlockState state = level.getBlockState(pos);
        List<Direction> choices = OrientationChoices.facingOf(state).map(OrientationChoices::choices)
                .orElse(List.of());
        return new OrientationMenu(syncId, pos, state.getBlock(), onShip, choices, level, null);
    }

    /** @return where the block is stored */
    public BlockPos pos() {
        return pos;
    }

    /** @return whether the block is aboard a ship, so its sides are named by the ship's */
    public boolean onShip() {
        return onShip;
    }

    /** @return whether this screen is choosing a facing before the block is placed */
    public boolean placing() {
        return placement != null;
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
        if (placement != null) {
            return placement.state();
        }
        return level.getBlockState(pos);
    }

    /** @return the block's current facing, empty once it is no longer the block the dialog opened on */
    public Optional<Direction> currentFacing() {
        if (placement != null) {
            return OrientationChoices.facingOf(placement.state()).map(placement.state()::getValue);
        }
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
        if (placement != null) {
            return place(player, wanted);
        }
        BlockState state = level.getBlockState(pos);
        Optional<DirectionProperty> property = OrientationChoices.facingOf(state);
        if (property.isEmpty() || state.getValue(property.orElseThrow()) == wanted) {
            return false;
        }
        if (!level.isClientSide()) {
            level.setBlock(pos, OrientationChoices.withFacing(state, wanted).orElseThrow(), Block.UPDATE_ALL);
        }
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        if (placement != null) {
            if (!(player instanceof ServerPlayer serverPlayer) || level.isClientSide()) {
                return true;
            }
            return placementSnapshotMatches(serverPlayer.getItemInHand(placement.hand()), placement)
                && withinReach(player.getX(), player.getY(), player.getZ(),
                    OrientationRegistrations.worldCentre(serverPlayer.serverLevel(), placement.targetPos(),
                        onShip));
        }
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

    private boolean place(Player player, Direction wanted) {
        if (level.isClientSide() || placement == null) {
            return true;
        }
        ServerPlayer serverPlayer = (ServerPlayer) player;
        ItemStack held = player.getItemInHand(placement.hand());
        if (!placementSnapshotMatches(held, placement) || !player.mayInteract(level, placement.targetPos())) {
            return false;
        }
        BlockState currentTarget = level.getBlockState(placement.targetPos());
        BlockPlaceContext context = new BlockPlaceContext(player, placement.hand(), held, placement.hit());
        BlockState proposed = ((BlockItem) held.getItem()).getBlock().getStateForPlacement(context);
        BlockPos placementPos = context.getClickedPos().immutable();
        if (proposed == null || !placementSnapshotMatches(currentTarget, placement, placementPos, proposed)) {
            return false;
        }
        InteractionResult result = ((BlockItem) held.getItem()).place(context);
        if (!result.consumesAction()) {
            return false;
        }
        BlockState placed = level.getBlockState(placementPos);
        OrientationChoices.withFacing(placed, wanted).ifPresent(state ->
                level.setBlock(placementPos, state, Block.UPDATE_ALL));
        serverPlayer.closeContainer();
        return true;
    }

    static boolean placementSnapshotMatches(ItemStack current, Placement placement) {
        return !current.isEmpty() && ItemStack.matches(current, placement.stack());
    }

    static boolean placementSnapshotMatches(BlockState currentTarget, Placement placement, BlockPos placementPos,
            BlockState proposed) {
        return currentTarget.equals(placement.targetState()) && placementPos.equals(placement.placementPos())
                && proposed.equals(placement.state());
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
