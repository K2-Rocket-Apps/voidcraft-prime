package dev.voidcraft.adapter.fabric.time;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * ADR-0059: the server's developer simulation timescale, in thousandths, so a client can pace the
 * presentation that is interpolated between authoritative samples at the rate those samples arrive.
 *
 * <p>It carries no simulation state and decides nothing: a client that ignores it draws the same
 * authoritative positions, only with the wrong extrapolation between them.
 */
public final class SimulationTimescalePacket {

    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "simulation_timescale");

    /** The slowest scale the server allows, and so the smallest value a client accepts. */
    public static final int MIN_THOUSANDTHS = 100;

    /** The production rate. */
    public static final int NORMAL_THOUSANDTHS = 1000;

    private SimulationTimescalePacket() {
    }

    public static void write(FriendlyByteBuf buf, int thousandths) {
        Objects.requireNonNull(buf, "buf");
        buf.writeVarInt(requireValid(thousandths));
    }

    /**
     * @throws IllegalArgumentException for a value outside {@code 100..1000}
     */
    public static int read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return requireValid(buf.readVarInt());
    }

    private static int requireValid(int thousandths) {
        if (thousandths < MIN_THOUSANDTHS || thousandths > NORMAL_THOUSANDTHS) {
            throw new IllegalArgumentException("simulation timescale out of range: " + thousandths + "/1000");
        }
        return thousandths;
    }
}
