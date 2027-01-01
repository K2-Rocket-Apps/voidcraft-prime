package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.WorldAabb;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** One immutable read of every ship in a region. Indices are built before the reference is published. */
public final class EngineView {

    private final RegionId region;
    private final long serverTick;
    private final long step;
    private final long version;
    private final Map<ShipId, HullState> hulls;
    private final List<Located> located;
    private final List<ShipEvent> events;
    private final Map<Long, List<HullState>> groups;

    private record Located(HullState hull, WorldAabb bounds) {
        boolean touches(WorldAabb box) {
            return bounds.min().x() <= box.max().x() && bounds.max().x() >= box.min().x()
                    && bounds.min().y() <= box.max().y() && bounds.max().y() >= box.min().y()
                    && bounds.min().z() <= box.max().z() && bounds.max().z() >= box.min().z();
        }
    }

    public EngineView(RegionId region, long serverTick, long step, long version, Map<ShipId, HullState> hulls) {
        this(region, serverTick, step, version, hulls, List.of());
    }

    public EngineView(RegionId region, long serverTick, long step, long version, Map<ShipId, HullState> hulls,
            List<ShipEvent> events) {
        this.region = Objects.requireNonNull(region);
        if (serverTick < 0 || step < 0 || version < 0) {
            throw new IllegalArgumentException("negative region clock");
        }
        this.serverTick = serverTick;
        this.step = step;
        this.version = version;
        this.hulls = Map.copyOf(hulls);
        this.events = List.copyOf(events);
        long previous = 0;
        for (ShipEvent event : this.events) {
            if (event.step() < previous || event.step() > step) {
                throw new IllegalArgumentException("out of order ship event");
            }
            previous = event.step();
        }
        var numbers = new HashSet<Long>();
        var ordered = new ArrayList<Located>(this.hulls.size());
        Map<Long, List<HullState>> linked = new HashMap<>();
        new TreeMap<>(this.hulls).forEach((ship, state) -> {
            if (!ship.equals(state.view().ship()) || !region.equals(state.poses().get(0).region())
                    || !numbers.add(state.view().number())) {
                throw new IllegalArgumentException("inconsistent ship identity in region");
            }
            ordered.add(new Located(state, state.bounds()));
            if (state.group() != 0) {
                linked.computeIfAbsent(state.group(), unused -> new ArrayList<>()).add(state);
            }
        });
        located = List.copyOf(ordered);
        linked.replaceAll((group, ships) -> List.copyOf(ships));
        groups = Map.copyOf(linked);
    }

    public RegionId region() {
        return region;
    }

    public long serverTick() {
        return serverTick;
    }

    public long step() {
        return step;
    }

    public long version() {
        return version;
    }

    /** In application order. A ship removed during this tick still has an event. */
    public List<ShipEvent> events() {
        return events;
    }

    public Map<ShipId, HullState> hulls() {
        return hulls;
    }

    /** Current broad-phase candidates, including hulls touching the boundary, in ship ID order. */
    public List<HullState> near(WorldAabb box) {
        if (!region.world().equals(box.dimension())) {
            return List.of();
        }
        return located.stream().filter(entry -> entry.touches(box)).map(Located::hull).toList();
    }

    /** An unlinked ship is alone. An unknown ship has no group in this region. */
    public List<HullState> groupOf(ShipId ship) {
        HullState state = hulls.get(ship);
        if (state == null) {
            return List.of();
        }
        return state.group() == 0 ? List.of(state) : groups.get(state.group());
    }
}
