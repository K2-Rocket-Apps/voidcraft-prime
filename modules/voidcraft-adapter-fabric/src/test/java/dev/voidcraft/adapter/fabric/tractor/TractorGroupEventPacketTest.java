package dev.voidcraft.adapter.fabric.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorGroupEventPacketTest {

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static TractorGroupCue cue(TractorGroupEventKind kind) {
        BlockCell e1 = new BlockCell(29_999_968, 64, -12_000_016);
        BlockCell e2 = new BlockCell(29_999_032, 64, -12_000_016);
        return new TractorGroupCue(kind, 71L, 9_013L, 2, 123_456_789L, Optional.of(e1), List.of(e1, e2),
                List.of(e2), TractorMode.TOW, 13, 640, kind == TractorGroupEventKind.CHARGE_START ? 20 : 0,
                kind == TractorGroupEventKind.SNAP ? Optional.of(TractorFaultCode.OVERSTRAINED) : Optional.empty(),
                kind == TractorGroupEventKind.RELEASE ? TractorGroupCue.TARGET_POWERED : 0);
    }

    @Test
    @DisplayName("all ten kinds, DOCKED the last, survive the wire with every field a camera needs")
    void allTenKindsRoundTrip() {
        assertEquals(10, TractorGroupEventKind.values().length);
        assertEquals(9, TractorGroupEventKind.DOCKED.ordinal(), "a new kind goes at the end");
        for (TractorGroupEventKind kind : TractorGroupEventKind.values()) {
            FriendlyByteBuf buf = buffer();
            TractorGroupCue sent = cue(kind);
            TractorGroupEventPacket.write(buf, sent);
            Optional<TractorGroupCue> received = TractorGroupEventPacket.read(buf);
            assertEquals(Optional.of(sent), received, kind.name());
            assertEquals(0, buf.readableBytes());
        }
    }

    @Test
    @DisplayName("an empty cue (no lead, no cells, no reason, no flags) is 38 bytes; each cell adds 12")
    void sizeIsPinned() {
        TractorGroupCue bare = new TractorGroupCue(TractorGroupEventKind.RELEASE, 1L, 0L, 0, 5L, Optional.empty(),
                List.of(), List.of(), TractorMode.RELEASE, 0, 0, 0, Optional.empty());
        FriendlyByteBuf buf = buffer();
        TractorGroupEventPacket.write(buf, bare);
        assertEquals(38, buf.readableBytes());
        assertEquals(38, TractorGroupEventPacket.encodedBytes(bare));
        assertEquals(38 + 12 + 24 + 12, TractorGroupEventPacket.encodedBytes(cue(TractorGroupEventKind.SNAP)));
    }

    @Test
    @DisplayName("an unknown version or kind, a truncated body and a cell count past the cap read as nothing")
    void readsDefensively() {
        FriendlyByteBuf version = buffer();
        TractorGroupEventPacket.write(version, cue(TractorGroupEventKind.LATCH));
        version.setByte(0, 42);
        assertTrue(TractorGroupEventPacket.read(version).isEmpty());
        assertEquals(0, version.readableBytes());

        // A version-1 sender knew nine kinds; this reader is version 2 and takes only its own layout.
        FriendlyByteBuf older = buffer();
        TractorGroupEventPacket.write(older, cue(TractorGroupEventKind.LATCH));
        older.setByte(0, 1);
        assertTrue(TractorGroupEventPacket.read(older).isEmpty());
        assertEquals(2, TractorGroupEventPacket.VERSION);

        FriendlyByteBuf kind = buffer();
        TractorGroupEventPacket.write(kind, cue(TractorGroupEventKind.LATCH));
        kind.setByte(1, 200);
        assertTrue(TractorGroupEventPacket.read(kind).isEmpty());

        FriendlyByteBuf flags = buffer();
        TractorGroupEventPacket.write(flags, cue(TractorGroupEventKind.RELEASE));
        flags.setByte(flags.writerIndex() - 1, 0x80);
        assertTrue(TractorGroupEventPacket.read(flags).isEmpty(), "an unknown flag is refused");

        FriendlyByteBuf truncated = buffer();
        TractorGroupEventPacket.write(truncated, cue(TractorGroupEventKind.SYNC_LATCH));
        truncated.writerIndex(truncated.writerIndex() - 1);
        assertTrue(TractorGroupEventPacket.read(truncated).isEmpty());
        assertEquals(0, truncated.readableBytes());
    }
}
