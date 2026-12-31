package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.warp.WarpScannerPhase;
import dev.voidcraft.bootstrap.engine.ProjectedShips;
import dev.voidcraft.domain.sensor.WarpScannerTypes.Blindness;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Writes each warp scanner's {@code phase} block state from the server's own scan (ADR-0186), so a scanner shows
 * whether it reads on every client that has the chunk and no client decides it. Called once a scan (a second), so a
 * ship's scanners are re-read every {@link WarpCoilProjection#RECONCILE_TICKS} scans, and at most
 * {@link #WRITES_PER_TICK} scanner writes happen a tick across the whole server ({@link BlockPhaseProjection}).
 */
public final class WarpScannerProjection extends BlockPhaseProjection<WarpScannerPhase> {

    /**
     * What a scanner shows.
     *
     * @param blindness why it reads nothing, or {@link Blindness#NONE}
     * @param readsBy whether it is the scanner its ship reads by
     * @param holdsField whether its ship's picture holds at least one forming warp field
     * @return the phase it shows
     */
    public static WarpScannerPhase phaseOf(Blindness blindness, boolean readsBy, boolean holdsField) {
        Objects.requireNonNull(blindness, "blindness");
        if (blindness != Blindness.NONE) {
            return WarpScannerPhase.BLIND;
        }
        return readsBy && holdsField ? WarpScannerPhase.READING : WarpScannerPhase.IDLE;
    }

    /**
     * @param server the running server
     * @param ships marks changes to block appearance as projections
     */
    public WarpScannerProjection(MinecraftServer server, ProjectedShips ships) {
        super(server, ships, WarpScannerPhase.PROPERTY);
    }
}
