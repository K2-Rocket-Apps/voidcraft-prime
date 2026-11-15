package dev.voidcraft.adapter.fabric.bugreport;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import net.minecraft.server.level.ServerPlayer;

/**
 * Where the Fabric side tells the Bug Recorder that something it cannot see from the composition root happened
 * (ADR-0159 D2): a console press reaching its console. The composition root installs the {@link Tap}; with none
 * installed, or nobody recording, every call is one volatile read and returns.
 */
public final class BugRecorderTaps {

    private static volatile Tap tap = Tap.NONE;

    private BugRecorderTaps() {
    }

    /** The composition root's observer. */
    public interface Tap {

        /** Observes nothing. */
        Tap NONE = new Tap() {
            @Override
            public boolean active() {
                return false;
            }

            @Override
            public boolean pressed(ServerPlayer player, BridgeStationBlockEntity console, int buttonId,
                    StationRole page) {
                return false;
            }

            @Override
            public void released() {
            }
        };

        /** Whether anybody is recording; checked before anything else is done. */
        boolean active();

        /**
         * A console button reached a console.
         *
         * @return true when the press was traced, so {@link #released} must follow
         */
        boolean pressed(ServerPlayer player, BridgeStationBlockEntity console, int buttonId, StationRole page);

        /** The traced press is handled. */
        void released();
    }

    /** Installs the observer; {@link Tap#NONE} removes it. */
    public static void use(Tap observer) {
        tap = Objects.requireNonNull(observer, "observer");
    }

    /** See {@link Tap#pressed}. */
    public static boolean pressed(ServerPlayer player, BridgeStationBlockEntity console, int buttonId,
            StationRole page) {
        Tap current = tap;
        return current.active() && current.pressed(player, console, buttonId, page);
    }

    /** See {@link Tap#released}. */
    public static void released() {
        tap.released();
    }
}
