package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.ModelPoint;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** Issue #513: a held player's report of their feet in her frame. */
class CrewGravityPosePacketTest {

    @Test
    void aReportRoundTripsExactly() {
        CrewGravityPosePacket.Pose pose =
                new CrewGravityPosePacket.Pose(-28_669_955L, new ModelPoint(-28_669_952.5, 129.0625, 12_290_060.5), 3L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        CrewGravityPosePacket.write(buf, pose);
        assertEquals(pose, CrewGravityPosePacket.read(buf));
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void changingDeckContactIsSentEvenWhenTheFeetStayPut() {
        ModelPoint feet = new ModelPoint(1, 130, 4);
        CrewGravityPosePacket.Pose standing = new CrewGravityPosePacket.Pose(6L, feet, 0, true);
        CrewGravityPosePacket.Pace pace = new CrewGravityPosePacket.Pace();
        assertEquals(true, pace.due(new CrewGravityPosePacket.Pose(6L, feet, 0, false), 1, 2, 3, 0));
        assertEquals(true, pace.due(standing, 1, 2, 3, 1));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        CrewGravityPosePacket.write(buf, standing);
        assertEquals(standing, CrewGravityPosePacket.read(buf));
        buf.clear();
        CrewGravityPosePacket.write(buf, standing);
        buf.writerIndex(buf.writerIndex() - 1);
        assertEquals(false, CrewGravityPosePacket.read(buf).grounded());
    }

    @Test
    void aReportNamesAShipAndAFinitePoint() {
        assertThrows(IllegalArgumentException.class,
                () -> new CrewGravityPosePacket.Pose(0L, new ModelPoint(0, 0, 0), 0L));
        assertThrows(IllegalArgumentException.class,
                () -> new CrewGravityPosePacket.Pose(5L, new ModelPoint(0, 0, 0), -1L));
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY}) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            buf.writeLong(5L);
            buf.writeDouble(1.0);
            buf.writeDouble(bad);
            buf.writeDouble(1.0);
            buf.writeVarLong(0L);
            assertThrows(IllegalArgumentException.class, () -> CrewGravityPosePacket.read(buf));
        }
    }
}
