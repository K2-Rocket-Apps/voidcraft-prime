package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.IntToLongFunction;

/**
 * Region decomposition over an 8-cell grid: the production candidate.
 *
 * <p>Each stored region keeps its air components, face bitmasks, and sizes; compartments are
 * connected components over that region-component graph, with unstored in-bounds regions as
 * implicit all-air nodes. An edit recomputes one region — 512 cells — and then repairs the graph
 * by walking only the compartments the edit touches, so the cost of a cut scales with the
 * affected rooms' region counts rather than their cell counts. Repair work is staged and committed
 * only at convergence, so a budget-bounded tick never publishes half a split.
 */
public final class RegionGraphEngine extends AbstractCompartmentEngine {

    /** The algorithm name jobs resolve. */
    public static final String NAME = "region-graph";

    private static final long ALL_FACE_BITS = -1L;
    private static final int IMPLICIT = -1;

    private final Map<RegionKey, LocalTopology> locals = new LinkedHashMap<>();
    private final Map<RegionKey, long[]> assigned = new LinkedHashMap<>();
    private final Map<RegionKey, Long> implicitAssigned = new LinkedHashMap<>();
    private final Map<Long, int[]> records = new LinkedHashMap<>();
    private final Map<Long, BlockCell> recordAnchors = new LinkedHashMap<>();
    private final LinkedHashSet<RegionKey> dirtyLocal = new LinkedHashSet<>();
    private final LinkedHashSet<RegionKey> seedRegions = new LinkedHashSet<>();
    private final LinkedHashSet<Long> touchedOldIds = new LinkedHashSet<>();
    private final Map<RegionKey, short[]> frozenComponents = new HashMap<>();
    private final Map<RegionKey, long[]> frozenAssigned = new HashMap<>();
    private final Map<RegionKey, Long> frozenImplicit = new HashMap<>();
    private Walk walk;
    private long nextId = 1L;
    private CompartmentLookup continuitySeed;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public long mintWatermark() {
        return nextId;
    }

    @Override
    protected void seedContinuity(CompartmentLookup previous, long mintWatermark) {
        continuitySeed = previous;
        nextId = Math.max(nextId, mintWatermark);
    }

    @Override
    protected void resetPartition() {
        locals.clear();
        assigned.clear();
        implicitAssigned.clear();
        records.clear();
        recordAnchors.clear();
        dirtyLocal.clear();
        seedRegions.clear();
        touchedOldIds.clear();
        frozenComponents.clear();
        frozenAssigned.clear();
        frozenImplicit.clear();
        walk = null;
        nextId = 1L;
        continuitySeed = null;
    }

    @Override
    protected void scheduleFullRebuild() {
        dirtyLocal.addAll(grid.regions().keySet());
        dirtyLocal.addAll(new ArrayList<>(locals.keySet()));
        walk = null;
    }

    @Override
    protected void schedulePartitionEdit(BlockCell cell) {
        dirtyLocal.add(RegionKey.of(cell));
        walk = null;
    }

    @Override
    protected boolean partitionPending() {
        return !dirtyLocal.isEmpty() || walk != null || !seedRegions.isEmpty();
    }

    @Override
    protected int pumpPartition(int visitBudget) {
        Optional<RegionBounds> bounds = grid.bounds();
        if (bounds.isEmpty()) {
            resetDerivedState();
            return 1;
        }
        int used = purgeOutOfBoundsImplicit(bounds.get());
        while (!dirtyLocal.isEmpty() && used < visitBudget) {
            RegionKey region = dirtyLocal.iterator().next();
            dirtyLocal.remove(region);
            used += recomputeLocal(region);
            seedRegions.add(region);
            walk = null;
        }
        if (used >= visitBudget) {
            return used;
        }
        if (walk == null && !seedRegions.isEmpty()) {
            walk = new Walk(bounds.get(), seedNodes(bounds.get()));
        }
        if (walk != null) {
            used += walk.advance(visitBudget - used);
            if (walk.done()) {
                used += commit(walk);
                walk = null;
                seedRegions.clear();
                touchedOldIds.clear();
            }
        }
        return used;
    }

    @Override
    protected long labelOf(BlockCell cell) {
        RegionKey region = RegionKey.of(cell);
        LocalTopology local = locals.get(region);
        if (local != null) {
            int component = local.cellComponent[RegionKey.indexOf(cell)];
            if (component < 0) {
                return NONE;
            }
            long[] ids = assigned.get(region);
            return ids == null ? NONE : ids[component];
        }
        Optional<RegionBounds> bounds = grid.bounds();
        if (bounds.isEmpty() || !bounds.get().contains(region)) {
            return EXTERIOR;
        }
        Long implicit = implicitAssigned.get(region);
        return implicit == null ? EXTERIOR : implicit;
    }

    @Override
    protected int[] figuresFor(CompartmentId id) {
        int[] figures = records.get(id.value());
        return figures == null ? null : figures.clone();
    }

    @Override
    protected BlockCell anchorFor(CompartmentId id) {
        return recordAnchors.get(id.value());
    }

    @Override
    protected CompartmentLookup buildLookup() {
        // The frozen tables are maintained at commit for touched regions only, so a publish
        // shallow-copies map references instead of cloning every region's arrays.
        Map<RegionKey, short[]> components = Map.copyOf(frozenComponents);
        Map<RegionKey, long[]> ids = Map.copyOf(frozenAssigned);
        Map<RegionKey, Long> implicit = Map.copyOf(frozenImplicit);
        return cell -> {
            RegionKey region = RegionKey.of(cell);
            short[] regionComponents = components.get(region);
            if (regionComponents != null) {
                int component = regionComponents[RegionKey.indexOf(cell)];
                if (component < 0) {
                    return Optional.empty();
                }
                long[] regionIds = ids.get(region);
                if (regionIds == null
                        || component >= regionIds.length
                        || regionIds[component] <= 0L) {
                    return Optional.empty();
                }
                return Optional.of(new CompartmentId(regionIds[component]));
            }
            Long id = implicit.get(region);
            return id == null ? Optional.empty() : Optional.of(new CompartmentId(id));
        };
    }

    @Override
    protected void forEachMember(BiConsumer<CompartmentId, BlockCell> consumer) {
        for (Map.Entry<RegionKey, LocalTopology> entry : locals.entrySet()) {
            long[] ids = assigned.get(entry.getKey());
            if (ids == null) {
                continue;
            }
            short[] components = entry.getValue().cellComponent;
            for (int index = 0; index < RegionKey.CELLS; index++) {
                int component = components[index];
                if (component >= 0 && ids[component] > 0L) {
                    consumer.accept(
                            new CompartmentId(ids[component]), entry.getKey().cellAt(index));
                }
            }
        }
        for (Map.Entry<RegionKey, Long> entry : implicitAssigned.entrySet()) {
            CompartmentId id = new CompartmentId(entry.getValue());
            for (int index = 0; index < RegionKey.CELLS; index++) {
                consumer.accept(id, entry.getKey().cellAt(index));
            }
        }
    }

    /**
     * Retained derived-state bytes, counted from the live structures: component index, sizes,
     * masks, and assignments per stored region, plus implicit and record entries. An estimate
     * for evidence, not an exact heap measurement.
     */
    long retainedStructureBytes() {
        long bytes = 0L;
        for (Map.Entry<RegionKey, LocalTopology> entry : locals.entrySet()) {
            LocalTopology local = entry.getValue();
            bytes += (long) local.cellComponent.length * Short.BYTES;
            bytes += (long) local.componentCount * (3L * Integer.BYTES + 6L * Long.BYTES);
            bytes += 6L * Long.BYTES;
            long[] ids = assigned.get(entry.getKey());
            bytes += ids == null ? 0L : (long) ids.length * Long.BYTES;
        }
        bytes += (long) implicitAssigned.size() * 24L;
        bytes += (long) records.size() * 48L;
        return bytes;
    }

    /**
     * Drop implicit assignments whose regions fell outside the stored-region box. Nothing seeds
     * an out-of-bounds region, so without this purge a batch that shrinks the box past an
     * enclosed implicit region would leave its assignment, record, and lookup entry behind for
     * ever — a phantom compartment of pure vacuum. Found by independent review.
     */
    private int purgeOutOfBoundsImplicit(RegionBounds bounds) {
        if (implicitAssigned.isEmpty()) {
            return 0;
        }
        int used = 0;
        LinkedHashSet<RegionKey> purged = new LinkedHashSet<>();
        java.util.Iterator<Map.Entry<RegionKey, Long>> entries =
                implicitAssigned.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<RegionKey, Long> entry = entries.next();
            used++;
            if (!bounds.contains(entry.getKey())) {
                touchedOldIds.add(entry.getValue());
                purged.add(entry.getKey());
                entries.remove();
            }
        }
        if (!purged.isEmpty()) {
            for (RegionKey region : purged) {
                frozenImplicit.remove(region);
            }
            invalidateRegions(purged);
        }
        return used;
    }

    private void resetDerivedState() {
        for (long id : new ArrayList<>(records.keySet())) {
            compartmentRetired(id);
        }
        locals.clear();
        assigned.clear();
        implicitAssigned.clear();
        records.clear();
        recordAnchors.clear();
        dirtyLocal.clear();
        seedRegions.clear();
        touchedOldIds.clear();
        frozenComponents.clear();
        frozenAssigned.clear();
        frozenImplicit.clear();
        walk = null;
    }

    /** Recompute one region's local topology; 512 cells plus a fixed border cost. */
    private int recomputeLocal(RegionKey region) {
        LocalTopology previous = locals.get(region);
        long[] previousIds = assigned.get(region);
        Long previousImplicit = implicitAssigned.remove(region);
        IntToLongFunction previousLabel = index -> {
            if (previous != null) {
                int component = previous.cellComponent[index];
                if (component < 0 || previousIds == null) {
                    return NONE;
                }
                return previousIds[component];
            }
            if (previousImplicit != null) {
                return previousImplicit;
            }
            if (continuitySeed != null) {
                return continuitySeed.compartmentAt(region.cellAt(index))
                        .map(dev.voidcraft.model.atmosphere.CompartmentId::value)
                        .orElse(NONE);
            }
            return NONE;
        };
        rememberOldIds(previous, previousIds, previousImplicit);
        if (!grid.stored(region)) {
            locals.remove(region);
            assigned.remove(region);
            return 1;
        }
        LocalTopology rebuilt = LocalTopology.build(grid.region(region), previousLabel);
        locals.put(region, rebuilt);
        assigned.put(region, new long[rebuilt.componentCount]);
        return RegionKey.CELLS;
    }

    private void rememberOldIds(LocalTopology previous, long[] previousIds, Long previousImplicit) {
        if (previousIds != null) {
            for (long id : previousIds) {
                if (id > 0L) {
                    touchedOldIds.add(id);
                }
            }
        }
        if (previousImplicit != null) {
            touchedOldIds.add(previousImplicit);
        }
    }

    private List<Node> seedNodes(RegionBounds bounds) {
        LinkedHashSet<Node> seeds = new LinkedHashSet<>();
        for (RegionKey region : seedRegions) {
            addRegionSeeds(seeds, region, bounds);
            for (int[] face : FACES) {
                addRegionSeeds(seeds, region.offset(face[0], face[1], face[2]), bounds);
            }
        }
        return new ArrayList<>(seeds);
    }

    private void addRegionSeeds(LinkedHashSet<Node> seeds, RegionKey region, RegionBounds bounds) {
        LocalTopology local = locals.get(region);
        if (local != null) {
            for (int component = 0; component < local.componentCount; component++) {
                seeds.add(new Node(region, component));
            }
        } else if (bounds.contains(region)) {
            seeds.add(new Node(region, IMPLICIT));
        }
    }

    /** One region-component node; component {@link #IMPLICIT} is an unstored in-bounds region. */
    private record Node(RegionKey region, int component) {
    }

    /** The staged repair walk: claims nodes into groups and commits only at convergence. */
    private final class Walk {

        private final RegionBounds bounds;
        private final ArrayDeque<Node> frontier = new ArrayDeque<>();
        private final Map<Node, Integer> claimed = new LinkedHashMap<>();
        private final List<Integer> parent = new ArrayList<>();
        private final List<Boolean> exterior = new ArrayList<>();

        private Walk(RegionBounds bounds, List<Node> seeds) {
            this.bounds = bounds;
            for (Node seed : seeds) {
                if (!claimed.containsKey(seed)) {
                    int group = parent.size();
                    parent.add(group);
                    exterior.add(false);
                    claimed.put(seed, group);
                    frontier.add(seed);
                }
            }
        }

        private boolean done() {
            return frontier.isEmpty();
        }

        private int advance(int visitBudget) {
            int used = 0;
            while (!frontier.isEmpty() && used < visitBudget) {
                Node node = frontier.poll();
                used++;
                int group = root(claimed.get(node));
                if (node.component() == IMPLICIT) {
                    expandImplicit(node, group);
                } else {
                    expandStored(node, group);
                }
            }
            return used;
        }

        private void expandImplicit(Node node, int group) {
            for (int direction = 0; direction < 6; direction++) {
                RegionKey next = offset(node.region(), direction);
                if (!bounds.contains(next)) {
                    exterior.set(group, true);
                    continue;
                }
                LocalTopology local = locals.get(next);
                if (local == null) {
                    claim(new Node(next, IMPLICIT), group);
                    continue;
                }
                int opposite = direction ^ 1;
                for (int component = 0; component < local.componentCount; component++) {
                    if (local.faceMask[opposite][component] != 0L) {
                        claim(new Node(next, component), group);
                    }
                }
            }
        }

        private void expandStored(Node node, int group) {
            LocalTopology local = locals.get(node.region());
            for (int direction = 0; direction < 6; direction++) {
                long mask = local.faceMask[direction][node.component()];
                if (mask == 0L) {
                    continue;
                }
                RegionKey next = offset(node.region(), direction);
                if (!bounds.contains(next)) {
                    exterior.set(group, true);
                    continue;
                }
                LocalTopology far = locals.get(next);
                if (far == null) {
                    claim(new Node(next, IMPLICIT), group);
                    continue;
                }
                int opposite = direction ^ 1;
                for (int component = 0; component < far.componentCount; component++) {
                    if ((far.faceMask[opposite][component] & mask) != 0L) {
                        claim(new Node(next, component), group);
                    }
                }
            }
        }

        private void claim(Node node, int group) {
            Integer existing = claimed.get(node);
            if (existing == null) {
                claimed.put(node, group);
                frontier.add(node);
                return;
            }
            // Re-root both sides before unioning: the claimer's group can stop being a root
            // mid-expansion, and re-parenting a non-root would split an already-merged set.
            int existingRoot = root(existing);
            int claimerRoot = root(group);
            if (existingRoot != claimerRoot) {
                int merged = Math.min(existingRoot, claimerRoot);
                parent.set(Math.max(existingRoot, claimerRoot), merged);
                exterior.set(merged, exterior.get(existingRoot) || exterior.get(claimerRoot));
            }
        }

        private int root(int group) {
            int current = group;
            while (parent.get(current) != current) {
                current = parent.get(current);
            }
            return current;
        }

        private RegionKey offset(RegionKey region, int direction) {
            int[] face = FACES[direction];
            return region.offset(face[0], face[1], face[2]);
        }
    }

    /** Apply a converged walk: identities, assignments, and per-compartment figures. */
    private int commit(Walk finished) {
        int used = 0;

        // Gather groups by root, with exterior flags OR-ed across merged groups.
        Map<Integer, List<Node>> byRoot = new LinkedHashMap<>();
        Map<Integer, Boolean> rootExterior = new LinkedHashMap<>();
        for (Map.Entry<Node, Integer> entry : finished.claimed.entrySet()) {
            int root = finished.root(entry.getValue());
            byRoot.computeIfAbsent(root, unused -> new ArrayList<>()).add(entry.getKey());
        }
        for (int group = 0; group < finished.parent.size(); group++) {
            int root = finished.root(group);
            rootExterior.merge(root, finished.exterior.get(group), Boolean::logicalOr);
        }

        // Interior groups feed the continuity policy; every touched old id is affected.
        List<Integer> interiorRoots = new ArrayList<>();
        List<ContinuityPolicy.Group> groups = new ArrayList<>();
        LinkedHashSet<Long> affectedOldIds = new LinkedHashSet<>(touchedOldIds);
        for (Map.Entry<Integer, List<Node>> entry : byRoot.entrySet()) {
            Map<Long, Long> overlap = new LinkedHashMap<>();
            BlockCell anchor = null;
            for (Node node : entry.getValue()) {
                used++;
                anchor = earlier(anchor, nodeAnchor(node));
                accumulateOverlap(node, overlap);
            }
            affectedOldIds.addAll(overlap.keySet());
            if (!rootExterior.getOrDefault(entry.getKey(), false)) {
                interiorRoots.add(entry.getKey());
                groups.add(new ContinuityPolicy.Group(anchor, overlap));
            }
        }
        long[] identities = ContinuityPolicy.assign(groups, () -> nextId++);

        // Write assignments and rebuild the touched records.
        LinkedHashSet<RegionKey> touchedRegions = new LinkedHashSet<>(seedRegions);
        LinkedHashSet<Long> survivors = new LinkedHashSet<>();
        for (int index = 0; index < interiorRoots.size(); index++) {
            long id = identities[index];
            survivors.add(id);
            int volume = 0;
            int boundary = 0;
            for (Node node : byRoot.get(interiorRoots.get(index))) {
                used++;
                touchedRegions.add(node.region());
                if (node.component() == IMPLICIT) {
                    implicitAssigned.put(node.region(), id);
                    volume += RegionKey.CELLS;
                    boundary += implicitBoundary(node.region());
                } else {
                    assigned.get(node.region())[node.component()] = id;
                    LocalTopology local = locals.get(node.region());
                    volume += local.size[node.component()];
                    boundary += storedBoundary(node.region(), local, node.component());
                }
            }
            records.put(id, new int[] {volume, boundary});
            recordAnchors.put(id, groups.get(index).anchor());
            compartmentChanged(id);
        }
        for (Map.Entry<Integer, List<Node>> entry : byRoot.entrySet()) {
            if (!rootExterior.getOrDefault(entry.getKey(), false)) {
                continue;
            }
            for (Node node : entry.getValue()) {
                used++;
                touchedRegions.add(node.region());
                if (node.component() == IMPLICIT) {
                    implicitAssigned.remove(node.region());
                } else {
                    assigned.get(node.region())[node.component()] = EXTERIOR;
                }
            }
        }
        for (Long oldId : affectedOldIds) {
            if (!survivors.contains(oldId)) {
                records.remove(oldId);
                recordAnchors.remove(oldId);
                compartmentRetired(oldId);
            }
        }
        used += refreshFrozen(touchedRegions);
        invalidateRegions(touchedRegions);
        continuitySeed = null;
        return used;
    }

    /** Bring the frozen lookup tables up to date for regions this commit touched. */
    private int refreshFrozen(Collection<RegionKey> touchedRegions) {
        int used = 0;
        for (RegionKey region : touchedRegions) {
            used++;
            LocalTopology local = locals.get(region);
            if (local == null) {
                frozenComponents.remove(region);
                frozenAssigned.remove(region);
            } else {
                frozenComponents.put(region, local.cellComponent);
                frozenAssigned.put(region, assigned.get(region).clone());
            }
            Long implicit = implicitAssigned.get(region);
            if (implicit == null) {
                frozenImplicit.remove(region);
            } else {
                frozenImplicit.put(region, implicit);
            }
        }
        return used;
    }

    private void accumulateOverlap(Node node, Map<Long, Long> overlap) {
        if (node.component() == IMPLICIT) {
            Long previous = implicitAssigned.get(node.region());
            if (previous != null) {
                overlap.merge(previous, (long) RegionKey.CELLS, Long::sum);
            } else if (continuitySeed != null) {
                continuitySeed.compartmentAt(node.region().cellAt(0)).ifPresent(id ->
                        overlap.merge(id.value(), (long) RegionKey.CELLS, Long::sum));
            }
            return;
        }
        long id = assigned.get(node.region())[node.component()];
        LocalTopology local = locals.get(node.region());
        if (id > 0L) {
            overlap.merge(id, (long) local.size[node.component()], Long::sum);
            return;
        }
        if (id == EXTERIOR) {
            // An exterior-assigned node's recompute votes are stale history; letting them count
            // could revive a retired id. Hardening from independent review.
            return;
        }
        Map<Long, Long> votes = local.votes.get(node.component());
        for (Map.Entry<Long, Long> vote : votes.entrySet()) {
            overlap.merge(vote.getKey(), vote.getValue(), Long::sum);
        }
    }

    private BlockCell nodeAnchor(Node node) {
        if (node.component() == IMPLICIT) {
            return node.region().cellAt(0);
        }
        LocalTopology local = locals.get(node.region());
        return node.region().cellAt(local.anchorIndex[node.component()]);
    }

    private int storedBoundary(RegionKey region, LocalTopology local, int component) {
        int boundary = local.internalBoundary[component];
        for (int direction = 0; direction < 6; direction++) {
            long mask = local.faceMask[direction][component];
            if (mask == 0L) {
                continue;
            }
            boundary += Long.bitCount(mask)
                    - Long.bitCount(mask & neighbourAirMask(region, direction));
        }
        return boundary;
    }

    private int implicitBoundary(RegionKey region) {
        int boundary = 0;
        for (int direction = 0; direction < 6; direction++) {
            int[] face = FACES[direction];
            LocalTopology neighbour = locals.get(region.offset(face[0], face[1], face[2]));
            if (neighbour != null) {
                boundary += 64 - Long.bitCount(neighbour.airMask[direction ^ 1]);
            }
        }
        return boundary;
    }

    private long neighbourAirMask(RegionKey region, int direction) {
        int[] face = FACES[direction];
        LocalTopology neighbour = locals.get(region.offset(face[0], face[1], face[2]));
        if (neighbour == null) {
            return ALL_FACE_BITS;
        }
        return neighbour.airMask[direction ^ 1];
    }

    private static BlockCell earlier(BlockCell current, BlockCell candidate) {
        if (current == null
                || CompartmentChecksum.CELL_ORDER.compare(candidate, current) < 0) {
            return candidate;
        }
        return current;
    }

    /** One stored region's air components, face masks, and continuity votes. */
    private static final class LocalTopology {

        final short[] cellComponent;
        final int componentCount;
        final int[] size;
        final int[] internalBoundary;
        final int[] anchorIndex;
        final long[][] faceMask;
        final long[] airMask;
        final List<Map<Long, Long>> votes;

        private LocalTopology(
                short[] cellComponent,
                int componentCount,
                int[] size,
                int[] internalBoundary,
                int[] anchorIndex,
                long[][] faceMask,
                long[] airMask,
                List<Map<Long, Long>> votes) {
            this.cellComponent = cellComponent;
            this.componentCount = componentCount;
            this.size = size;
            this.internalBoundary = internalBoundary;
            this.anchorIndex = anchorIndex;
            this.faceMask = faceMask;
            this.airMask = airMask;
            this.votes = votes;
        }

        static LocalTopology build(RegionState state, IntToLongFunction previousLabel) {
            short[] component = new short[RegionKey.CELLS];
            java.util.Arrays.fill(component, (short) -1);
            List<Integer> sizes = new ArrayList<>();
            List<Integer> boundaries = new ArrayList<>();
            List<Integer> anchors = new ArrayList<>();
            List<Map<Long, Long>> votes = new ArrayList<>();
            List<long[]> masks = new ArrayList<>();
            long[] airMask = new long[6];
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (int start = 0; start < RegionKey.CELLS; start++) {
                if (component[start] >= 0 || state.substanceAt(start) != CellSubstance.AIR) {
                    continue;
                }
                int index = sizes.size();
                if (index > Short.MAX_VALUE) {
                    throw new IllegalStateException("more than 128 components in one region");
                }
                int size = 0;
                int boundary = 0;
                int anchor = start;
                long[] mask = new long[6];
                Map<Long, Long> vote = new LinkedHashMap<>();
                component[start] = (short) index;
                queue.add(start);
                while (!queue.isEmpty()) {
                    int cell = queue.poll();
                    size++;
                    if (cellBefore(cell, anchor)) {
                        anchor = cell;
                    }
                    long previous = previousLabel.applyAsLong(cell);
                    if (previous > 0L) {
                        vote.merge(previous, 1L, Long::sum);
                    }
                    int x = cell & 7;
                    int y = (cell >> 3) & 7;
                    int z = cell >> 6;
                    boundary += visitNeighbour(
                            state, component, queue, index, x == 7, 0, x, y, z, cell + 1, mask);
                    boundary += visitNeighbour(
                            state, component, queue, index, x == 0, 1, x, y, z, cell - 1, mask);
                    boundary += visitNeighbour(
                            state, component, queue, index, y == 7, 2, x, y, z, cell + 8, mask);
                    boundary += visitNeighbour(
                            state, component, queue, index, y == 0, 3, x, y, z, cell - 8, mask);
                    boundary += visitNeighbour(
                            state, component, queue, index, z == 7, 4, x, y, z, cell + 64, mask);
                    boundary += visitNeighbour(
                            state, component, queue, index, z == 0, 5, x, y, z, cell - 64, mask);
                }
                sizes.add(size);
                boundaries.add(boundary);
                anchors.add(anchor);
                votes.add(vote);
                masks.add(mask);
                for (int direction = 0; direction < 6; direction++) {
                    airMask[direction] |= mask[direction];
                }
            }
            int count = sizes.size();
            long[][] faceMask = new long[6][count];
            int[] size = new int[count];
            int[] internalBoundary = new int[count];
            int[] anchorIndex = new int[count];
            for (int i = 0; i < count; i++) {
                size[i] = sizes.get(i);
                internalBoundary[i] = boundaries.get(i);
                anchorIndex[i] = anchors.get(i);
                for (int direction = 0; direction < 6; direction++) {
                    faceMask[direction][i] = masks.get(i)[direction];
                }
            }
            return new LocalTopology(
                    component, count, size, internalBoundary, anchorIndex, faceMask, airMask,
                    votes);
        }

        /**
         * Handle one neighbour of a member cell during the local flood.
         *
         * @return one when the face is an internal boundary, zero otherwise
         */
        private static int visitNeighbour(
                RegionState state,
                short[] component,
                ArrayDeque<Integer> queue,
                int index,
                boolean border,
                int direction,
                int x, int y, int z,
                int neighbour,
                long[] mask) {
            if (border) {
                mask[direction] |= 1L << faceBit(direction, x, y, z);
                return 0;
            }
            if (state.substanceAt(neighbour) != CellSubstance.AIR) {
                return 1;
            }
            if (component[neighbour] < 0) {
                component[neighbour] = (short) index;
                queue.add(neighbour);
            }
            return 0;
        }

        private static int faceBit(int direction, int x, int y, int z) {
            return switch (direction) {
                case 0, 1 -> y + z * 8;
                case 2, 3 -> x + z * 8;
                case 4, 5 -> x + y * 8;
                default -> throw new IllegalArgumentException("direction " + direction);
            };
        }

        private static boolean cellBefore(int candidate, int incumbent) {
            int cx = candidate & 7;
            int cy = (candidate >> 3) & 7;
            int cz = candidate >> 6;
            int ix = incumbent & 7;
            int iy = (incumbent >> 3) & 7;
            int iz = incumbent >> 6;
            if (cx != ix) {
                return cx < ix;
            }
            if (cy != iy) {
                return cy < iy;
            }
            return cz < iz;
        }
    }
}
