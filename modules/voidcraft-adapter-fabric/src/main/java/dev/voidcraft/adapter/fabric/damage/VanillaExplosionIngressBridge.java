package dev.voidcraft.adapter.fabric.damage;

import dev.voidcraft.adapter.fabric.personal.FabricEntityImpact;
import dev.voidcraft.application.damage.ExternalExplosionIngress;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ExplosionDamageCalculator;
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
    private static final ThreadLocal<ShieldDetonation> SHIELD_DETONATION = new ThreadLocal<>();
    private static final ThreadLocal<WorldWarhead> WORLD_WARHEAD = new ThreadLocal<>();

    /** The same source may have no entity, or its owner may be far from the detonation. */
    public record Exposure(net.minecraft.world.damagesource.DamageSource source, WorldPoint centre,
            float radius) {}

    private static final ThreadLocal<Exposure> EXPOSURE = new ThreadLocal<>();

    public static Optional<Exposure> exposure(net.minecraft.world.damagesource.DamageSource source) {
        return Optional.ofNullable(EXPOSURE.get()).filter(context -> context.source() == source);
    }

    public static boolean duringExposure(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.damagesource.DamageSource source, WorldPoint centre, float radius,
            float amount, java.util.function.BooleanSupplier hurt) {
        var previous = EXPOSURE.get();
        var level = player.serverLevel();
        var warhead = WORLD_WARHEAD.get();
        var active = runtime;
        if (warhead != null && warhead.matches(level, centre.x(), centre.y(), centre.z(), radius)
                && active != null && active.server() == level.getServer()) {
            var budget = warhead.override();
            var origin = new net.minecraft.world.phys.Vec3(centre.x(), centre.y(), centre.z());
            int offered = budget.exposed(player.position().distanceTo(origin), radius,
                    net.minecraft.world.level.Explosion.getSeenPercent(origin, player));
            if (offered == 0) return false;
            var at = player.getBoundingBox().getCenter();
            var barrier = active.ingress().vesselBetween(dimensionKeyOf(level), centre,
                    new WorldPoint(at.x, at.y, at.z));
            if (barrier.isPresent()) {
                WORLD_WARHEAD.set(new WorldWarhead(level, centre, radius,
                        budget.screen(barrier.get(), player.getUUID())));
                return false;
            }
            int paid = active.people().terrainWarhead(player, centre, offered, budget.provenance());
            WORLD_WARHEAD.set(new WorldWarhead(level, centre, radius, budget.spend(paid)));
            return paid > 0;
        }
        EXPOSURE.set(new Exposure(source, centre, radius));
        try {
            return hurt.getAsBoolean();
        } finally {
            if (previous == null) EXPOSURE.remove();
            else EXPOSURE.set(previous);
        }
    }

    private VanillaExplosionIngressBridge() {
    }

    /** Installs the current server's authoritative explosion ingress. */
    public static void install(MinecraftServer server, ExternalExplosionIngress ingress, FabricEntityImpact people) {
        runtime = new Runtime(
                Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ingress, "ingress"), Objects.requireNonNull(people, "people"));
    }

    /** Clears the current server's ingress before another integrated world can start. */
    public static void uninstall() {
        runtime = null;
        SHIELD_DETONATION.remove();
        WORLD_WARHEAD.remove();
    }

    /**
     * Called after vanilla moves a primed TNT, before it decrements the fuse. The application
     * finds the first holding shell crossed by that movement; the same TNT then detonates at the
     * exact shell point using Minecraft's ordinary explosion effects and block interaction.
     */
    public static boolean contactPrimedTnt(PrimedTnt tnt, WorldPoint from) {
        Objects.requireNonNull(tnt, "tnt");
        Objects.requireNonNull(from, "from");
        if (!(tnt.level() instanceof ServerLevel level)) {
            return false;
        }
        Runtime active = runtime;
        if (active == null || active.server() != level.getServer() || !level.getServer().isSameThread()) {
            return false;
        }
        WorldPoint to = new WorldPoint(tnt.getX(), tnt.getY(), tnt.getZ());
        var contacted = active.ingress().contactPrimedTnt(dimensionKeyOf(level), from, to);
        if (contacted.isEmpty()) {
            return false;
        }
        ExternalExplosionIngress.TntContact contact = contacted.orElseThrow();
        if (!contact.submitted()) {
            LOGGER.warn("primed TNT contacted shield {} but its authoritative damage request was refused",
                    contact.ship());
        }
        WorldPoint point = contact.detonation();
        tnt.setPos(point.x(), point.y(), point.z());
        tnt.discard();
        ShieldDetonation previous = SHIELD_DETONATION.get();
        SHIELD_DETONATION.set(new ShieldDetonation(tnt, contact.ship(), contact.submitted()));
        try {
            level.explode(tnt, point.x(), point.y(), point.z(), 4.0F, Level.ExplosionInteraction.TNT);
        } finally {
            if (previous == null) {
                SHIELD_DETONATION.remove();
            } else {
                SHIELD_DETONATION.set(previous);
            }
        }
        return true;
    }

    /**
     * Detonates an armed round at terrain with its native warhead energy and attacker. Minecraft
     * resolves terrain and exposure. Free players and nearby hulls share the native energy budget.
     */
    public static void explodeWorldWarhead(
            ServerLevel level, WorldPoint point, float radius, int energy,
            Optional<DamageProvenance> provenance, ExplosionDamageCalculator calculator, boolean hullsAllocated) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(calculator, "calculator");
        WorldWarhead previous = WORLD_WARHEAD.get();
        WORLD_WARHEAD.set(new WorldWarhead(level, point, radius,
                new ExternalExplosionIngress.BlastOverride(energy, provenance, 0, hullsAllocated)));
        try {
            level.explode(null, null, calculator, point.x(), point.y(), point.z(), radius,
                    false, Level.ExplosionInteraction.TNT);
        } finally {
            if (previous == null) {
                WORLD_WARHEAD.remove();
            } else {
                WORLD_WARHEAD.set(previous);
            }
        }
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
            ServerLevel level, Entity source, double x, double y, double z,
            float radius, List<BlockPos> toBlow) {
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
        ShieldDetonation contact = SHIELD_DETONATION.get();
        Optional<dev.voidcraft.model.ship.ShipKey> alreadyCharged =
                source != null && contact != null && contact.source() == source && contact.submitted()
                        ? Optional.of(contact.ship()) : Optional.empty();
        WorldWarhead warhead = WORLD_WARHEAD.get();
        boolean isWorldWarhead = source == null && warhead != null
                && warhead.matches(level, x, y, z, radius);
        ExternalExplosionIngress.IngressResult result = active.ingress().intercept(
                dimensionKeyOf(level), new WorldPoint(x, y, z), radius, translated,
                source instanceof PrimedTnt
                        ? ExternalExplosionIngress.SourceKind.PRIMED_TNT
                        : isWorldWarhead ? ExternalExplosionIngress.SourceKind.WORLD_WARHEAD
                                : ExternalExplosionIngress.SourceKind.OTHER,
                alreadyCharged,
                isWorldWarhead ? Optional.of(warhead.override()) : Optional.empty());
        if (result.protectedBlockCount() == 0) {
            // A blast can reach only a shield shell, with no ship blocks in vanilla's list.
            // It still needs refusal diagnostics when its authoritative request cannot queue.
            if (result.submittedShipCount() > 0 || result.refusedShipCount() > 0) {
                report(level, x, y, z, radius, result, System.nanoTime() - startedNanos);
            }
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

    private record Runtime(MinecraftServer server, ExternalExplosionIngress ingress, FabricEntityImpact people) {

        Runtime {
            Objects.requireNonNull(server, "server");
            Objects.requireNonNull(ingress, "ingress");
        }
    }

    private record ShieldDetonation(Entity source, dev.voidcraft.model.ship.ShipKey ship, boolean submitted) {
    }

    private record WorldWarhead(
            ServerLevel level, WorldPoint point, float radius,
            ExternalExplosionIngress.BlastOverride override) {

        boolean matches(ServerLevel current, double x, double y, double z, float blastRadius) {
            return level == current && Double.compare(point.x(), x) == 0
                    && Double.compare(point.y(), y) == 0 && Double.compare(point.z(), z) == 0
                    && Float.compare(radius, blastRadius) == 0;
        }
    }
}
