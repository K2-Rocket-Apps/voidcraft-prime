package dev.voidcraft.adapter.fabric.gravity;

import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/** Real position packets for staging the movement listener. Only the Fabric adapter constructs packets. */
public final class CrewMovementPackets {

    private CrewMovementPackets() {
    }

    /** A position update as the listener receives it, for the mixin test's untyped arguments. */
    public static Object position(double x, double y, double z, boolean grounded) {
        return new ServerboundMovePlayerPacket.Pos(x, y, z, grounded);
    }
}
