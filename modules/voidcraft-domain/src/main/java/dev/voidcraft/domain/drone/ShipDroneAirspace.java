package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Flight geometry independent of exterior exposure. Sections identify air cheaply; actual shapes are read only
 * in demanded 8-cell boxes. Edits invalidate neighbouring collision data, not every route on the carrier.
 * Reads, cache cells and shape parts are bounded server-wide. Refused residency or budgets return UNKNOWN.
 */
public final class ShipDroneAirspace implements DroneAirspace, ShipStructureListener, DamageCommitObserver {
    public static final int SHIP_READS_PER_TICK = 1_024;
    public static final int SERVER_READS_PER_TICK = 4_096;
    public static final int SECTION_COST = 64;
    public static final int MAX_BOXES = 512;
    public static final int MAX_SECTIONS = 256;
    public static final int MAX_SHAPE_PARTS = 65_536;
    private static final int MAX_PARTS_PER_CELL = 64;
    private static final Box UNKNOWN = new Box() {
        @Override
        public long revision() {
            return -1;
        }

        @Override
        public boolean complete() {
            return false;
        }

        @Override
        public Passage passage(BlockCell cell) {
            return Passage.UNKNOWN;
        }
    };

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final DroneWorldObstacles world;
    private final Map<ShipKey, ShipHandle> handles = new HashMap<>();
    private final Map<ShipKey, Extent> extents = new HashMap<>();
    private final Map<ShipKey, Long> revisions = new HashMap<>();
    private final LinkedHashMap<SectionKey, Section> sections = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<BoxKey, Cells> boxes = new LinkedHashMap<>(16, .75f, true);
    private final Map<ShipKey, Integer> used = new HashMap<>();
    private long tick = Long.MIN_VALUE;
    private long generation;
    private int serverUsed;
    private int shapeParts;

    public ShipDroneAirspace(ShipDirectory directory, ShipBlockPort blocks, DroneWorldObstacles world) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.world = Objects.requireNonNull(world, "world");
    }

    @Override
    public Optional<BlockRegion> bounds(ShipKey ship, TickStamp now) {
        reset(now);
        ShipHandle handle = handle(ship);
        if (handle == null) {
            return Optional.empty();
        }
        Extent known = extents.get(ship);
        if (known == null || known.region.isEmpty() && known.tick != now.tick()) {
            if (!spend(ship, 1)) {
                return Optional.empty();
            }
            known = new Extent(now.tick(), blocks.extentOf(handle).value());
            extents.put(ship, known);
        }
        return known.region;
    }

    /** Edit, epoch and residency events only; populating or evicting a cache is not a structural change. */
    @Override
    public long revision(ShipKey ship, TickStamp now) {
        reset(now);
        return handle(ship) == null ? -1 : revisions.getOrDefault(ship, 0L);
    }

    @Override
    public Box read(ShipKey ship, BlockRegion box, TickStamp now) {
        reset(now);
        if (box.max().x() - box.min().x() >= BOX_EDGE || box.max().y() - box.min().y() >= BOX_EDGE
                || box.max().z() - box.min().z() >= BOX_EDGE) {
            throw new IllegalArgumentException("drone geometry query exceeds one navigation box");
        }
        Optional<BlockRegion> extent = bounds(ship, now);
        ShipHandle handle = handles.get(ship);
        if (handle == null || extent.isEmpty()) {
            return UNKNOWN;
        }
        // Even cached shapes require current residency. A cached section is not permission to fly through
        // an unloaded shipyard. Section reads themselves occur only on first demand or local invalidation.
        Map<BlockCell, BlockSection> resident = new HashMap<>();
        for (int sx = Math.floorDiv(box.min().x(), 16); sx <= Math.floorDiv(box.max().x(), 16); sx++) {
            for (int sy = Math.floorDiv(box.min().y(), 16); sy <= Math.floorDiv(box.max().y(), 16); sy++) {
                for (int sz = Math.floorDiv(box.min().z(), 16); sz <= Math.floorDiv(box.max().z(), 16); sz++) {
                    BlockCell origin = new BlockCell(sx * 16, sy * 16, sz * 16);
                    BlockRegion region = BlockRegion.between(origin, origin.offset(15, 15, 15));
                    if (!overlap(region, extent.get())) {
                        continue;
                    }
                    BlockSection section = section(handle, origin, now);
                    if (section == null) {
                        trim();
                        return UNKNOWN;
                    }
                    resident.put(origin, section);
                }
            }
        }
        BoxKey key = new BoxKey(handle, box);
        Cells cells = boxes.computeIfAbsent(key, ignored -> new Cells(box));
        boolean changed = false;
        for (int i = 0; cells.unread > 0 && i < cells.values.size(); i++) {
            if (cells.values.get(i) != null) {
                continue;
            }
            BlockCell cell = cellAt(box, i);
            List<BlockCollisionBox> shape;
            if (!extent.get().contains(cell)) {
                shape = List.of();
            } else {
                BlockSection section = resident.get(BlockSection.sectionMinOf(cell));
                if (section == null) {
                    continue;
                }
                if (section.entry(Math.floorMod(cell.x(), 16), Math.floorMod(cell.y(), 16),
                        Math.floorMod(cell.z(), 16)).isAir()) {
                    shape = List.of();
                } else {
                    if (!spend(ship, 1)) {
                        break;
                    }
                    var answer = blocks.collisionShape(handle, cell);
                    if (!answer.isAvailable() || answer.orElseThrow().size() > MAX_PARTS_PER_CELL) {
                        continue;
                    }
                    shape = List.copyOf(answer.orElseThrow());
                }
            }
            cells.values.set(i, shape);
            cells.unread--;
            cells.parts += shape.size();
            shapeParts += shape.size();
            changed = true;
        }
        if (changed) {
            cells.snapshot = null;
        }
        if (cells.snapshot == null) {
            cells.snapshot = new Snapshot(box, signature(handle, box, cells.values), cells.unread == 0,
                    Collections.unmodifiableList(new ArrayList<>(cells.values)));
        }
        trim();
        return cells.snapshot;
    }

    private BlockSection section(ShipHandle handle, BlockCell origin, TickStamp now) {
        SectionKey key = new SectionKey(handle, origin);
        Section section = sections.computeIfAbsent(key, ignored -> new Section());
        if (section.checked != now.tick()) {
            if (!spend(handle.ship(), 1)) {
                return null;
            }
            section.checked = now.tick();
            section.resident = blocks.sample(handle, origin).isAvailable();
            if (!section.resident) {
                section.data = null;
                extents.remove(handle.ship());
                invalidateBoxes(handle, BlockRegion.between(origin, origin.offset(15, 15, 15)));
            }
        }
        if (!section.resident) {
            return null;
        }
        if (section.data == null) {
            if (!spend(handle.ship(), SECTION_COST)) {
                return null;
            }
            section.data = blocks.readSection(handle, origin.x() / 16, origin.y() / 16, origin.z() / 16)
                    .value().orElse(null);
        }
        return section.data;
    }

    @Override
    public Passage externalClearance(ShipKey ship, ModelPoint from, ModelPoint to,
            DroneAirframeBounds body, TickStamp now) {
        return world.clearance(ship, from, to, body, now);
    }

    @Override
    public PoseStep stabilizePose(ShipKey ship, ModelPoint pose, DroneAirframeBounds body, TickStamp now) {
        return world.stabilizePose(ship, pose, body, now);
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        invalidate(change.ship(), change.region());
    }

    /** Projected door state can change collision without authoring new structure or changing block type. */
    public void collisionChanged(ShipHandle ship, BlockCell cell) {
        invalidate(ship, BlockRegion.of(cell));
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp now) {
        plan.dirtyRegion().ifPresent(region -> invalidate(plan.ship(), region));
    }

    private void invalidate(ShipHandle ship, BlockRegion changed) {
        if (!ship.equals(handles.get(ship.ship()))) {
            return; // Unobserved or retired incarnations have no navigation cache to invalidate.
        }
        // Neighbour-dependent shapes (doors, panes, fences) may change beside the authored cell.
        BlockRegion region = BlockRegion.between(changed.min().offset(-1, -1, -1),
                changed.max().offset(1, 1, 1));
        extents.remove(ship.ship());
        sections.keySet().removeIf(key -> key.ship.equals(ship) && overlap(region,
                BlockRegion.between(key.origin, key.origin.offset(15, 15, 15))));
        invalidateBoxes(ship, region);
    }

    private void invalidateBoxes(ShipHandle ship, BlockRegion region) {
        revisions.put(ship.ship(), ++generation);
        Iterator<Map.Entry<BoxKey, Cells>> iterator = boxes.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().ship.equals(ship) && overlap(region, entry.getKey().box)) {
                shapeParts -= entry.getValue().parts;
                iterator.remove();
            }
        }
    }

    @Override
    public void forget(ShipKey ship) {
        world.forget(ship);
        handles.remove(ship);
        extents.remove(ship);
        revisions.remove(ship);
        sections.keySet().removeIf(key -> key.ship.ship().equals(ship));
        Iterator<Map.Entry<BoxKey, Cells>> iterator = boxes.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().ship.ship().equals(ship)) {
                shapeParts -= entry.getValue().parts;
                iterator.remove();
            }
        }
    }

    private ShipHandle handle(ShipKey ship) {
        ShipHandle current = directory.resolve(ship).value().orElse(null);
        if (!Objects.equals(current, handles.get(ship))) {
            forget(ship);
            if (current != null) {
                handles.put(ship, current);
                revisions.put(ship, ++generation);
            }
        }
        return current;
    }

    private void reset(TickStamp now) {
        if (tick != now.tick()) {
            tick = now.tick();
            serverUsed = 0;
            used.clear();
        }
    }

    private boolean spend(ShipKey ship, int cost) {
        int local = used.getOrDefault(ship, 0);
        if (local + cost > SHIP_READS_PER_TICK || serverUsed + cost > SERVER_READS_PER_TICK) {
            return false;
        }
        used.put(ship, local + cost);
        serverUsed += cost;
        return true;
    }

    public int used(ShipKey ship) {
        return used.getOrDefault(ship, 0);
    }

    public int serverUsed() {
        return serverUsed;
    }

    private void trim() {
        while (boxes.size() > MAX_BOXES || shapeParts > MAX_SHAPE_PARTS) {
            Iterator<Cells> oldest = boxes.values().iterator();
            shapeParts -= oldest.next().parts;
            oldest.remove();
        }
        while (sections.size() > MAX_SECTIONS) {
            Iterator<SectionKey> oldest = sections.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    private static boolean overlap(BlockRegion a, BlockRegion b) {
        return a.min().x() <= b.max().x() && a.max().x() >= b.min().x()
                && a.min().y() <= b.max().y() && a.max().y() >= b.min().y()
                && a.min().z() <= b.max().z() && a.max().z() >= b.min().z();
    }

    private static BlockCell cellAt(BlockRegion box, int index) {
        int ny = box.max().y() - box.min().y() + 1, nz = box.max().z() - box.min().z() + 1;
        return box.min().offset(index / (ny * nz), index / nz % ny, index % nz);
    }

    /**
     * A cache eviction is not a geometry change. A deterministic content identity lets long resumable searches
     * outlive the bounded map cache; the live generation above still invalidates same-tick movement reads.
     */
    private static long signature(ShipHandle ship, BlockRegion box, List<List<BlockCollisionBox>> cells) {
        long hash = mix(0xcbf29ce484222325L, ship.epoch().value());
        hash = mix(hash, box.min().x());
        hash = mix(hash, box.min().y());
        hash = mix(hash, box.min().z());
        hash = mix(hash, box.max().x());
        hash = mix(hash, box.max().y());
        hash = mix(hash, box.max().z());
        for (List<BlockCollisionBox> shapes : cells) {
            hash = mix(hash, shapes == null ? -1 : shapes.size());
            if (shapes != null) {
                for (BlockCollisionBox shape : shapes) {
                    hash = mix(hash, Double.doubleToLongBits(shape.minX()));
                    hash = mix(hash, Double.doubleToLongBits(shape.minY()));
                    hash = mix(hash, Double.doubleToLongBits(shape.minZ()));
                    hash = mix(hash, Double.doubleToLongBits(shape.maxX()));
                    hash = mix(hash, Double.doubleToLongBits(shape.maxY()));
                    hash = mix(hash, Double.doubleToLongBits(shape.maxZ()));
                }
            }
        }
        return hash & Long.MAX_VALUE;
    }

    private static long mix(long hash, long word) {
        // Mix all eight bytes: block coordinates and IEEE754 doubles often differ only in high bits.
        for (int i = 0; i < Long.BYTES; i++) {
            hash = (hash ^ (word & 255)) * 0x100000001b3L;
            word >>>= 8;
        }
        return hash;
    }

    private record SectionKey(ShipHandle ship, BlockCell origin) {
    }

    private record BoxKey(ShipHandle ship, BlockRegion box) {
    }

    private record Extent(long tick, Optional<BlockRegion> region) {
    }

    private static final class Section {
        private long checked = Long.MIN_VALUE;
        private boolean resident;
        private BlockSection data;
    }

    private static final class Cells {
        private final List<List<BlockCollisionBox>> values;
        private int parts;
        private int unread;
        private Box snapshot;

        Cells(BlockRegion box) {
            values = new ArrayList<>(Collections.nCopies((int) box.cellCount(), null));
            unread = values.size();
        }
    }

    private record Snapshot(BlockRegion box, long revision, boolean complete,
            List<List<BlockCollisionBox>> shapes) implements Box {
        private int index(BlockCell cell) {
            if (!box.contains(cell)) {
                throw new IllegalArgumentException("cell outside drone geometry snapshot");
            }
            return ((cell.x() - box.min().x()) * (box.max().y() - box.min().y() + 1)
                    + cell.y() - box.min().y()) * (box.max().z() - box.min().z() + 1) + cell.z() - box.min().z();
        }

        @Override
        public Passage passage(BlockCell cell) {
            List<BlockCollisionBox> shape = shapes.get(index(cell));
            return shape == null ? Passage.UNKNOWN : shape.isEmpty() ? Passage.OPEN : Passage.BLOCKED;
        }

        @Override
        public List<BlockCollisionBox> collisionShape(BlockCell cell) {
            List<BlockCollisionBox> shape = shapes.get(index(cell));
            if (shape == null) {
                throw new IllegalStateException("unread collision shape");
            }
            return shape;
        }
    }
}
