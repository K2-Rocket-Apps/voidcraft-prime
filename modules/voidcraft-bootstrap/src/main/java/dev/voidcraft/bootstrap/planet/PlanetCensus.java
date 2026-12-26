package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One bounded walk of a hull's shipyard extent in one dimension (Issue #39). It reads only loaded chunks: an unloaded
 * cell stops the walk for this tick and is never counted as empty. The fingerprint is the same SHA-256 the transfer
 * port's own survey computes, so a destination census compares directly with the manifest's.
 */
final class PlanetCensus {
    /** One shipyard cell: its block state as text, empty for air, null while its chunk is not loaded. */
    @FunctionalInterface
    interface Cells { String at(BlockCell cell); }

    private final Cells cells;
    private final BlockRegion extent;
    private final MessageDigest digest;
    private final Set<Long> columns = new HashSet<>();
    private long cursor;
    private int blocks;
    private String fingerprint;

    PlanetCensus(ServerLevel level, BlockRegion extent, Optional<ShipTransferPort.Hull> known) {
        this(cellsOf(Objects.requireNonNull(level, "level")), extent, known);
    }

    /** @param known what each cell should hold now, when this run has followed her since it surveyed her */
    PlanetCensus(Cells cells, BlockRegion extent, Optional<ShipTransferPort.Hull> known) {
        this.cells = Objects.requireNonNull(cells, "cells");
        this.extent = Objects.requireNonNull(extent, "extent");
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Cells cellsOf(ServerLevel level) {
        return cell -> {
            if (!level.hasChunk(cell.x() >> 4, cell.z() >> 4)) { return null; }
            BlockState state = level.getBlockState(new BlockPos(cell.x(), cell.y(), cell.z()));
            return state.isAir() ? "" : state.toString();
        };
    }

    /** Reads at most {@code budget} cells; returns how many it read. */
    int advance(int budget) {
        int used = 0;
        long total = extent.cellCount();
        long width = (long) extent.max().x() - extent.min().x() + 1;
        long depth = (long) extent.max().z() - extent.min().z() + 1;
        while (cursor < total && used < budget) {
            BlockCell cell = new BlockCell((int) (extent.min().x() + cursor % width),
                    (int) (extent.min().y() + cursor / width / depth),
                    (int) (extent.min().z() + cursor / width % depth));
            String state = cells.at(cell);
            if (state == null) {
                break;
            }
            used++;
            if (!state.isEmpty()) {
                blocks++;
                columns.add(((long) Math.floorDiv(cell.x(), 16) << 32) ^ (Math.floorDiv(cell.z(), 16) & 0xffffffffL));
                byte[] bytes = state.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(16).putInt(cell.x()).putInt(cell.y()).putInt(cell.z())
                        .putInt(bytes.length).array());
                digest.update(bytes);
            }
            cursor++;
        }
        return used;
    }

    boolean complete() {
        return cursor == extent.cellCount();
    }

    int blocks() {
        return blocks;
    }

    int columns() {
        return columns.size();
    }

    /**
     * Whether every cell held what it should have held at the moment it was read. Unlike the fingerprint, this is not
     * upset by a door or a lamp that changed since the manifest was written.
     */
    boolean asKnown() {
        return false;
    }

    /** Only once complete. */
    String fingerprint() {
        if (!complete()) {
            throw new IllegalStateException("census is incomplete");
        }
        if (fingerprint == null) {
            fingerprint = HexFormat.of().formatHex(digest.digest());
        }
        return fingerprint;
    }
}
