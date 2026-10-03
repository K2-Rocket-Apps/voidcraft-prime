package dev.voidcraft.adapter.fabric.damage;

import dev.voidcraft.application.damage.ExternalExplosionIngress;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-server seam between Minecraft's explosion mixin and the authoritative ingress.
 *
 * <p>It owns Minecraft values only. Ship ownership, coordinate conversion, queue sequencing, and
 * shield decisions stay behind {@link ExternalExplosionIngress}'s Ship API collaborators.
 */
public final class VanillaExplosionIngressBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/explosion-ingress");

    /** Raises the one line an explosion on a ship logs from {@code DEBUG} to {@code INFO}. */
    private static final String VERBOSE_PROPERTY = "voidcraft.bridgeDiagnostics";
    private static final long REFUSAL_WARNING_INTERVAL_NANOS = 5_000_000_000L;
    private static long lastRefusalWarningNanos;
    private static int refusalsSinceWarning;

    private static volatile Runtime runtime;

    private VanillaExplosionIngressBridge() {
    }

    /** Installs the current server's authoritative explosion ingress. */
    public static void install(MinecraftServer server, ExternalExplosionIngress ingress) {
        runtime = new Runtime(
                Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ingress, "ingress"));
    }

    /** Clears the current server's ingress before another integrated world can start. */
    public static void uninstall() {
        runtime = null;
    }

    /**
     * Offers one mutable vanilla affected-block list to the installed server runtime.
     *
     * <p>The mixin calls this at the beginning of {@code Explosion.finalizeExplosion}, before
     * Minecraft loops over the list and mutates a single block. The list itself remains Minecraft
     * owned: ordinary-world entries stay in it while active ship entries leave it.
     *
     * <p>Both lists are walked once. A large explosion lists a great many cells, and a per-cell
     * set lookup or a removal from the middle of the list would make the one case this seam exists
     * for the one that stalls the server thread.
     */
    public static void intercept(
            ServerLevel level, double x, double y, double z, float radius, List<BlockPos> toBlow) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(toBlow, "toBlow");
        Runtime active = runtime;
        if (active == null || active.server() != level.getServer() || !level.getServer().isSameThread()) {
            return;
        }
        long startedNanos = System.nanoTime();
        List<BlockCell> translated = new ArrayList<>(toBlow.size());
        for (BlockPos position : toBlow) {
            translated.add(cellOf(position));
        }
        ExternalExplosionIngress.IngressResult result = active.ingress().intercept(
                dimensionKeyOf(level), new WorldPoint(x, y, z), radius, translated);
        if (result.protectedBlockCount() == 0) {
            return;
        }
        // The ingress removes ship cells and keeps every other entry in order, so what is left of
        // the translated list is a subsequence of Minecraft's: keep exactly the positions it names.
        List<BlockPos> retained = new ArrayList<>(translated.size());
        int next = 0;
        for (BlockPos position : toBlow) {
            if (next < translated.size() && isCell(translated.get(next), position)) {
                retained.add(position);
                next++;
            }
        }
        toBlow.clear();
        toBlow.addAll(retained);
        report(level, x, y, z, radius, result, System.nanoTime() - startedNanos);
    }

    private static void report(
            ServerLevel level, double x, double y, double z, float radius,
            ExternalExplosionIngress.IngressResult result, long elapsedNanos) {
        warnOfRefusals(x, y, z, radius, result);
        boolean verbose = Boolean.getBoolean(VERBOSE_PROPERTY);
        if (!verbose && !LOGGER.isDebugEnabled()) {
            return;
        }
        String message = "explosion at ({}, {}, {}) radius {} reached ships: {} hull cells taken from"
                + " the engine, {} ships submitted, {} refused, {} with no block to damage, {} energy each,"
                + " {} ms in the ingress";
        Object[] arguments = {
            x, y, z, radius, result.protectedBlockCount(), result.submittedShipCount(),
            result.refusedShipCount(), result.unoccupiedShipCount(), result.blastEnergy(),
            elapsedNanos / 1_000_000L
        };
        if (verbose) {
            LOGGER.info(message, arguments);
        } else {
            LOGGER.debug(message, arguments);
        }
    }

    /**
     * A refused submission loses the blast to that ship: its cells are already out of the engine's list and
     * nothing retries the request. That is not a diagnostic detail, so it is reported whatever the flags say,
     * at most once in {@link #REFUSAL_WARNING_INTERVAL_NANOS} with the number refused since the last line.
     * Runs on the server thread only, as {@link #intercept} does.
     */
    private static void warnOfRefusals(
            double x, double y, double z, float radius, ExternalExplosionIngress.IngressResult result) {
        if (result.refusedShipCount() == 0) {
            return;
        }
        refusalsSinceWarning += result.refusedShipCount();
        long now = System.nanoTime();
        if (lastRefusalWarningNanos != 0L && now - lastRefusalWarningNanos < REFUSAL_WARNING_INTERVAL_NANOS) {
            return;
        }
        LOGGER.warn("explosion at ({}, {}, {}) radius {}: {} ship(s) refused its damage request since the last"
                + " report (a full damage queue, an unreadable frame, or a ship that is not active), so that"
                + " blast did nothing to them", x, y, z, radius, refusalsSinceWarning);
        refusalsSinceWarning = 0;
        lastRefusalWarningNanos = now;
    }

    private static boolean isCell(BlockCell cell, BlockPos position) {
        return cell.x() == position.getX() && cell.y() == position.getY() && cell.z() == position.getZ();
    }

    private static BlockCell cellOf(BlockPos position) {
        return new BlockCell(position.getX(), position.getY(), position.getZ());
    }

    private static DimensionKey dimensionKeyOf(ServerLevel level) {
        ResourceLocation location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }

    private record Runtime(MinecraftServer server, ExternalExplosionIngress ingress) {

        Runtime {
            Objects.requireNonNull(server, "server");
            Objects.requireNonNull(ingress, "ingress");
        }
    }
}
