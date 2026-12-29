package dev.voidcraft.adapter.fabric.personal;

import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Fixed-size presentation record. There is deliberately no client-to-server hit packet. */
public record AxEvent(int shooter, AxMode mode, Kind kind, Vec3 from, Vec3 to, long serial, boolean hit) {
    public static final ResourceLocation CHANNEL = PersonalCombatIds.id("ax07_event");
    public enum Kind { SWITCH, CHARGE, FIRE, RAY, IMPACT, FLIGHT, COOL }

    public void write(FriendlyByteBuf buf) {
        buf.writeInt(shooter).writeByte(mode.ordinal()).writeByte(kind.ordinal());
        buf.writeDouble(from.x).writeDouble(from.y).writeDouble(from.z);
        buf.writeDouble(to.x).writeDouble(to.y).writeDouble(to.z);
        buf.writeLong(serial).writeBoolean(hit);
    }

    public static Optional<AxEvent> read(FriendlyByteBuf buf) {
        if (buf.readableBytes() != 63) {
            return Optional.empty();
        }
        int id = buf.readInt();
        int index = buf.readUnsignedByte();
        int type = buf.readUnsignedByte();
        var a = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        var b = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        if (index >= AxMode.values().length || type >= Kind.values().length || !Double.isFinite(a.distanceToSqr(b))) {
            return Optional.empty();
        }
        return Optional.of(new AxEvent(id, AxMode.values()[index], Kind.values()[type], a, b, buf.readLong(),
                buf.readBoolean()));
    }
}
