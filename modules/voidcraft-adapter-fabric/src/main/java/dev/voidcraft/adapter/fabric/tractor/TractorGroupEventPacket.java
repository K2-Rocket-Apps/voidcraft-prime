package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one tractor group event, server to client (tractor v2): one packet per event, sent in the
 * tick it was committed, to the players near either hull.
 *
 * <p>Layout, version {@value #VERSION}: version (1), kind (1), source id (8), target id (8), group id (1), server
 * tick (8), lead present (1) then its cell (12), member count (1) then cells (12 each), called count (1) then
 * cells, mode (1), strain in twentieths (1), heat (2, unsigned), duration (2, unsigned), reason (1, the fault
 * code's ordinal or 255 for none), flags (1, {@link TractorGroupCue#KNOWN_FLAGS}). 38 bytes with no lead and no
 * cells.
 */
public final class TractorGroupEventPacket {

    /** The server-to-client channel. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tractor_group_event");

    /** The layout this class writes and the only one it reads: 2 since DOCKED, the tenth kind, and the flags byte. */
    public static final int VERSION = 2;

    private static final int NO_REASON = 255;
    private static final int FIXED_BYTES = 38;
    private static final int CELL_BYTES = 12;

    private TractorGroupEventPacket() {
    }

    /**
     * The encoded body size of one cue.
     *
     * @param cue the cue
     * @return bytes, without Minecraft's framing
     */
    public static int encodedBytes(TractorGroupCue cue) {
        return FIXED_BYTES + CELL_BYTES * ((cue.lead().isPresent() ? 1 : 0) + cue.members().size()
                + cue.called().size());
    }

    /**
     * Writes one cue.
     *
     * @param buf the buffer
     * @param cue the cue
     */
    public static void write(FriendlyByteBuf buf, TractorGroupCue cue) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(cue, "cue");
        buf.writeByte(VERSION);
        buf.writeByte(cue.kind().ordinal());
        buf.writeLong(cue.sourceId());
        buf.writeLong(cue.targetId());
        buf.writeByte(cue.groupId());
        buf.writeLong(cue.serverTick());
        buf.writeBoolean(cue.lead().isPresent());
        cue.lead().ifPresent(cell -> writeCell(buf, cell));
        writeCells(buf, cue.members());
        writeCells(buf, cue.called());
        buf.writeByte(cue.mode().ordinal());
        buf.writeByte(cue.strainTwentieths());
        buf.writeShort(cue.heat());
        buf.writeShort(cue.durationTicks());
        buf.writeByte(cue.reason().map(Enum::ordinal).orElse(NO_REASON));
        buf.writeByte(cue.flags());
    }

    /**
     * Reads one cue, never throwing on the network thread.
     *
     * @param buf the buffer
     * @return the cue, or empty when the payload is of another version, truncated or out of range
     */
    public static Optional<TractorGroupCue> read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        try {
            if (buf.readableBytes() < FIXED_BYTES || buf.readUnsignedByte() != VERSION) {
                return Optional.empty();
            }
            TractorGroupEventKind kind = TractorGroupEventKind.ofOrdinal(buf.readUnsignedByte());
            long source = buf.readLong();
            long target = buf.readLong();
            int group = buf.readUnsignedByte();
            long tick = buf.readLong();
            Optional<BlockCell> lead = buf.readBoolean() ? Optional.of(readCell(buf)) : Optional.empty();
            List<BlockCell> members = readCells(buf);
            List<BlockCell> called = readCells(buf);
            int mode = buf.readUnsignedByte();
            int strain = buf.readUnsignedByte();
            int heat = buf.readUnsignedShort();
            int duration = buf.readUnsignedShort();
            int reason = buf.readUnsignedByte();
            int flags = buf.readUnsignedByte();
            if (kind == null || members == null || called == null || mode >= TractorMode.values().length
                    || (reason != NO_REASON && reason >= TractorFaultCode.values().length)) {
                return Optional.empty();
            }
            return Optional.of(new TractorGroupCue(kind, source, target, group, tick, lead, members, called,
                    TractorMode.values()[mode], strain, heat, duration,
                    reason == NO_REASON ? Optional.empty() : Optional.of(TractorFaultCode.values()[reason]), flags));
        } catch (IndexOutOfBoundsException | IllegalArgumentException malformed) {
            return Optional.empty();
        } finally {
            buf.skipBytes(buf.readableBytes());
        }
    }

    private static void writeCell(FriendlyByteBuf buf, BlockCell cell) {
        buf.writeInt(cell.x());
        buf.writeInt(cell.y());
        buf.writeInt(cell.z());
    }

    private static BlockCell readCell(FriendlyByteBuf buf) {
        return new BlockCell(buf.readInt(), buf.readInt(), buf.readInt());
    }

    private static void writeCells(FriendlyByteBuf buf, List<BlockCell> cells) {
        buf.writeByte(cells.size());
        for (BlockCell cell : cells) {
            writeCell(buf, cell);
        }
    }

    private static List<BlockCell> readCells(FriendlyByteBuf buf) {
        int count = buf.readUnsignedByte();
        if (count > TractorGroupCue.MAX_CELLS) {
            return null;
        }
        List<BlockCell> cells = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            cells.add(readCell(buf));
        }
        return cells;
    }
}
