package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.DeformationStage;
import dev.voidcraft.model.collision.MechanicalMaterialProfile.DeformationStages;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Issue #677 (D1): what each client is told about dented and crushed cells. The stage is derived from the one stored
 * integrity value ({@link DeformationStage}); nothing here is stored or persisted.
 *
 * <p>Each ship's integrity is walked in pages, a bounded number of cells a tick across every ship, and every visible
 * cell is announced as a crack overlay ({@link #DENTED_PROGRESS} or {@link #CRUSHED_PROGRESS}). A walk restarts every
 * {@link #REFRESH_TICKS}, inside the 400 ticks a client keeps an overlay it is not reminded of, so a late joiner sees
 * the current dents within one refresh and nothing is replayed. A cell shown in one walk and not in the next (repaired,
 * removed) is cleared. At most {@link #MAX_SHOWN_PER_SHIP} cells of one ship are shown at once.
 */
@CalledOn(ThreadRole.GAME)
public final class DentPresenter {
    /** Marks sent in one tick, across every ship (the thermal light pass's budget). */
    public static final int CELLS_PER_TICK = 32;
    public static final int MAX_SHOWN_PER_SHIP = 512;
    public static final int REFRESH_TICKS = 200;
    public static final int DENTED_PROGRESS = 3;
    public static final int CRUSHED_PROGRESS = 7;
    public static final int CLEAR = -1;

    /** One crack overlay to send: a ship's cell and its progress (0..9), or {@link #CLEAR}. */
    public record Mark(ShipKey ship, BlockCell cell, int progress) {
        public Mark {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
            if (progress != CLEAR && (progress < 0 || progress > 9)) {
                throw new IllegalArgumentException("crack progress outside 0..9");
            }
        }
    }

    /** What the presenter reads. */
    public interface Source {
        /** @return the ships that may hold damaged cells */
        Set<ShipKey> ships();

        /** @return at most {@code limit} of the ship's partial-integrity entries after {@code after}, in order */
        List<DamageIntegrityEntry> page(ShipKey ship, Optional<BlockCell> after, int limit);
    }

    private static final class Walk {
        Optional<BlockCell> after = Optional.empty();
        boolean active;
        long nextStart;
        Set<BlockCell> shown = new HashSet<>();
        Set<BlockCell> previous = new HashSet<>();
        final Deque<BlockCell> clearing = new ArrayDeque<>();
    }

    private final Source source;
    private final Function<BlockTypeId, DeformationStages> stages;
    private final Map<ShipKey, Walk> walks = new HashMap<>();
    private ShipKey lastServed;
    private long sent;
    private long capped;

    public DentPresenter(Source source, Function<BlockTypeId, DeformationStages> stages) {
        this.source = Objects.requireNonNull(source, "source");
        this.stages = Objects.requireNonNull(stages, "stages");
    }

    /**
     * One tick's marks, at most {@link #CELLS_PER_TICK}.
     *
     * @param now the server tick
     * @return the marks to send
     */
    public List<Mark> tick(long now) {
        Set<ShipKey> live = new TreeSet<>(java.util.Comparator.comparingLong(ShipKey::value));
        live.addAll(source.ships());
        walks.keySet().retainAll(live);
        List<Mark> marks = new ArrayList<>();
        // Round robin: start after the ship served last, so one heavily dented hull cannot starve the others.
        List<ShipKey> order = new ArrayList<>(live);
        int start = 0;
        if (lastServed != null) {
            while (start < order.size() && order.get(start).value() <= lastServed.value()) {
                start++;
            }
        }
        java.util.Collections.rotate(order, -start);
        for (ShipKey ship : order) {
            if (marks.size() >= CELLS_PER_TICK) {
                break;
            }
            lastServed = ship;
            Walk walk = walks.computeIfAbsent(ship, key -> new Walk());
            while (!walk.clearing.isEmpty() && marks.size() < CELLS_PER_TICK) {
                marks.add(new Mark(ship, walk.clearing.removeFirst(), CLEAR));
            }
            if (!walk.active && now >= walk.nextStart && walk.clearing.isEmpty()) {
                walk.active = true;
                walk.after = Optional.empty();
            }
            if (!walk.active || marks.size() >= CELLS_PER_TICK) {
                continue;
            }
            int room = CELLS_PER_TICK - marks.size();
            List<DamageIntegrityEntry> page = source.page(ship, walk.after, room);
            for (DamageIntegrityEntry entry : page) {
                walk.after = Optional.of(entry.cell());
                DeformationStage stage = DeformationStage.of(stages.apply(entry.type()), entry.maximum(),
                        entry.remaining());
                if (!stage.visible()) {
                    continue;
                }
                if (walk.shown.size() >= MAX_SHOWN_PER_SHIP) {
                    capped++;
                    continue;
                }
                walk.shown.add(entry.cell());
                marks.add(new Mark(ship, entry.cell(), stage == DeformationStage.CRUSHED ? CRUSHED_PROGRESS
                        : DENTED_PROGRESS));
            }
            if (page.size() < room) {
                // The walk is complete: whatever it showed last time and not this time is cleared.
                for (BlockCell cell : walk.previous) {
                    if (!walk.shown.contains(cell)) {
                        walk.clearing.add(cell);
                    }
                }
                walk.previous = walk.shown;
                walk.shown = new HashSet<>();
                walk.active = false;
                walk.nextStart = now + REFRESH_TICKS;
            }
        }
        sent += marks.size();
        return List.copyOf(marks);
    }

    /** @return marks sent since start, and visible cells left unshown at the per-ship cap */
    public String describe() {
        return "dents: sent=" + sent + " capped=" + capped + " ships=" + walks.size();
    }
}
