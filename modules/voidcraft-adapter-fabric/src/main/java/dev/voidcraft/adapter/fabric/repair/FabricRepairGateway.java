package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.application.repair.RepairActionGateway;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Bounded adapter ingress that converts actual server block uses into P3 repair commands. */
public final class FabricRepairGateway implements RepairInteractionGateway {

    private static final int MAX_PENDING_ACTIONS = 128;

    private final MinecraftServer server;
    private final RepairActionGateway repairs;
    private final Deque<Intent> pending = new ArrayDeque<>();
    private final Map<ActorKey, Long> sequences = new LinkedHashMap<>();
    /** The task the intent being drained reached, so a refusal can name what that task needs. */
    private Optional<RepairTask> lastTask = Optional.empty();

    public FabricRepairGateway(MinecraftServer server, RepairActionGateway repairs) {
        this.server = Objects.requireNonNull(server, "server");
        this.repairs = Objects.requireNonNull(repairs, "repairs");
    }

    @Override
    public boolean submit(ServerPlayer player, BlockPos clicked, Direction face, RepairToolId tool) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(clicked, "clicked");
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(tool, "tool");
        if (pending.size() >= MAX_PENDING_ACTIONS) {
            player.displayClientMessage(Component.literal("Voidcraft repair queue is busy"), true);
            return true;
        }
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        long sequence = sequences.merge(actor, 1L, Math::addExact);
        pending.addLast(new Intent(
                new RepairActionKey(actor, sequence),
                dimensionOf(player),
                cellOf(clicked),
                face,
                tool));
        return true;
    }

    @Override
    public boolean hasTaskAt(ServerPlayer player, BlockPos clicked, Direction face, RepairToolId tool) {
        DimensionKey dimension = dimensionOf(player);
        for (BlockCell cell : List.of(cellOf(clicked), offset(cellOf(clicked), face))) {
            Optional<ShipBlockSite> site = site(dimension, cell);
            if (site.isPresent() && repairs.taskAt(site.orElseThrow().ship(), site.orElseThrow().cell(), tool)
                    .isPresent()) {
                return true;
            }
        }
        return false;
    }

    /** Drains a bounded set of server-authenticated item uses during P3. */
    public int drain(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int processed = 0;
        while (processed < MAX_PENDING_ACTIONS && !pending.isEmpty()) {
            Intent intent = pending.removeFirst();
            lastTask = Optional.empty();
            start(intent, tick).ifPresent(result -> feedback(intent.action().actor(), result, lastTask));
            processed++;
        }
        return processed;
    }

    /** Cancels the actor's work after their authenticated connection closes. */
    public void disconnect(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        pending.removeIf(intent -> intent.action().actor().equals(actor));
        repairs.interruptActor(actor, dev.voidcraft.model.repair.RepairFaultCode.INTERRUPTED);
    }

    private Optional<RepairResult> start(Intent intent, TickStamp tick) {
        List<Optional<ShipBlockSite>> candidates = List.of(
                site(intent.dimension(), intent.clicked()),
                site(intent.dimension(), offset(intent.clicked(), intent.face())));
        for (Optional<ShipBlockSite> candidate : candidates) {
            if (candidate.isEmpty()) {
                continue;
            }
            ShipBlockSite site = candidate.orElseThrow();
            Optional<RepairTask> task = repairs.taskAt(site.ship(), site.cell(), intent.tool());
            if (task.isPresent()) {
                RepairTask work = task.orElseThrow();
                lastTask = Optional.of(work);
                return Optional.of(repairs.start(
                        new RepairRequest(intent.action(), work.id(), work.target()), tick));
            }
        }
        if (!intent.tool().equals(RepairTools.CABLE_SPOOL)) {
            return Optional.empty();
        }
        for (int index = candidates.size() - 1; index >= 0; index--) {
            Optional<ShipBlockSite> candidate = candidates.get(index);
            if (candidate.isPresent()) {
                ShipBlockSite site = candidate.orElseThrow();
                Optional<RepairResult> result = repairs.startEmergencyCable(
                        intent.action(), site.ship(), site.cell(), "crew:emergency-cable", tick);
                if (result.isPresent()) {
                    return result;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<ShipBlockSite> site(DimensionKey dimension, BlockCell placement) {
        return repairs.siteOfPlacedBlock(dimension, placement);
    }

    private void feedback(ActorKey actor, RepairResult result, Optional<RepairTask> task) {
        ServerPlayer player = server.getPlayerList().getPlayers().stream()
                .filter(candidate -> ActorKeys.fromUuid(candidate.getUUID()).equals(actor))
                .findFirst()
                .orElse(null);
        if (player == null) {
            return;
        }
        String message = switch (result.status()) {
            case STARTED -> "Voidcraft repair started";
            case READY_TO_COMMIT -> "Voidcraft repair ready";
            case COMPLETED -> "Voidcraft repair completed";
            case INTERRUPTED -> "Voidcraft repair interrupted: " + result.fault().orElseThrow();
            case REFUSED -> "Voidcraft repair refused: " + refusal(result.fault().orElseThrow(), task);
        };
        player.displayClientMessage(Component.literal(message), true);
    }

    /**
     * A refusal a player can act on: which tool and how much of which block the task needs, when
     * the refusal is that one of them is missing, rather than the bare fault code.
     */
    static String refusal(dev.voidcraft.model.repair.RepairFaultCode fault, Optional<RepairTask> task) {
        return switch (fault) {
            case MATERIAL_MISSING, TOOL_MISSING -> task.map(work -> "needs "
                    + work.recipe().tool().path().replace('_', ' ') + " and "
                    + work.recipe().materials().stream()
                            .map(material -> material.count() + " x " + material.type().namespace() + ":"
                                    + material.type().path())
                            .collect(java.util.stream.Collectors.joining(" + "))
                    + " in your inventory").orElse(fault.name());
            case DRONE_FLEET_BATTLE_DISABLED -> "repair drones are disabled during a Fleet Battle";
            case GRADE_TOO_LOW -> "this needs a higher-grade drone";
            default -> fault.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    private static DimensionKey dimensionOf(ServerPlayer player) {
        ResourceLocation id = player.serverLevel().dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }

    private static BlockCell cellOf(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static BlockCell offset(BlockCell cell, Direction direction) {
        return new BlockCell(
                cell.x() + direction.getStepX(),
                cell.y() + direction.getStepY(),
                cell.z() + direction.getStepZ());
    }

    private record Intent(
            RepairActionKey action, DimensionKey dimension, BlockCell clicked, Direction face, RepairToolId tool) {

        private Intent {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(clicked, "clicked");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(tool, "tool");
        }
    }
}
