package dev.voidcraft.adapter.fabric.gravity;

import java.util.Set;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/** Real position packets for staging the movement listener. Only the Fabric adapter constructs packets. */
public final class CrewMovementPackets {

    private CrewMovementPackets() {
    }

    /** A server position, sent both for commands and movement corrections. */
    public static Object teleport() {
        return teleport(1, 2, 3);
    }

    /** Absolute position sent by the server after a teleport. */
    public static Object teleport(double x, double y, double z) {
        return new ClientboundPlayerPositionPacket(x, y, z, 0, 0, Set.of(), 1);
    }

    /** A position update as the listener receives it, for the mixin test's untyped arguments. */
    public static Object position(double x, double y, double z, boolean grounded) {
        return new ServerboundMovePlayerPacket.Pos(x, y, z, grounded);
    }
}
