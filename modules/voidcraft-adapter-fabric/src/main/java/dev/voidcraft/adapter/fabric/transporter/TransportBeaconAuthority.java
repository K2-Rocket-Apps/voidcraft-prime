package dev.voidcraft.adapter.fabric.transporter;

import java.util.Objects;
import java.util.OptionalLong;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Where a transport beacon block tells the server it was placed or removed (plan section 5.9): the bootstrap installs
 * the sink, which registers a world beacon off a ship and leaves a ship's beacon to discovery. Server thread only.
 */
public final class TransportBeaconAuthority {

    /** What the server does with a beacon block. */
    public interface Sink {

        /**
         * @param level the level
         * @param pos where it was placed
         * @param placer who placed it, if a player
         * @param milli the cell its item carried, milli watt-ticks
         */
        void placed(ServerLevel level, BlockPos pos, java.util.Optional<ServerPlayer> placer, long milli);

        /**
         * @param level the level
         * @param pos where it stood
         * @return what was left in its cell, for the item it drops; empty when nothing is known of it
         */
        OptionalLong removed(ServerLevel level, BlockPos pos);
    }

    private static volatile Sink sink;

    private TransportBeaconAuthority() {
    }

    /** @param installed the server's sink, or null when the server stops */
    public static void install(Sink installed) {
        sink = installed;
    }

    static void placed(ServerLevel level, BlockPos pos, java.util.Optional<ServerPlayer> placer, long milli) {
        Sink current = sink;
        if (current != null) {
            current.placed(Objects.requireNonNull(level, "level"), pos, placer, milli);
        }
    }

    static OptionalLong removed(ServerLevel level, BlockPos pos) {
        Sink current = sink;
        return current == null ? OptionalLong.empty() : current.removed(level, pos);
    }
}
