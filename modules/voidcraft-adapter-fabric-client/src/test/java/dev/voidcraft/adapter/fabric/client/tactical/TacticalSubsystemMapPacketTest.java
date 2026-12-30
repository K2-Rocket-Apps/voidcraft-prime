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
    void cablePageStaysUnderTwoKiBAndRejectsAnExtraByte() {
        var span = new dev.voidcraft.contract.sensor.TacticalWirePage.Run(8, (short) 0, (short) 1,
                (short) 2, (short) 32767, (short) 1, (short) 2, 123, 150);
        var frame = new dev.voidcraft.contract.sensor.TacticalWirePage(new ContactToken(1),
                0xfffff, 255, 256, Collections.nCopies(108, span));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.write(buffer, frame);
            assertEquals(1850, buffer.readableBytes());
            assertEquals(frame, dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.read(buffer));
            dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.write(buffer, frame);
            buffer.writeByte(0);
            assertThrows(IllegalArgumentException.class,
                    () -> dev.voidcraft.adapter.fabric.sensor.TacticalWirePacket.read(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void extraPowerMembersStayVersionedInsideTheSameTwoKiBPacket() {
        var point = new HullSilhouetteProjection.Marker(2, 3, 4, 0, 0, 0);
        var member = new SubsystemMapProjection.Part(point, SubsystemClass.POWER_STORAGE, 100,
                dev.voidcraft.model.targeting.TargetGroup.Function.STANDARD, 8, 0xfffff);
        var frame = new SubsystemMapProjection(new ContactToken(2), 13, Collections.nCopies(128, member));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SubsystemMapPacket.write(buffer, frame);
            assertEquals(1837, buffer.readableBytes());
            assertEquals(frame, SubsystemMapPacket.read(buffer));
            SubsystemMapPacket.write(buffer, frame);
            buffer.setShort(buffer.writerIndex() - 2, 0xffff);
            assertThrows(IllegalArgumentException.class, () -> SubsystemMapPacket.read(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void threePassFramePreservesExactCellsAndAllSelectionWordsWithinTwoKiB() {
        var parts = new java.util.ArrayList<SubsystemMapProjection.Part>();
        for (int i = 0; i < 128; i++) {
            var m = new HullSilhouetteProjection.Marker(-28669950 + i, 130 - i, 12290063 + i, .12f, -.4f, 1);
            parts.add(new SubsystemMapProjection.Part(m, SubsystemClass.SENSOR, 98));
        }
        var frame = new SubsystemMapProjection(new ContactToken(11), 1023, parts, 17, Long.MIN_VALUE, 32768);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SubsystemMapPacket.write(buf, frame);
            assertEquals(1834, buf.readableBytes());
            var page = SubsystemMapPacket.read(buf);
            assertEquals(frame.picks(), page.picks());
            assertEquals(frame.upper(), page.upper());
            assertEquals(frame.tail(), page.tail());
            for (int i = 0; i < 128; i++) {
                var before = parts.get(i).marker();
                var after = page.parts().get(i).marker();
                assertEquals(before.cellX(), after.cellX());
                assertEquals(before.cellY(), after.cellY());
                assertEquals(before.cellZ(), after.cellZ());
                assertEquals(before.x(), after.x(), .000016);
                assertEquals(before.y(), after.y(), .000016);
                assertEquals(before.z(), after.z(), .000016);
            }
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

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
