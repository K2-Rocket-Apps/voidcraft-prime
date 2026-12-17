package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SupportCut;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resumable counterpart of StructuralPartition's six-face observation (#678). The short plan-time
 * test can prove a cut harmless. Only a committed removal can open a job. A new edit invalidates
 * its frontier. No traversal is saved across epochs or trusted across a restart.
 */
final class SupportPartitions {
    private static final int MAX_ACTIVE = 4;
    private static final int MAX_VISITED = 262_144;
    private final ShipBlockPort blocks;
    private final ComponentRegistry components;
    private final DamageState state;
    private final Map<ShipKey, Walk> jobs = new LinkedHashMap<>();
    private final Set<ShipKey> settled = new java.util.HashSet<>();
    private final Map<ShipKey, Long> retry = new HashMap<>();
    private int cursor;
    private long previousTick = -1;

    SupportPartitions(ShipBlockPort blocks, ComponentRegistry components, DamageState state) {
        this.blocks = blocks;
        this.components = components;
        this.state = state;
        blocks.addStructureListener(change -> {
            var ship = change.ship().ship();
            invalidate(ship);
            // Keep both shores reachable even when subsequent mining removes a representative.
            if (change.kind() == dev.voidcraft.model.block.StructureChangeKind.BLOCKS_REMOVED) {
                state.support(ship).ifPresent(cut -> {
                    var seeds = new ArrayList<>(cut.seeds());
                    if (seeds.size() < SupportCut.MAX_SEEDS && !seeds.contains(change.region().min())) {
                        seeds.add(change.region().min());
                    }
                    state.support(ship, Optional.of(new SupportCut(cut.generation(), cut.ordinal(), cut.tick(),
                            seeds, PartitionVerdict.INCONCLUSIVE, List.of())));
                });
            }
        });
        components.addCommitListener(event -> {
            if (event instanceof ComponentEvent.Registered || event instanceof ComponentEvent.Updated update
                    && (!update.after().placement().equals(update.before().placement())
                            || update.before().operatingState() == ComponentOperatingState.INOPERATIVE
                                    && !update.after().operatingState().inoperative())) {
                invalidate(event.ship());
            }
        });
    }

    void invalidate(ShipKey ship) {
        jobs.remove(ship);
        settled.remove(ship);
        retry.remove(ship);
    }

    void committed(DamagePlan plan, ContactDamageRequest request, TickStamp now) {
        if (plan.mutations().isEmpty()) {
            return;
        }
        ShipKey ship = plan.ship().ship();
        invalidate(ship);
        var previous = state.support(ship);
        if (previous.isEmpty() && (request == null || plan.split().verdict() == PartitionVerdict.CONNECTED)) {
            return;
        }
        var removed = plan.mutations().stream().filter(BlockMutation.RemoveBlock.class::isInstance)
                .map(BlockMutation::cell).toList();
        if (removed.isEmpty()) {
            return;
        }
        var seeds = new ArrayList<>(previous.map(SupportCut::seeds).orElse(List.of()));
        seeds.addAll(removed);
        var old = previous.orElse(null);
        var episode = request == null ? null : request.plan().patch().episode();
        state.support(ship, Optional.of(new SupportCut(
                episode == null ? old.generation() : episode.generation(),
                episode == null ? old.ordinal() : episode.ordinal(),
                episode == null ? old.tick() : now.tick(),
                seeds.subList(0, Math.min(seeds.size(), SupportCut.MAX_SEEDS)),
                PartitionVerdict.INCONCLUSIVE, List.of())));
    }

    /** P8 after normal damage transactions. Shared visit budget, including unsuccessful reads. */
    void advance(Set<ShipHandle> active, Set<ShipKey> reserved, TickStamp now, int budget) {
        if (previousTick == now.tick()) {
            return;
        }
        previousTick = now.tick();
        state.beginSupportTick();
        for (var handle : active) {
            var ship = handle.ship();
            if (jobs.size() >= MAX_ACTIVE) {
                break;
            }
            if (jobs.containsKey(ship) || settled.contains(ship) || reserved.contains(ship)
                    || retry.getOrDefault(ship, -1L) > now.tick()) {
                continue;
            }
            state.support(ship).ifPresent(cut -> {
                state.support(ship, Optional.of(cut.pending()));
                jobs.put(ship, new Walk(handle, cut.pending()));
            });
        }
        var due = List.copyOf(jobs.values());
        for (int i = 0; i < due.size() && budget > 0; i++) {
            var walk = due.get(Math.floorMod(cursor + i, due.size()));
            var ship = walk.handle.ship();
            if (!active.contains(walk.handle) || reserved.contains(ship)) {
                invalidate(ship);
                continue;
            }
            int share = Math.max(1, budget / (due.size() - i));
            budget -= share;
            walk.visits = 0;
            boolean done = walk.step(now, share);
            state.supportVisits(ship, walk.visits);
            if (done) {
                jobs.remove(ship);
                if (state.support(ship).isPresent()) {
                    settled.add(ship);
                }
            }
        }
        cursor++;
    }

    private final class Walk {
        private final ShipHandle handle;
        private final SupportCut cut;
        private final Map<BlockCell, Part> reached = new HashMap<>();
        private final ArrayDeque<BlockCell> frontier = new ArrayDeque<>();
        private final Set<Part> parts = new java.util.LinkedHashSet<>();
        private int visits;
        private int seed;
        private int face;
        private int open;
        private int largestClosed;
        private Optional<ComponentKey> after = Optional.empty();
        private Part main;
        private boolean classified;

        Walk(ShipHandle handle, SupportCut cut) {
            this.handle = handle;
            this.cut = cut;
        }

        boolean step(TickStamp now, int budget) {
            // No answer from an incomplete seed list or exhausted workspace. Stay inconclusive until an edit.
            if (cut.seeds().size() == SupportCut.MAX_SEEDS) {
                return true;
            }
            for (int n = 0; !classified && n < budget; n++) {
                if (reached.size() >= MAX_VISITED) {
                    return true;
                }
                boolean seeding = seed < cut.seeds().size();
                if (!seeding && (parts.size() <= 1 || frontier.isEmpty())) {
                    classified = true;
                    break;
                }
                visits++;
                BlockCell from = seeding ? cut.seeds().get(seed) : frontier.element();
                BlockCell cell = face == 6 ? from : StructuralPartition.neighbour(from, face);
                Part owner = seeding ? null : reached.get(from).root();
                Part found = reached.get(cell);
                if (found == null) {
                    var sample = blocks.sample(handle, cell);
                    if (!sample.isAvailable()) {
                        // A non-resident neighbour must not monopolise a worker needed by another hull.
                        jobs.remove(handle.ship());
                        retry.put(handle.ship(), now.tick() + 20);
                        return false;
                    }
                    if (StructuralPartition.carriesLoad(sample.orElseThrow())) {
                        if (owner == null) {
                            owner = new Part(cell);
                            parts.add(owner);
                            open++;
                        }
                        owner.include(cell);
                        reached.put(cell, owner);
                        frontier.add(cell);
                    }
                } else if (!seeding && found.root() != owner) {
                    Part other = found.root();
                    if (other.count > owner.count) {
                        Part swap = owner;
                        owner = other;
                        other = swap;
                    }
                    owner.absorb(other);
                    parts.remove(other);
                    open--;
                }
                if (++face == (seeding ? 7 : 6)) {
                    face = 0;
                    if (seeding) {
                        seed++;
                    } else {
                        frontier.remove();
                        if (--owner.pending == 0) {
                            open--;
                            largestClosed = Math.max(largestClosed, owner.count);
                        }
                        // The last open root can only grow. Its unvisited cells cannot belong to a
                        // closed root, so a strictly larger main body need not be flooded to completion.
                        if (open == 1 && reached.get(frontier.element()).root().count > largestClosed) {
                            classified = true;
                        }
                    }
                }
            }
            if (!classified) {
                return false;
            }
            if (parts.size() > SupportCut.MAX_REGIONS + 1) {
                return true;
            }
            if (main == null) {
                for (Part part : parts) {
                    if (main == null || part.count > main.count
                            || part.count == main.count && part.anchorBefore(main)) {
                        main = part;
                    }
                }
            }
            var ship = handle.ship();
            var page = components.snapshotRecordsAfter(ship, after, Math.min(budget, 64));
            for (var component : page.matches()) {
                var current = component.operatingState();
                if (current == ComponentOperatingState.DESTROYED || current == ComponentOperatingState.INOPERATIVE) {
                    continue;
                }
                var part = reached.get(component.placement().cell());
                boolean unsupported = part != null && part.root() != main;
                if (unsupported == (current == ComponentOperatingState.DISCONNECTED)) {
                    continue;
                }
                var next = unsupported ? ComponentOperatingState.DISCONNECTED
                        : component.health().current() < component.health().maximum()
                                ? ComponentOperatingState.DEGRADED : ComponentOperatingState.OPERATIONAL;
                if (!components.update(component.key(), ship, component.revision(), component.health(),
                        next, component.extension(), ComponentCause.STRUCTURAL_SUPPORT, now).isAvailable()) {
                    return false;
                }
            }
            after = page.lastExamined();
            if (!page.exhausted()) {
                return false;
            }
            if (parts.size() < 2) {
                state.support(ship, Optional.empty());
            } else {
                var regions = parts.stream().filter(part -> part != main)
                        .map(part -> new SupportCut.Region(BlockRegion.between(part.min, part.max), part.count))
                        .toList();
                state.support(ship, Optional.of(new SupportCut(cut.generation(), cut.ordinal(), cut.tick(),
                        parts.stream().map(part -> part.anchor).toList(), PartitionVerdict.DISCONNECTED, regions)));
            }
            return true;
        }
    }

    /** Union by size. Count includes only occupied cells, pending counts unexpanded frontiers. */
    private static final class Part {
        final BlockCell anchor;
        BlockCell min;
        BlockCell max;
        Part parent = this;
        int count;
        int pending;

        Part(BlockCell anchor) {
            this.anchor = min = max = anchor;
        }

        Part root() {
            Part part = this;
            while (part.parent != part) {
                part = part.parent;
            }
            return part;
        }

        boolean anchorBefore(Part other) {
            BlockCell b = other.anchor;
            if (anchor.x() != b.x()) {
                return anchor.x() < b.x();
            }
            return anchor.y() == b.y() ? anchor.z() < b.z() : anchor.y() < b.y();
        }

        void include(BlockCell cell) {
            expand(cell);
            count++;
            pending++;
        }

        void absorb(Part other) {
            other.parent = this;
            expand(other.min);
            expand(other.max);
            count += other.count;
            pending += other.pending;
        }

        void expand(BlockCell cell) {
            min = new BlockCell(Math.min(min.x(), cell.x()), Math.min(min.y(), cell.y()), Math.min(min.z(), cell.z()));
            max = new BlockCell(Math.max(max.x(), cell.x()), Math.max(max.y(), cell.y()), Math.max(max.z(), cell.z()));
        }
    }
}
