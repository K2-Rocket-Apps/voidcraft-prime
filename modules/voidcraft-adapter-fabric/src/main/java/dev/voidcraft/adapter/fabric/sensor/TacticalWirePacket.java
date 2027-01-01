package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.contract.sensor.TacticalWirePage.Run;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.ArrayList;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

public final class TacticalWirePacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tactical_wires");

    private TacticalWirePacket() { }

    public static boolean send(ServerPlayer player, TacticalWirePage page) {
        if (!ServerPlayNetworking.canSend(player, CHANNEL)) {
            return false;
        }
        var buf = PacketByteBufs.create();
        write(buf, page);
        ServerPlayNetworking.send(player, CHANNEL, buf);
        return true;
    }

    public static void write(FriendlyByteBuf buf, TacticalWirePage page) {
        buf.writeByte(1);
        buf.writeLong(page.token().value());
        buf.writeMedium(page.revision());
        buf.writeByte(page.part());
        buf.writeByte(page.count() - 1);
        for (var r : page.runs()) {
            buf.writeByte(r.label());
            buf.writeShort(r.x()).writeShort(r.y()).writeShort(r.z());
            buf.writeShort(r.u()).writeShort(r.v()).writeShort(r.w());
            buf.writeShort(r.distance() + 1).writeShort(r.length());
        }
    }

    public static TacticalWirePage read(FriendlyByteBuf buf) {
        if (buf.readUnsignedByte() != 1) {
            throw new IllegalArgumentException("unknown cable format");
        }
        var token = new ContactToken(buf.readLong());
        int revision = buf.readUnsignedMedium();
        int part = buf.readUnsignedByte(), count = 1 + buf.readUnsignedByte();
        if (buf.readableBytes() % 17 != 0 || buf.readableBytes() > 17 * TacticalWirePage.LIMIT) {
            throw new IllegalArgumentException("invalid cable length");
        }
        var runs = new ArrayList<Run>();
        while (buf.isReadable()) {
            runs.add(new Run(buf.readUnsignedByte(), buf.readShort(), buf.readShort(), buf.readShort(),
                    buf.readShort(), buf.readShort(), buf.readShort(), buf.readUnsignedShort() - 1,
                    buf.readUnsignedShort()));
        }
        return new TacticalWirePage(token, revision, part, count, runs);
    }
}
