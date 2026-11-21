package dev.voidcraft.adapter.fabric.audio;

import dev.voidcraft.adapter.fabric.power.ReactorCoreBlock;
import dev.voidcraft.model.audio.AmbientKind;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Tells the client's soundscape that a machine block is standing near the viewer.
 *
 * <p>The game's display tick visits blocks near the viewer at random on the client (Valkyrien Skies runs the same
 * pass over a ship's blocks), and a machine block reports itself here when visited. That is the whole signal: no
 * packet, no block entity, and no scan of a hull. The listener is installed by the client; on a dedicated server
 * the display tick never runs and nothing is installed.
 */
public final class ShipAmbience {

    /** Receives each sighting on the client thread. */
    @FunctionalInterface
    public interface Listener {
        /**
         * @param level the level the block is in
         * @param pos the block
         * @param kind what machine it is
         * @param band its heat band, 0 to 3; 0 for a machine with none
         */
        void sighted(Level level, BlockPos pos, AmbientKind kind, int band);
    }

    private static final Map<Block, Optional<AmbientKind>> KINDS = new IdentityHashMap<>();
    private static volatile Listener listener;

    private ShipAmbience() {
    }

    /**
     * Installs the client's listener.
     *
     * @param installed the receiver of each sighting
     */
    public static void listen(Listener installed) {
        listener = Objects.requireNonNull(installed, "installed");
    }

    /**
     * Reports a display tick on a block, if it is a machine and anything is listening.
     *
     * @param state the block's state
     * @param level the level
     * @param pos the block
     */
    public static void displayTick(BlockState state, Level level, BlockPos pos) {
        Listener current = listener;
        if (current == null || !level.isClientSide()) {
            return;
        }
        kindOf(state.getBlock()).ifPresent(kind -> current.sighted(level, pos, kind,
                state.hasProperty(ReactorCoreBlock.HEAT) ? state.getValue(ReactorCoreBlock.HEAT) : 0));
    }

    /**
     * What machine a block is, from its registered name.
     *
     * @param block the block
     * @return its kind, or empty for a block that makes no standing sound
     */
    public static Optional<AmbientKind> kindOf(Block block) {
        synchronized (KINDS) {
            return KINDS.computeIfAbsent(block, key -> kindOfPath(BuiltInRegistries.BLOCK.getKey(key).getPath()));
        }
    }

    /**
     * What machine a block of a registered name is. The class suffixes ({@code _light}, {@code _capital}) do not
     * matter: a machine sounds its kind.
     *
     * @param path the block's registry path
     * @return its kind, or empty
     */
    public static Optional<AmbientKind> kindOfPath(String path) {
        if (path.startsWith("reactor_core")) {
            return Optional.of(AmbientKind.REACTOR);
        }
        if (path.startsWith("life_support_unit") || path.startsWith("gravity_generator")
                || path.startsWith("power_generator")) {
            return Optional.of(AmbientKind.MACHINERY);
        }
        if (path.equals("atmosphere_vent")) {
            return Optional.of(AmbientKind.VENT);
        }
        if (path.endsWith("_console") || path.equals("computer_station")) {
            return Optional.of(AmbientKind.CONSOLE);
        }
        return Optional.empty();
    }
}
