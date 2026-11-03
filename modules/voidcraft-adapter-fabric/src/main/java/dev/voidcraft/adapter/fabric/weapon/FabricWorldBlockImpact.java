package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.adapter.fabric.damage.VanillaExplosionIngressBridge;
import dev.voidcraft.model.weapon.WorldBlockImpactPort;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Minecraft's ordinary-world side of a weapon hit. The swept ray uses Minecraft collision shapes
 * for partial blocks and stops before an unloaded cell without loading its chunk. Every mutation
 * checks the same cell again on the server thread.
 *
 * <p>The built-in policy protects the world border and spawn, and checks an online firing player's
 * ordinary interaction permission. This repository has no general world-claim service; a server
 * that installs one can supply {@link Protection} without changing combat or the Ship API.
 */
public final class FabricWorldBlockImpact implements WorldBlockImpactPort {

    @FunctionalInterface
    public interface Protection {
        boolean mayDamage(ServerLevel level, BlockPos pos, Optional<ServerPlayer> player);
    }

    private final MinecraftServer server;
    private final Protection protection;

    public FabricWorldBlockImpact(MinecraftServer server) {
        this(server, (level, pos, player) -> true);
    }

    public FabricWorldBlockImpact(MinecraftServer server, Protection protection) {
        this.server = Objects.requireNonNull(server, "server");
        this.protection = Objects.requireNonNull(protection, "protection");
    }

    @Override
    public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.equals(to)) {
            return Optional.empty();
        }
        ServerLevel level = level(dimension);
        if (level == null) {
            return Optional.of(unreadable(from, 0.0, BlockPos.containing(from.x(), from.y(), from.z())));
        }
        Vec3 start = vec(from);
        Vec3 end = vec(to);
        return BlockGetter.traverseBlocks(start, end, level, (world, pos) -> {
            if (!level.isLoaded(pos)) {
                Vec3 at = new AABB(pos).clip(start, end).orElse(start);
                return Optional.of(unreadable(point(at), entry(start, end, at), pos));
            }
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                return null;
            }
            VoxelShape shape = state.getCollisionShape(level, pos);
            if (shape.isEmpty()) {
                return null;
            }
            var clipped = shape.clip(start, end, pos);
            if (clipped == null) {
                return null;
            }
            Vec3 at = clipped.getLocation();
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            return Optional.of(new Hit(point(at), entry(start, end, at), cell(pos),
                    Optional.of(new BlockTypeId(id.getNamespace(), id.getPath())),
                    state.getDestroySpeed(level, pos) >= 0.0f));
        }, ignored -> Optional.empty());
    }

    @Override
    public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
        Objects.requireNonNull(hit, "hit");
        Objects.requireNonNull(provenance, "provenance");
        ServerLevel level = level(dimension);
        if (level == null || hit.blockType().isEmpty() || !hit.breakable()) {
            return false;
        }
        BlockPos pos = pos(hit.cell());
        if (!level.isLoaded(pos) || !mayDamage(level, pos, provenance)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0.0f
                || !blockType(state).equals(hit.blockType().orElseThrow())) {
            return false;
        }
        return level.destroyBlock(pos, true);
    }

    @Override
    public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
            Optional<DamageProvenance> provenance) {
        Objects.requireNonNull(hit, "hit");
        Objects.requireNonNull(provenance, "provenance");
        ServerLevel level = level(dimension);
        if (level == null || hit.blockType().isEmpty() || blastRadiusCells < 1 || energy <= 0) {
            return;
        }
        BlockPos pos = pos(hit.cell());
        if (!level.isLoaded(pos) || !blockType(level.getBlockState(pos)).equals(hit.blockType().orElseThrow())) {
            return;
        }
        // A protected or unbreakable block remains a collision and the warhead still detonates.
        // The calculator keeps every protected/unloaded cell out of the affected-block list and
        // lets Minecraft resolve ordinary terrain and entities within the warhead radius.
        ExplosionDamageCalculator calculator = new ExplosionDamageCalculator() {
            @Override
            public Optional<Float> getBlockExplosionResistance(
                    Explosion explosion, BlockGetter blocks, BlockPos at, BlockState state, FluidState fluid) {
                if (!level.isLoaded(at) || state.getDestroySpeed(level, at) < 0.0f
                        || !mayDamage(level, at, provenance)) {
                    return Optional.of(Float.MAX_VALUE);
                }
                return super.getBlockExplosionResistance(explosion, blocks, at, state, fluid);
            }

            @Override
            public boolean shouldBlockExplode(
                    Explosion explosion, BlockGetter blocks, BlockPos at, BlockState state, float power) {
                return level.isLoaded(at) && state.getDestroySpeed(level, at) >= 0.0f
                        && mayDamage(level, at, provenance)
                        && super.shouldBlockExplode(explosion, blocks, at, state, power);
            }
        };
        VanillaExplosionIngressBridge.explodeWorldWarhead(
                level, hit.point(), Math.min(16.0f, blastRadiusCells), energy, provenance, calculator);
    }

    private boolean mayDamage(ServerLevel level, BlockPos pos, Optional<DamageProvenance> provenance) {
        if (!level.getWorldBorder().isWithinBounds(pos)) {
            return false;
        }
        Optional<ServerPlayer> player = provenance.flatMap(this::onlinePlayer);
        if (player.isPresent()) {
            ServerPlayer actor = player.orElseThrow();
            if (server.isUnderSpawnProtection(level, pos, actor) || !actor.mayInteract(level, pos)
                    || !actor.mayBuild()
                    || actor.blockActionRestricted(level, pos, actor.gameMode.getGameModeForPlayer())) {
                // ADR-0149: a weapon breaks nothing its holder could not break by hand: an Adventure-mode player (every
                // Fleet Battle participant among them) cannot shoot terrain out of the world.
                return false;
            }
        } else if (spawnProtected(level, pos)) {
            // Automated shots have no player to pass to Minecraft's spawn protection API. Protect
            // the spawn square directly, while permitting server automation elsewhere.
            return false;
        }
        return protection.mayDamage(level, pos, player);
    }

    private boolean spawnProtected(ServerLevel level, BlockPos pos) {
        if (!level.dimension().equals(Level.OVERWORLD)) {
            return false;
        }
        int radius = server.getSpawnProtectionRadius();
        if (radius <= 0) {
            return false;
        }
        BlockPos spawn = level.getSharedSpawnPos();
        return Math.max(Math.abs(pos.getX() - spawn.getX()), Math.abs(pos.getZ() - spawn.getZ())) <= radius;
    }

    private Optional<ServerPlayer> onlinePlayer(DamageProvenance provenance) {
        return server.getPlayerList().getPlayers().stream()
                .filter(candidate -> ActorKeys.fromUuid(candidate.getUUID()).equals(provenance.actor()))
                .findFirst();
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation id = level.dimension().location();
            if (id.getNamespace().equals(dimension.namespace()) && id.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }

    private static BlockTypeId blockType(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return new BlockTypeId(id.getNamespace(), id.getPath());
    }

    private static Hit unreadable(WorldPoint at, double entry, BlockPos pos) {
        return new Hit(at, entry, cell(pos), Optional.empty(), false);
    }

    private static BlockCell cell(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static BlockPos pos(BlockCell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    private static Vec3 vec(WorldPoint point) {
        return new Vec3(point.x(), point.y(), point.z());
    }

    private static WorldPoint point(Vec3 vector) {
        return new WorldPoint(vector.x, vector.y, vector.z);
    }

    private static double entry(Vec3 from, Vec3 to, Vec3 at) {
        Vec3 delta = to.subtract(from);
        return Math.max(0.0, Math.min(1.0, at.subtract(from).dot(delta) / delta.lengthSqr()));
    }
}
