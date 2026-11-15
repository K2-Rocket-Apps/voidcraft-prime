package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.application.repair.RepairLocationGateway;
import dev.voidcraft.application.repair.RepairWorldTarget;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Fabric's authoritative repair access policy.
 *
 * <p>The baseline policy is intentionally conservative: a live, build-capable level-two operator
 * must hold the exact tool, be physically aboard and within reach, and pass Minecraft's normal
 * interaction plus spawn-protection checks. A future faction or claim integration replaces this
 * adapter at composition; neither the item nor the repair domain can provide a verdict itself.
 */
public final class FabricRepairAccess {

    /** Operators may repair within six metres of the actual ship-local target. */
    public static final double REPAIR_REACH_METRES = RepairLocationGateway.REPAIR_REACH_METRES;

    private final MinecraftServer server;
    private final RepairLocationGateway locations;

    public FabricRepairAccess(MinecraftServer server, RepairLocationGateway locations) {
        this.server = Objects.requireNonNull(server, "server");
        this.locations = Objects.requireNonNull(locations, "locations");
    }

    public Optional<RepairFaultCode> validate(RepairActionKey action, RepairTask task) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(task, "task");
        ServerPlayer player = player(action.actor());
        if (player == null) {
            return Optional.of(RepairFaultCode.INTERRUPTED);
        }
        if (!player.mayBuild()) {
            return Optional.of(RepairFaultCode.CONTEXT_REFUSED);
        }
        if (!player.hasPermissions(2)) {
            return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        }
        return physical(player, action, task);
    }

    /**
     * The checks for a match ship's own crew (Issue #316, ADR-0143 D5), whom crew membership authorizes in place of
     * operator level 2: a live player holding the exact tool, within reach, past spawn protection. A participant is in
     * Adventure (ADR-0120 D8), so a build-capable game mode is not asked for; blocks are still never placed by hand,
     * because the repair itself commits the replacement on the server.
     *
     * @param action the repair action
     * @param task its server-issued task
     * @return empty when it may proceed, otherwise the named refusal
     */
    public Optional<RepairFaultCode> validateCrew(RepairActionKey action, RepairTask task) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(task, "task");
        ServerPlayer player = player(action.actor());
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return Optional.of(RepairFaultCode.INTERRUPTED);
        }
        return physical(player, action, task);
    }

    private Optional<RepairFaultCode> physical(ServerPlayer player, RepairActionKey action, RepairTask task) {
        if (RepairToolItem.toolOf(player.getMainHandItem())
                .filter(task.recipe().tool()::equals)
                .isEmpty()) {
            return Optional.of(RepairFaultCode.TOOL_MISSING);
        }
        Optional<RepairFaultCode> protection = protection(player, task);
        if (protection.isPresent()) {
            return protection;
        }
        return locations.validateProximity(action, task);
    }

    private Optional<RepairFaultCode> protection(ServerPlayer player, RepairTask task) {
        Optional<RepairWorldTarget> target = locations.worldTarget(task);
        if (target.isEmpty()) {
            return Optional.of(RepairFaultCode.SHIP_UNAVAILABLE);
        }
        RepairWorldTarget worldTarget = target.orElseThrow();
        ServerLevel level = level(worldTarget.dimension());
        if (level == null) {
            return Optional.of(RepairFaultCode.SHIP_UNAVAILABLE);
        }
        BlockPos block = BlockPos.containing(
                worldTarget.point().x(), worldTarget.point().y(), worldTarget.point().z());
        return server.isUnderSpawnProtection(level, block, player) || !player.mayInteract(level, block)
                ? Optional.of(RepairFaultCode.PROTECTION_DENIED)
                : Optional.empty();
    }

    private ServerPlayer player(ActorKey actor) {
        return server.getPlayerList().getPlayers().stream()
                .filter(candidate -> ActorKeys.fromUuid(candidate.getUUID()).equals(actor))
                .findFirst()
                .orElse(null);
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().getNamespace().equals(dimension.namespace())
                    && level.dimension().location().getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
