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

/** One byte version, eight byte token, one byte count and up to 64 rows of 26 bytes. */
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
        out.writeByte(VERSION);
        out.writeLong(frame.token().value());
        out.writeByte(frame.parts().size());
        out.writeShort(frame.version());
        out.writeLong(frame.picks());
        for (var row : frame.parts()) {
            var m = row.marker();
            out.writeInt(m.cellX());
            out.writeInt(m.cellY());
            out.writeInt(m.cellZ());
            out.writeFloat(m.x());
            out.writeFloat(m.y());
            out.writeFloat(m.z());
            out.writeByte(row.type().ordinal() | row.function().ordinal() << 6);
            out.writeByte(row.health());
        }
    }

    public static SubsystemMapProjection read(FriendlyByteBuf in) {
        if (in.readUnsignedByte() != VERSION) {
            throw new IllegalArgumentException("unknown map version");
        }
        var token = new ContactToken(in.readLong());
        int count = in.readUnsignedByte();
        int version = in.readUnsignedShort();
        long picks = in.readLong();
        if (count > SubsystemMapProjection.LIMIT || in.readableBytes() != count * 26) {
            throw new IllegalArgumentException("invalid map length");
        }
        var parts = new ArrayList<SubsystemMapProjection.Part>(count);
        var types = SubsystemClass.values();
        var functions = dev.voidcraft.model.targeting.TargetGroup.Function.values();
        for (int i = 0; i < count; i++) {
            var point = new HullSilhouetteProjection.Marker(in.readInt(), in.readInt(), in.readInt(),
                    in.readFloat(), in.readFloat(), in.readFloat());
            int packed = in.readUnsignedByte(), type = packed & 63, function = packed >>> 6;
            if (type >= types.length || function >= functions.length) {
                throw new IllegalArgumentException("invalid map system");
            }
            parts.add(new SubsystemMapProjection.Part(point, types[type], in.readUnsignedByte(), functions[function]));
        }
        return new SubsystemMapProjection(token, version, parts, picks);
    }
}
