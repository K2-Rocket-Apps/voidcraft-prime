package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.warp.WarpCorePhase;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Writes each Transwarp and Riptide core's {@code phase} block state from the ship's committed warp state (ADR-0185),
 * so a core lights up with its drive on every client that has the chunk and no client decides it. Called every tick,
 * so a ship's cores are re-read every {@link WarpCoilProjection#RECONCILE_TICKS} ticks, and at most
 * {@link #WRITES_PER_TICK} core writes happen a tick across the whole server ({@link BlockPhaseProjection}).
 */
public final class WarpCoreProjection extends BlockPhaseProjection<WarpCorePhase> {

    /**
     * What a core shows.
     *
     * @param core the drive this core serves
     * @param state the drive's state
     * @param kind the drive her crew chose
     * @param way the drive this attempt actually goes by (Warp for an emergency warp that had no working core)
     * @param healthy whether the core works
     * @return the phase the core shows
     */
    public static WarpCorePhase phaseOf(Kind core, State state, Kind kind, Kind way, boolean healthy) {
        Objects.requireNonNull(core, "core");
        Objects.requireNonNull(state, "state");
        if (!healthy) {
            return WarpCorePhase.DAMAGED;
        }
        if (kind != core) {
            return WarpCorePhase.DORMANT;
        }
        if (way != core) {
            return WarpCorePhase.SELECTED;
        }
        return switch (state) {
            case VALIDATING, CHARGING, READY -> WarpCorePhase.CHARGING;
            case ENGAGING, TRANSIT, ARRIVING, DROPPING_OUT -> WarpCorePhase.ENGAGED;
            default -> WarpCorePhase.SELECTED;
        };
    }

    /**
     * @param server the running server
     * @param ships marks changes to block appearance as projections
     */
    public WarpCoreProjection(MinecraftServer server, ProjectedShips ships) {
        super(server, ships, WarpCorePhase.PROPERTY);
    }
}
