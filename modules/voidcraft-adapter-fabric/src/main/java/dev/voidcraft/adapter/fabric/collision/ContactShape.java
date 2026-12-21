package dev.voidcraft.adapter.fabric.collision;

import net.minecraft.network.FriendlyByteBuf;

/** Presentation delta indexed by the receiving pair's immutable, ordered hull survey. */
public record ContactShape(int slot, double width, double height, double depth, double dx, double dy, double dz) {
    private static final int PRESENT = 64;
    private static final int SLOT_SHIFT = 7;

    public ContactShape {
        if (slot < 0 || slot >= 1 << (Integer.SIZE - SLOT_SHIFT)) {
            throw new IllegalArgumentException("Invalid contact survey index");
        }
        if (width == 0) {
            if ((bits(width) | bits(height) | bits(depth) | bits(dx) | bits(dy) | bits(dz)) != 0) {
                throw new IllegalArgumentException("Removal cannot have geometry");
            }
        } else if (!inside(width, dx) || !inside(height, dy) || !inside(depth, dz)) {
            throw new IllegalArgumentException("Contact shape outside surveyed cell");
        }
    }

    private static boolean inside(double length, double offset) {
        return length > 0 && length <= 1 && length + 2 * Math.abs(offset) <= 1 + 1e-9;
    }

    private static long bits(double value) {
        return Double.doubleToLongBits(value);
    }

    public static ContactShape removal(int slot) {
        return new ContactShape(slot, 0, 0, 0, 0, 0, 0);
    }

    public void write(FriendlyByteBuf out) {
        int header = slot << SLOT_SHIFT;
        if (width == 0) {
            out.writeInt(header);
            return;
        }
        // Keep every changed double exact, including negative zero in the geometry checksum.
        int mask = PRESENT | (width == 1 ? 0 : 1) | (height == 1 ? 0 : 2) | (depth == 1 ? 0 : 4)
                | (bits(dx) == 0 ? 0 : 8) | (bits(dy) == 0 ? 0 : 16) | (bits(dz) == 0 ? 0 : 32);
        out.writeInt(header | mask);
        writeField(out, mask, 1, width);
        writeField(out, mask, 2, height);
        writeField(out, mask, 4, depth);
        writeField(out, mask, 8, dx);
        writeField(out, mask, 16, dy);
        writeField(out, mask, 32, dz);
    }

    private static void writeField(FriendlyByteBuf out, int mask, int flag, double value) {
        if ((mask & flag) != 0) {
            out.writeDouble(value);
        }
    }

    public static ContactShape read(FriendlyByteBuf in, int cells) {
        int header = in.readInt();
        int slot = header >>> SLOT_SHIFT;
        int mask = header & ((1 << SLOT_SHIFT) - 1);
        if (slot >= cells || (mask != 0 && (mask & PRESENT) == 0)) {
            throw new IllegalArgumentException("Invalid contact delta header");
        }
        if (mask == 0) {
            return removal(slot);
        }
        double width = (mask & 1) == 0 ? 1 : in.readDouble();
        if (width == 0) {
            throw new IllegalArgumentException("Zero width for surviving cell");
        }
        return new ContactShape(slot, width, (mask & 2) == 0 ? 1 : in.readDouble(),
                (mask & 4) == 0 ? 1 : in.readDouble(), (mask & 8) == 0 ? 0 : in.readDouble(),
                (mask & 16) == 0 ? 0 : in.readDouble(), (mask & 32) == 0 ? 0 : in.readDouble());
    }
}
