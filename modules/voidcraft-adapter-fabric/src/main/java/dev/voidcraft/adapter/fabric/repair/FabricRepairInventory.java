package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Server-thread inventory escrow for physical repair material transactions. */
public final class FabricRepairInventory {

    private final MinecraftServer server;
    private final Map<RepairActionKey, HeldMaterial> held = new LinkedHashMap<>();
    private final Map<ActorKey, List<HeldMaterial>> pendingRefunds = new LinkedHashMap<>();

    public FabricRepairInventory(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
        Objects.requireNonNull(material, "material");
        return reserve(action, tool, List.of(material));
    }

    /**
     * Escrows every material of a recipe from the player's inventory together (design spec section 9): all present,
     * all taken; any short, nothing moves.
     */
    public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
            List<RepairMaterial> materials) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(tool, "tool");
        Objects.requireNonNull(materials, "materials");
        HeldMaterial existing = held.get(action);
        if (existing != null) {
            return existing.state() == State.HELD ? Optional.of(new RepairReservation(action)) : Optional.empty();
        }
        ServerPlayer player = player(action.actor());
        if (player == null || materials.isEmpty()
                || RepairToolItem.toolOf(player.getMainHandItem()).filter(tool::equals).isEmpty()) {
            return Optional.empty();
        }
        List<Item> items = new ArrayList<>(materials.size());
        for (RepairMaterial material : materials) {
            Item item = BuiltInRegistries.ITEM.getOptional(id(material)).orElse(null);
            if (item == null || count(player.getInventory(), item) < material.count()) {
                return Optional.empty();
            }
            items.add(item);
        }
        List<HeldStack> stacks = new ArrayList<>(materials.size());
        for (int index = 0; index < materials.size(); index++) {
            // A match kit's material (Issue #316) comes back a match item if it is refunded, never an ordinary one.
            int count = materials.get(index).count();
            boolean matchItem = remove(player.getInventory(), items.get(index), count);
            stacks.add(new HeldStack(items.get(index), count, matchItem));
        }
        held.put(action, new HeldMaterial(action.actor(), stacks, State.HELD));
        return Optional.of(new RepairReservation(action));
    }

    public void consume(RepairReservation reservation) {
        Objects.requireNonNull(reservation, "reservation");
        held.computeIfPresent(reservation.action(), (action, current) -> current.withState(State.CONSUMED));
    }

    public void refund(RepairReservation reservation) {
        Objects.requireNonNull(reservation, "reservation");
        held.computeIfPresent(reservation.action(), (action, current) -> {
            if (current.state() != State.HELD) {
                return current;
            }
            ServerPlayer player = player(current.actor());
            if (player == null) {
                pendingRefunds.computeIfAbsent(current.actor(), ignored -> new ArrayList<>()).add(current);
            } else {
                restore(player, current);
            }
            return current.withState(State.REFUNDED);
        });
    }

    /** Delivers refunds retained while an actor was disconnected. */
    public void deliverPending(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        List<HeldMaterial> refunds = pendingRefunds.remove(ActorKeys.fromUuid(player.getUUID()));
        if (refunds != null) {
            refunds.forEach(refund -> restore(player, refund));
        }
    }

    private ServerPlayer player(ActorKey actor) {
        return server.getPlayerList().getPlayers().stream()
                .filter(candidate -> ActorKeys.fromUuid(candidate.getUUID()).equals(actor))
                .findFirst()
                .orElse(null);
    }

    private static ResourceLocation id(RepairMaterial material) {
        return new ResourceLocation(material.type().namespace(), material.type().path());
    }

    private static int count(Inventory inventory, Item item) {
        int total = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(item)) {
                total = Math.addExact(total, stack.getCount());
            }
        }
        return total;
    }

    private static boolean remove(Inventory inventory, Item item, int required) {
        int remaining = required;
        boolean matchItem = false;
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.is(item)) {
                continue;
            }
            int consumed = Math.min(remaining, stack.getCount());
            matchItem |= dev.voidcraft.adapter.fabric.match.MatchItems.isMatchItem(stack);
            stack.shrink(consumed);
            remaining -= consumed;
        }
        if (remaining != 0) {
            throw new IllegalStateException("repair escrow removed fewer materials than it counted");
        }
        inventory.setChanged();
        return matchItem;
    }

    private static void restore(ServerPlayer player, HeldMaterial material) {
        for (HeldStack stack : material.stacks()) {
            ItemStack returned = new ItemStack(stack.item(), stack.count());
            if (stack.matchItem()) {
                dev.voidcraft.adapter.fabric.match.MatchItems.mark(returned);
            }
            player.getInventory().add(returned);
            if (!returned.isEmpty()) {
                player.drop(returned, false);
            }
        }
    }

    private record HeldStack(Item item, int count, boolean matchItem) {

        private HeldStack {
            Objects.requireNonNull(item, "item");
            if (count <= 0) {
                throw new IllegalArgumentException("held repair material count must be positive");
            }
        }
    }

    private record HeldMaterial(ActorKey actor, List<HeldStack> stacks, State state) {

        private HeldMaterial {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(state, "state");
            stacks = List.copyOf(stacks);
            if (stacks.isEmpty()) {
                throw new IllegalArgumentException("a held repair escrow holds at least one stack");
            }
        }

        private HeldMaterial withState(State next) {
            return new HeldMaterial(actor, stacks, next);
        }
    }

    private enum State {
        HELD,
        CONSUMED,
        REFUNDED
    }
}
