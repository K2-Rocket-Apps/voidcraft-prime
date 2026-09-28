package dev.voidcraft.adapter.fabric.damage;

import dev.voidcraft.application.damage.ExternalExplosionIngress;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Per-server seam between Minecraft's explosion mixin and the authoritative ingress.
 *
 * <p>It owns Minecraft values only. Ship ownership, coordinate conversion, queue sequencing, and
 * shield decisions stay behind {@link ExternalExplosionIngress}'s Ship API collaborators.
 */
public final class VanillaExplosionIngressBridge {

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
     */
    public static void intercept(
            ServerLevel level, double x, double y, double z, float radius, List<BlockPos> toBlow) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(toBlow, "toBlow");
        Runtime active = runtime;
        if (active == null || active.server() != level.getServer() || !level.getServer().isSameThread()) {
            return;
        }
        List<BlockCell> translated = new ArrayList<>(toBlow.size());
        for (BlockPos position : toBlow) {
            translated.add(cellOf(position));
        }
        active.ingress().intercept(dimensionKeyOf(level), new WorldPoint(x, y, z), radius, translated);
        Set<BlockCell> remaining = new HashSet<>(translated);
        toBlow.removeIf(position -> !remaining.contains(cellOf(position)));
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
