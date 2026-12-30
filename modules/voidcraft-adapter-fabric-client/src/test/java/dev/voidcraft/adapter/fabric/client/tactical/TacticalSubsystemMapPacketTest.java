package dev.voidcraft.adapter.fabric.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.sensor.SubsystemMapPacket;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.SubsystemClass;
import io.netty.buffer.Unpooled;
import java.util.Collections;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class TacticalSubsystemMapPacketTest {
    @Test
    void largestPageFitsAndMalformedPagesAreRefused() {
        var marker = new HullSilhouetteProjection.Marker(19, -52, 7, .12f, -.4f, 0);
        var part = new SubsystemMapProjection.Part(marker, SubsystemClass.POWER, 55,
                dev.voidcraft.model.targeting.TargetGroup.Function.BREAKER);
        var page = new SubsystemMapProjection(new ContactToken(11), 1023, Collections.nCopies(64, part),
                Long.MIN_VALUE | 1);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SubsystemMapPacket.write(buf, page);
            assertTrue(buf.readableBytes() < 2048);
            assertEquals(page, SubsystemMapPacket.read(buf));
            assertEquals(0, buf.readableBytes());
            buf.readerIndex(0);
            buf.writeByte(0);
            assertThrows(IllegalArgumentException.class, () -> SubsystemMapPacket.read(buf));
            buf.readerIndex(0);
            buf.writerIndex(buf.writerIndex() - 1);
            buf.setByte(45, 127);
            assertThrows(IllegalArgumentException.class, () -> SubsystemMapPacket.read(buf));
            buf.readerIndex(0);
            buf.setByte(9, 65);
            assertThrows(IllegalArgumentException.class, () -> SubsystemMapPacket.read(buf));
        } finally {
            buf.release();
        }
    }
}
