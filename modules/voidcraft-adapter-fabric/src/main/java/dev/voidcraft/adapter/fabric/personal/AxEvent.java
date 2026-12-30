package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.AxProfile;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Fixed-size presentation record. There is deliberately no client-to-server hit packet. */
public record AxEvent(int shooter, AxMode mode, Kind kind, Vec3 from, Vec3 to, long serial, boolean hit,
        AxProfile profile) {
    public AxEvent(int shooter, AxMode mode, Kind kind, Vec3 from, Vec3 to, long serial, boolean hit) {
        this(shooter, mode, kind, from, to, serial, hit, AxProfile.preset(0, mode.ordinal()));
    }

    public static final ResourceLocation CHANNEL = PersonalCombatIds.id("ax07_event");
    public enum Kind { SWITCH, CHARGE, FIRE, RAY, IMPACT, FLIGHT, COOL, SHIELD, OVERLOAD, EXIT, SCAR, RELOAD }

    public void write(FriendlyByteBuf buf) {
        buf.writeInt(shooter).writeByte(mode.ordinal()).writeByte(kind.ordinal());
        buf.writeDouble(from.x).writeDouble(from.y).writeDouble(from.z);
        buf.writeDouble(to.x).writeDouble(to.y).writeDouble(to.z);
        buf.writeLong(serial).writeBoolean(hit);
        AxSettings.write(buf, profile);
    }

    public static Optional<AxEvent> read(FriendlyByteBuf buf) {
        if (buf.readableBytes() != 63 + AxProfile.SIZE * 4) {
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
        long serial = buf.readLong();
        boolean hit = buf.readBoolean();
        return AxSettings.read(buf).filter(p -> p.mode() == index)
                .map(p -> new AxEvent(id, AxMode.values()[index], Kind.values()[type], a, b, serial, hit, p));
    }
}
