package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The server-side authority of one external-view instrument. Read-only: no session, no lease, no
 * command surface — anyone may look.
 */
public final class BridgeViewportBlockEntity extends BlockEntity implements MenuProvider {

    /** The viewport's status array size. */
    public static final int STATUS_SIZE = 6;

    public static final int IDX_PRESENT = 0;
    public static final int IDX_VEL_X = 1;
    public static final int IDX_VEL_Y = 2;
    public static final int IDX_VEL_Z = 3;
    public static final int IDX_ANGULAR_SPEED = 4;
    public static final int IDX_SHIP_ALERT = 5;

    private final SimpleContainerData data = new SimpleContainerData(STATUS_SIZE);
    private Optional<ShipKey> ship = Optional.empty();

    /**
     * @param pos the block position
     * @param state the block state
     */
    public BridgeViewportBlockEntity(BlockPos pos, BlockState state) {
        super(BridgeRegistrations.viewportBlockEntityType(), pos, state);
    }

    /**
     * Resolves the ship this viewport is aboard and refreshes its synced status.
     *
     * <p>Resolved from the block's stored position as a ship-local cell, not from a world point
     * built out of it: a level keeps a ship's blocks in the ship's own authoring region, so this
     * instrument's own position is already ship-local whenever it is aboard one. See
     * {@link dev.voidcraft.application.station.StationGateway#siteOfPlacedBlock}.
     *
     * @param level the server level
     * @param pos this block's position
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> {
            var dimensionKey = serverLevel.dimension().location();
            Optional<ShipBlockSite> site = gateway.siteOfPlacedBlock(
                    new DimensionKey(dimensionKey.getNamespace(), dimensionKey.getPath()),
                    new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
            ship = site.map(found -> found.ship().ship());
        });
        ship.ifPresentOrElse(
                shipKey -> BridgeStationBridge.statusSource().ifPresent(source -> {
                    var status = source.viewportStatus(shipKey);
                    if (status.isEmpty()) {
                        clear();
                        return;
                    }
                    int[] values = status.get();
                    for (int index = 0; index < STATUS_SIZE && index < values.length; index++) {
                        data.set(index, values[index]);
                    }
                }),
                this::clear);
    }

    private void clear() {
        for (int index = 0; index < STATUS_SIZE; index++) {
            data.set(index, 0);
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.voidcraft.viewport");
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player player) {
        return new BridgeViewportMenu(syncId, inventory, data);
    }
}
