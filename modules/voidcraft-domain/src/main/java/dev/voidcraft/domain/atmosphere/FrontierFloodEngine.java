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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * Localized cell-level flood repair: the viable alternative candidate.
 *
 * <p>Every member cell carries its compartment id in a per-region array. An edit repairs the
 * labelling by flooding outward from the edit site: a removed seal merges or dissolves by
 * relabelling the smaller side, an added seal re-floods the compartment it cut and the exterior
 * air it may have enclosed. Correct and simple, but its costs scale with the affected
 * compartments' cell counts — the region engine's costs scale with their region counts — and
 * each repair is one atomic unit, so a small pump budget can overshoot by one affected
 * compartment. Both properties are measured and are why this engine is the fallback rather than
 * the production choice.
 */
public final class FrontierFloodEngine extends AbstractCompartmentEngine {

    /** The algorithm name jobs resolve. */
    public static final String NAME = "frontier-flood";

    private final Map<RegionKey, long[]> labels = new LinkedHashMap<>();
    private final Map<Long, Record> records = new LinkedHashMap<>();
    private final LinkedHashSet<BlockCell> reconcile = new LinkedHashSet<>();
    private final LinkedHashSet<Long> touchedIds = new LinkedHashSet<>();
    private final ArrayDeque<RegionKey> rebuildCursor = new ArrayDeque<>();
    private boolean rebuildBorderPass;
    private long nextId = 1L;

    /**
     * Air proven exterior earlier in the same pump. Nothing edits the grid inside a pump, so the
     * verdict stays valid and repeated pocket probes into the same vacuum cost one walk instead
     * of one walk per probe. Cleared on every pump entry.
     */
    private final LinkedHashSet<BlockCell> exteriorMemo = new LinkedHashSet<>();

    private static final class Record {
        int volume;
        int boundary;
        BlockCell anchor;
        final LinkedHashSet<RegionKey> regions = new LinkedHashSet<>();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    protected void resetPartition() {
        labels.clear();
        records.clear();
        reconcile.clear();
        touchedIds.clear();
        rebuildCursor.clear();
        rebuildBorderPass = false;
        nextId = 1L;
    }

    @Override
    protected void scheduleFullRebuild() {
        labels.clear();
        records.clear();
        reconcile.clear();
        touchedIds.clear();
        rebuildCursor.clear();
        rebuildCursor.addAll(grid.regions().keySet());
        rebuildBorderPass = true;
    }

    @Override
    protected void schedulePartitionEdit(BlockCell cell) {
        reconcile.add(cell);
    }

    @Override
    protected boolean partitionPending() {
        return !reconcile.isEmpty() || !touchedIds.isEmpty()
                || !rebuildCursor.isEmpty() || rebuildBorderPass;
    }

    @Override
    protected int pumpPartition(int visitBudget) {
        if (grid.bounds().isEmpty()) {
            labels.clear();
            records.clear();
            reconcile.clear();
            touchedIds.clear();
            rebuildCursor.clear();
            rebuildBorderPass = false;
            return 1;
        }
        int used = 0;
        exteriorMemo.clear();
        while (!rebuildCursor.isEmpty() && used < visitBudget) {
            used += rebuildRegion(rebuildCursor.poll());
        }
        if (rebuildCursor.isEmpty() && rebuildBorderPass && used < visitBudget) {
            used += rebuildBorders();
            rebuildBorderPass = false;
        }
        while (!reconcile.isEmpty() && used < visitBudget) {
            BlockCell cell = reconcile.iterator().next();
            reconcile.remove(cell);
            used += reconcile(cell);
        }
        // Aggregates refresh once per batch, not once per edit: record volumes are approximate
        // between ops, which only steers merge keeper choices, never membership.
        if (reconcile.isEmpty() && !touchedIds.isEmpty()) {
            for (long id : List.copyOf(touchedIds)) {
                Record record = records.get(id);
                if (record != null) {
                    used += refreshAggregates(id, record);
                }
            }
            touchedIds.clear();
        }
        return used;
    }

    @Override
    protected long labelOf(BlockCell cell) {
        long label = labelAt(cell);
        if (label > 0L) {
            return label;
        }
        if (grid.substanceAt(cell) == CellSubstance.AIR) {
            return EXTERIOR;
        }
        return NONE;
    }

    @Override
    protected Map<CompartmentId, int[]> volumeAndBoundary() {
        Map<CompartmentId, int[]> figures = new LinkedHashMap<>();
        for (Map.Entry<Long, Record> entry : records.entrySet()) {
            figures.put(
                    new CompartmentId(entry.getKey()),
                    new int[] {entry.getValue().volume, entry.getValue().boundary});
        }
        return figures;
    }

    @Override
    protected CompartmentLookup buildLookup() {
        Map<RegionKey, long[]> frozen = new HashMap<>();
        for (Map.Entry<RegionKey, long[]> entry : labels.entrySet()) {
            frozen.put(entry.getKey(), entry.getValue().clone());
        }
        return cell -> {
            long[] region = frozen.get(RegionKey.of(cell));
            if (region == null) {
                return Optional.empty();
            }
            long id = region[RegionKey.indexOf(cell)];
            return id > 0L ? Optional.of(new CompartmentId(id)) : Optional.empty();
        };
    }

    @Override
    protected void forEachMember(BiConsumer<CompartmentId, BlockCell> consumer) {
        for (Map.Entry<RegionKey, long[]> entry : labels.entrySet()) {
            long[] region = entry.getValue();
            for (int index = 0; index < RegionKey.CELLS; index++) {
                if (region[index] > 0L) {
                    consumer.accept(
                            new CompartmentId(region[index]), entry.getKey().cellAt(index));
                }
            }
        }
    }

    /**
     * Retained derived-state bytes, counted from the live structures: eight bytes per cell of
     * every labelled region plus a fixed allowance per compartment record. An estimate for
     * evidence, not an exact heap measurement.
     */
    long retainedStructureBytes() {
        long bytes = 0L;
        for (long[] array : labels.values()) {
            bytes += (long) array.length * Long.BYTES;
        }
        for (Record record : records.values()) {
            bytes += 64L + (long) record.regions.size() * 16L;
        }
        return bytes;
    }

    private long labelAt(BlockCell cell) {
        long[] region = labels.get(RegionKey.of(cell));
        return region == null ? 0L : region[RegionKey.indexOf(cell)];
    }

    private void setLabel(BlockCell cell, long id) {
        RegionKey region = RegionKey.of(cell);
        long[] array = labels.get(region);
        if (array == null) {
            if (id == 0L) {
                return;
            }
            array = new long[RegionKey.CELLS];
            labels.put(region, array);
        }
        array[RegionKey.indexOf(cell)] = id;
    }

    private int rebuildRegion(RegionKey region) {
        int used = 0;
        RegionState state = grid.region(region);
        for (int index = 0; index < RegionKey.CELLS; index++) {
            used++;
            if (state.substanceAt(index) != CellSubstance.AIR) {
                continue;
            }
            BlockCell cell = region.cellAt(index);
            if (labelAt(cell) == 0L) {
                used += resolvePatch(cell, null);
            }
        }
        return used;
    }

    private int rebuildBorders() {
        int used = 0;
        RegionBounds bounds = grid.bounds().orElseThrow();
        for (RegionKey region : List.copyOf(grid.regions().keySet())) {
            for (int[] face : FACES) {
                RegionKey next = region.offset(face[0], face[1], face[2]);
                if (grid.stored(next) || !bounds.contains(next)) {
                    continue;
                }
                for (int index = 0; index < RegionKey.CELLS; index++) {
                    used++;
                    BlockCell cell = next.cellAt(index);
                    if (labelAt(cell) == 0L) {
                        used += resolvePatch(cell, null);
                    }
                }
            }
        }
        return used;
    }

    /** One membership repair around one edited cell; atomic, cost bounded by what it touches. */
    private int reconcile(BlockCell cell) {
        int used = 1;
        if (grid.substanceAt(cell) == CellSubstance.AIR) {
            used += reconcileAir(cell, touchedIds);
        } else {
            used += reconcileSealed(cell, touchedIds);
        }
        return used;
    }

    private int reconcileAir(BlockCell cell, LinkedHashSet<Long> touched) {
        if (labelAt(cell) != 0L) {
            return 0;
        }
        return resolvePatch(cell, touched);
    }

    private int reconcileSealed(BlockCell cell, LinkedHashSet<Long> touched) {
        int used = 0;
        long previous = labelAt(cell);
        setLabel(cell, 0L);
        if (previous > 0L) {
            used += splitAfterRemoval(cell, previous, touched);
        }
        // Sealing exterior air can enclose new pockets beside the placed cell.
        for (int[] face : FACES) {
            BlockCell next = cell.offset(face[0], face[1], face[2]);
            used++;
            if (grid.substanceAt(next) == CellSubstance.AIR && labelAt(next) == 0L) {
                used += resolvePatch(next, touched);
            }
        }
        return used;
    }

    private int splitAfterRemoval(BlockCell cell, long id, LinkedHashSet<Long> touched) {
        int used = 0;
        Record record = records.get(id);
        record.volume--;
        List<List<BlockCell>> parts = new ArrayList<>();
        HashMap<BlockCell, Integer> claimed = new HashMap<>();
        for (int[] face : FACES) {
            BlockCell seed = cell.offset(face[0], face[1], face[2]);
            used++;
            if (labelAt(seed) != id || claimed.containsKey(seed)) {
                continue;
            }
            List<BlockCell> part = new ArrayList<>();
            ArrayDeque<BlockCell> walk = new ArrayDeque<>();
            walk.add(seed);
            claimed.put(seed, parts.size());
            while (!walk.isEmpty()) {
                BlockCell current = walk.poll();
                used++;
                part.add(current);
                for (int[] step : FACES) {
                    BlockCell next = current.offset(step[0], step[1], step[2]);
                    if (labelAt(next) == id && !claimed.containsKey(next)) {
                        claimed.put(next, parts.size());
                        walk.add(next);
                    }
                }
            }
            parts.add(part);
        }
        if (parts.isEmpty()) {
            records.remove(id);
            return used;
        }
        List<ContinuityPolicy.Group> groups = new ArrayList<>();
        for (List<BlockCell> part : parts) {
            groups.add(new ContinuityPolicy.Group(anchorOf(part), Map.of(id, (long) part.size())));
        }
        long[] identities = ContinuityPolicy.assign(groups, () -> nextId++);
        for (int index = 0; index < parts.size(); index++) {
            long assigned = identities[index];
            touched.add(assigned);
            if (assigned == id) {
                continue;
            }
            Record minted = new Record();
            minted.anchor = groups.get(index).anchor();
            records.put(assigned, minted);
            for (BlockCell member : parts.get(index)) {
                setLabel(member, assigned);
                minted.regions.add(RegionKey.of(member));
            }
        }
        touched.add(id);
        return used;
    }

    /**
     * Complete-flood the unlabelled air patch holding {@code seed}, collecting the labelled
     * compartments on its border. A patch whose walk leaves the stored-region box is exterior
     * and dissolves every compartment it touches; an enclosed patch merges into the largest
     * bordering compartment, or mints a fresh one when it borders nothing.
     *
     * <p>Border collection is what makes multi-write batches safe: air pending its own repair
     * looks exactly like this patch and is simply walked, never mistaken for vacuum.
     */
    private int resolvePatch(BlockCell seed, LinkedHashSet<Long> touched) {
        if (exteriorMemo.contains(seed) || labelAt(seed) != 0L) {
            return 1;
        }
        RegionBounds bounds = grid.bounds().orElseThrow();
        int used = 0;
        List<BlockCell> claims = new ArrayList<>();
        LinkedHashSet<Long> border = new LinkedHashSet<>();
        LinkedHashSet<BlockCell> seen = new LinkedHashSet<>();
        ArrayDeque<BlockCell> walk = new ArrayDeque<>();
        walk.add(seed);
        seen.add(seed);
        boolean exterior = false;
        while (!walk.isEmpty()) {
            BlockCell current = walk.poll();
            used++;
            claims.add(current);
            for (int[] step : FACES) {
                BlockCell next = current.offset(step[0], step[1], step[2]);
                if (!bounds.contains(RegionKey.of(next)) || exteriorMemo.contains(next)) {
                    exterior = true;
                    continue;
                }
                if (seen.contains(next)) {
                    continue;
                }
                if (grid.substanceAt(next) != CellSubstance.AIR) {
                    continue;
                }
                long label = labelAt(next);
                if (label > 0L) {
                    border.add(label);
                    continue;
                }
                seen.add(next);
                walk.add(next);
            }
        }
        if (exterior) {
            exteriorMemo.addAll(claims);
            for (long id : border) {
                used += dissolve(id);
            }
            return used;
        }
        long keeper;
        if (border.isEmpty()) {
            keeper = nextId++;
            Record minted = new Record();
            minted.anchor = anchorOf(claims);
            records.put(keeper, minted);
        } else {
            keeper = largest(border);
            for (long id : border) {
                if (id != keeper) {
                    used += relabel(id, keeper);
                }
            }
        }
        Record record = records.get(keeper);
        for (BlockCell member : claims) {
            setLabel(member, keeper);
            record.regions.add(RegionKey.of(member));
        }
        used += claims.size();
        if (touched == null) {
            used += refreshAggregates(keeper, record);
        } else {
            touched.add(keeper);
        }
        return used;
    }

    private int dissolve(long id) {
        Record record = records.remove(id);
        int used = 0;
        for (RegionKey region : record.regions) {
            long[] array = labels.get(region);
            if (array == null) {
                continue;
            }
            boolean any = false;
            for (int index = 0; index < RegionKey.CELLS; index++) {
                used++;
                if (array[index] == id) {
                    array[index] = 0L;
                } else if (array[index] != 0L) {
                    any = true;
                }
            }
            if (!any) {
                labels.remove(region);
            }
        }
        return used;
    }

    private int relabel(long from, long to) {
        Record source = records.remove(from);
        Record target = records.get(to);
        int used = 0;
        for (RegionKey region : source.regions) {
            long[] array = labels.get(region);
            if (array == null) {
                continue;
            }
            for (int index = 0; index < RegionKey.CELLS; index++) {
                used++;
                if (array[index] == from) {
                    array[index] = to;
                }
            }
            target.regions.add(region);
        }
        return used;
    }

    /** Recount one compartment's volume, boundary, and anchor from its labelled cells. */
    private int refreshAggregates(long id, Record record) {
        int used = 0;
        int volume = 0;
        int boundary = 0;
        BlockCell anchor = null;
        LinkedHashSet<RegionKey> live = new LinkedHashSet<>();
        for (RegionKey region : record.regions) {
            long[] array = labels.get(region);
            if (array == null) {
                continue;
            }
            for (int index = 0; index < RegionKey.CELLS; index++) {
                used++;
                if (array[index] != id) {
                    continue;
                }
                BlockCell cell = region.cellAt(index);
                volume++;
                live.add(region);
                if (anchor == null || CompartmentChecksum.CELL_ORDER.compare(cell, anchor) < 0) {
                    anchor = cell;
                }
                for (int[] face : FACES) {
                    if (labelAt(cell.offset(face[0], face[1], face[2])) != id) {
                        boundary++;
                    }
                }
            }
        }
        if (volume == 0) {
            records.remove(id);
            return used;
        }
        record.volume = volume;
        record.boundary = boundary;
        record.anchor = anchor;
        record.regions.retainAll(live);
        return used;
    }

    private long largest(LinkedHashSet<Long> candidates) {
        long keeper = 0L;
        int keeperVolume = -1;
        for (long id : candidates) {
            int volume = records.get(id).volume;
            if (volume > keeperVolume || (volume == keeperVolume && id < keeper)) {
                keeper = id;
                keeperVolume = volume;
            }
        }
        return keeper;
    }

    private static BlockCell anchorOf(List<BlockCell> cells) {
        BlockCell anchor = cells.get(0);
        for (BlockCell cell : cells) {
            if (CompartmentChecksum.CELL_ORDER.compare(cell, anchor) < 0) {
                anchor = cell;
            }
        }
        return anchor;
    }
}
