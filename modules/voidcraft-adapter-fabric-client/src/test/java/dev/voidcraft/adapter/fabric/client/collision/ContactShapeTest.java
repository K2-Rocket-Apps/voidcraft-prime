package dev.voidcraft.adapter.fabric.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.adapter.fabric.collision.ContactShape;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ContactShapeTest {
    @Test
    void wholeLossesDoNotRepeatABoxAndSingleAxisCutsKeepTheirExactGeometry() {
        var out = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var gone = ContactShape.removal(4871);
            var thin = new ContactShape(0, 1, 1, 1.19539265e-8, 0, 0, -.49999999);
            var intact = new ContactShape(12, 1, 1, 1, 0, 0, 0);
            var corner = new ContactShape(200000, .4, .6, .5, .1, .1, -.2);
            gone.write(out);
            assertEquals(4, out.readableBytes());
            thin.write(out);
            assertEquals(24, out.readableBytes());
            intact.write(out);
            corner.write(out);
            assertEquals(80, out.readableBytes());
            for (var shape : java.util.List.of(gone, thin, intact, corner)) {
                assertEquals(shape, ContactShape.read(out, 200001));
            }
            assertEquals(0, out.readableBytes());
        } finally {
            out.release();
        }
    }

    @Test
    void unsignedSlotAndAllFieldCombinationsRoundTripIncludingSignedZero() {
        var out = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int mask = 0; mask < 64; mask++) {
                var box = new ContactShape((1 << 25) - 1,
                        (mask & 1) == 0 ? 1 : .5, (mask & 2) == 0 ? 1 : .6, (mask & 4) == 0 ? 1 : .7,
                        (mask & 8) == 0 ? 0 : -0., (mask & 16) == 0 ? 0 : -0., (mask & 32) == 0 ? 0 : -0.);
                box.write(out);
                assertEquals(4 + 8 * Integer.bitCount(mask), out.readableBytes());
                assertEquals(box, ContactShape.read(out, 1 << 25));
            }
        } finally {
            out.release();
        }
    }

    @Test
    void malformedInputCannotTargetAnUnknownCellOrDrawOutsideItsBlock() {
        var in = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ContactShape.removal(8).write(in);
            assertThrows(IllegalArgumentException.class, () -> ContactShape.read(in, 8));
            in.clear().writeInt(1);
            assertThrows(IllegalArgumentException.class, () -> ContactShape.read(in, 1));
            in.clear().writeInt(65).writeDouble(Double.NaN);
            assertThrows(IllegalArgumentException.class, () -> ContactShape.read(in, 1));
            in.clear().writeInt(65).writeDouble(0);
            assertThrows(IllegalArgumentException.class, () -> ContactShape.read(in, 1));
            in.clear().writeInt(72).writeDouble(.1);
            assertThrows(IllegalArgumentException.class, () -> ContactShape.read(in, 1));
            assertThrows(IllegalArgumentException.class, () -> ContactShape.removal(1 << 25));
        } finally {
            in.release();
        }
    }
}
