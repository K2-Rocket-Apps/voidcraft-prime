package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.SubsystemMapProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.ArrayList;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Preserve small v4 frames. Extended maps use 14 bytes per row and at most 1,837 bytes total. */
public final class SubsystemMapPacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "subsystem_map");
    private static final int VERSION = 4;

    private SubsystemMapPacket() {
    }

    public static boolean send(ServerPlayer player, SubsystemMapProjection frame) {
        if (!ServerPlayNetworking.canSend(player, CHANNEL)) {
            return false;
        }
        var buf = PacketByteBufs.create();
        write(buf, frame);
        ServerPlayNetworking.send(player, CHANNEL, buf);
        return true;
    }

    public static void write(FriendlyByteBuf out, SubsystemMapProjection frame) {
        int networkVersion = frame.networkVersion();
        boolean extended = networkVersion != 0 || frame.parts().size() > 64 || (frame.upper() | frame.tail()) != 0;
        out.writeByte(networkVersion != 0 ? 6 : extended ? 5 : VERSION);
        out.writeLong(frame.token().value());
        out.writeByte(frame.parts().size());
        out.writeShort(frame.version());
        out.writeLong(frame.picks());
        if (networkVersion != 0) {
            out.writeMedium(networkVersion);
        }
        int x = 0, y = 0, z = 0;
        if (extended) {
            out.writeLong(frame.upper());
            out.writeShort((int) frame.tail());
            var origin = frame.parts().get(0).marker();
            out.writeInt(x = origin.cellX());
            out.writeInt(y = origin.cellY());
            out.writeInt(z = origin.cellZ());
        }
        for (var row : frame.parts()) {
            var m = row.marker();
            if (extended) {
                delta(out, m.cellX(), x);
                delta(out, m.cellY(), y);
                delta(out, m.cellZ(), z);
                out.writeShort(Math.round(m.x() * 32767));
                out.writeShort(Math.round(m.y() * 32767));
                out.writeShort(Math.round(m.z() * 32767));
            } else {
                out.writeInt(m.cellX());
                out.writeInt(m.cellY());
                out.writeInt(m.cellZ());
                out.writeFloat(m.x());
                out.writeFloat(m.y());
                out.writeFloat(m.z());
            }
            if (networkVersion != 0) {
                // 16 classes, three functions, 101 health steps and nine labels fit one unsigned short.
                int packed = row.network() * 3 + row.function().ordinal();
                out.writeShort((packed * 16 + row.type().ordinal()) * 101 + row.health());
            } else {
                out.writeByte(row.type().ordinal() | row.function().ordinal() << 6);
                out.writeByte(row.health());
            }
        }
    }

    private static void delta(FriendlyByteBuf out, int cell, int origin) {
        long d = (long) cell - origin;
        if (Math.abs(d) > Short.MAX_VALUE) {
            throw new IllegalArgumentException("survey extent");
        }
        out.writeShort((int) d);
    }

    public static SubsystemMapProjection read(FriendlyByteBuf in) {
        int format = in.readUnsignedByte();
        boolean extended = format == 5 || format == 6;
        if (!extended && format != VERSION) {
            throw new IllegalArgumentException("unknown map version");
        }
        var token = new ContactToken(in.readLong());
        int count = in.readUnsignedByte();
        int version = in.readUnsignedShort();
        long picks = in.readLong();
        int revision = format == 6 ? in.readUnsignedMedium() : 0;
        if (format == 6 && (revision == 0 || revision > 0xfffff || count == 0)
                || count > (extended ? SubsystemMapProjection.LIMIT : 64)
                || in.readableBytes() != (extended ? 22 + count * 14 : count * 26)) {
            throw new IllegalArgumentException("invalid map length");
        }
        long upper = extended ? in.readLong() : 0;
        int tail = extended ? in.readUnsignedShort() : 0;
        int x = extended ? in.readInt() : 0, y = extended ? in.readInt() : 0, z = extended ? in.readInt() : 0;
        var parts = new ArrayList<SubsystemMapProjection.Part>(count);
        var types = SubsystemClass.values();
        var functions = dev.voidcraft.model.targeting.TargetGroup.Function.values();
        for (int i = 0; i < count; i++) {
            var point = extended ? new HullSilhouetteProjection.Marker(
                    Math.addExact(x, in.readShort()), Math.addExact(y, in.readShort()),
                    Math.addExact(z, in.readShort()),
                    in.readShort() / 32767f, in.readShort() / 32767f, in.readShort() / 32767f)
                    : new HullSilhouetteProjection.Marker(in.readInt(), in.readInt(), in.readInt(),
                            in.readFloat(), in.readFloat(), in.readFloat());
            int packed = format == 6 ? in.readUnsignedShort() : in.readUnsignedByte();
            int type = format == 6 ? packed / 101 % 16 : packed & 63;
            int function = format == 6 ? packed / (101 * 16) % 3 : packed >>> 6;
            int label = format == 6 ? packed / (101 * 16 * 3) : 0;
            int hp = format == 6 ? packed % 101 : in.readUnsignedByte();
            if (type >= types.length || function >= functions.length) {
                throw new IllegalArgumentException("invalid map system");
            }
            parts.add(new SubsystemMapProjection.Part(point, types[type], hp, functions[function],
                    label, label == 0 ? 0 : revision));
        }
        return new SubsystemMapProjection(token, version, parts, picks, upper, tail);
    }
}
