package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The server-side presentation of one placed breaker.
 *
 * <p>Carries no authority of its own. Every tick it resolves which ship and ship-local cell it
 * sits at through {@link PowerBlockBridge#gateway()}, the same {@code
 * StationGateway.siteOfPlacedBlock} lookup a physical console uses (ADR-0026) — a general "which
 * ship am I on" question, not a station-specific one — and then asks {@link
 * PowerBlockStatusSource#breakerClosed} what the breaker component there is
 * currently committed to. When that disagrees with the block's own {@link PowerBreakerBlock#OPEN}
 * property, it writes the block state and nothing else: no component is touched, and no command
 * is submitted. Opening or closing the network only ever happens through
 * {@code PowerNetworkSystem.setBreaker}, reached from the Engineering console or
 * {@code /voidcraftdev power breaker}.
 *
 * <p>Re-derived rather than latched, for the same reason {@code PhysicalStationHost} re-derives its
 * binding: a ship that unloads and returns, or a component discovery that has not caught up yet,
 * must recover on its own without this block entity needing a lifecycle listener. Re-derived every
 * {@link #PROJECTION_PERIOD} ticks rather than every tick, each breaker on its own phase, once it
 * has presented a state: the USS Cosco's 143 cross-ties asked the registry every tick for 8% of the
 * server thread (ADR-0089), and a lever that follows its breaker a few ticks late shows nothing
 * wrong.
 */
public final class PowerBreakerBlockEntity extends BlockEntity {

    /** Ticks between two looks at the committed breaker once one has been presented. */
    static final int PROJECTION_PERIOD = 8;

    private Optional<Boolean> lastPresentedClosed = Optional.empty();

    public PowerBreakerBlockEntity(BlockEntityType<PowerBreakerBlockEntity> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /**
     * Re-reads the committed breaker state and projects it onto this block, if it changed.
     *
     * @param level the server level
     * @param pos this block's position
     */
    public void serverTick(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (lastPresentedClosed.isPresent()
                && Math.floorMod(level.getGameTime() + Long.hashCode(pos.asLong()), PROJECTION_PERIOD) != 0) {
            return;
        }
        Optional<Boolean> closed = PowerBlockBridge.gateway()
                .flatMap(gateway -> gateway.siteOfPlacedBlock(dimensionOf(serverLevel), cellOf(pos)))
                .flatMap(site -> PowerBlockBridge.statusSource()
                        .flatMap(source -> source.breakerClosed(site.ship().ship(), site.cell())));
        if (closed.isEmpty() || closed.equals(lastPresentedClosed)) {
            return;
        }
        lastPresentedClosed = closed;
        BlockState state = getBlockState();
        if (state.hasProperty(PowerBreakerBlock.OPEN)) {
            serverLevel.setBlock(pos, state.setValue(PowerBreakerBlock.OPEN, !closed.get()), 3);
        }
    }

    private static BlockCell cellOf(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static DimensionKey dimensionOf(Level level) {
        var key = level.dimension().location();
        return new DimensionKey(key.getNamespace(), key.getPath());
    }
}
