package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentLiveIndex;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.targeting.HullArea;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Priority and position only. Every value disclosed about a component comes from its current registry record.
 * A weapon cycling or a generator taking damage leaves the index untouched.
 */
final class SubsystemSurveyIndex implements ComponentLiveIndex {

    private record Entry(int priority, int tactical, ComponentKey key, BlockCell cell) {
    }

    private static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::priority)
            .thenComparingLong(entry -> entry.key().value());

    private static final class Buckets {
        private final SurveyRegion.Partition partition;
        private final Map<HullArea, NavigableSet<Entry>> groups = new EnumMap<>(HullArea.class);

        private Buckets(SurveyRegion.Partition partition, NavigableSet<Entry> entries) {
            this.partition = partition;
            for (HullArea area : HullArea.values()) {
                groups.put(area, new TreeSet<>(ORDER));
            }
            entries.forEach(entry -> group(entry).add(entry));
        }

        private NavigableSet<Entry> group(Entry entry) {
            return groups.get(partition.containing(entry.cell()));
        }
    }

    private final Map<ShipKey, NavigableSet<Entry>> ships = new HashMap<>();
    // Only the suffix after the sixteen-entry report changes. A long row of thrusters
    // must not displace the last breaker, defence mount and sensor head on Tactical.
    private static final Comparator<Entry> PANEL = Comparator.comparingInt(Entry::tactical).thenComparing(ORDER);
    private final Map<ShipKey, NavigableSet<Entry>> hardware = new HashMap<>();
    private final Map<ShipKey, Buckets> regions = new HashMap<>();
    private final Map<ShipKey, Long> generation = new HashMap<>();
    private final Map<ShipKey, Integer> cursor = new HashMap<>();
    private long serial;
    private final ComponentRegistry registry;

    private void invalidate(ShipKey ship) {
        cursor.remove(ship);
        generation.put(ship, ++serial);
    }
    private final SubsystemCatalog catalog;

    SubsystemSurveyIndex(ComponentRegistry registry, SubsystemCatalog catalog) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        registry.addLiveIndex(this);
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        if (event instanceof ComponentEvent.Registered created) {
            loaded(created.record());
        } else if (event instanceof ComponentEvent.Removed removed) {
            remove(removed.record());
        } else if (event instanceof ComponentEvent.OwnershipTransferred moved) {
            remove(moved.before());
            loaded(moved.after());
        } else if (event instanceof ComponentEvent.Updated changed
                && !changed.before().placement().cell().equals(changed.after().placement().cell())) {
            remove(changed.before());
            loaded(changed.after());
        }
    }

    @Override
    public void loaded(ComponentRecord record) {
        invalidate(record.ship());
        Entry entry = entry(record);
        hardware.computeIfAbsent(record.ship(), ignored -> new TreeSet<>(PANEL)).add(entry);
        ships.computeIfAbsent(record.ship(), ignored -> new TreeSet<>(ORDER)).add(entry);
        Buckets buckets = regions.get(record.ship());
        if (buckets != null) {
            buckets.group(entry).add(entry);
        }
    }

    private void remove(ComponentRecord record) {
        NavigableSet<Entry> entries = ships.get(record.ship());
        invalidate(record.ship());
        Entry entry = entry(record);
        Buckets buckets = regions.get(record.ship());
        if (buckets != null) {
            buckets.group(entry).remove(entry);
        }
        var panel = hardware.get(record.ship());
        if (panel != null) {
            panel.remove(entry);
        }
        if (entries != null && entries.remove(entry) && entries.isEmpty()) {
            unloaded(record.ship());
        }
    }

    @Override
    public void unloaded(ShipKey ship) {
        ships.remove(ship);
        regions.remove(ship);
        hardware.remove(ship);
        generation.remove(ship);
        cursor.remove(ship);
    }

    @Override
    public void abandoned() {
        ships.clear();
        regions.clear();
        hardware.clear();
        generation.clear();
        cursor.clear();
    }

    List<ComponentRecord> window(ShipKey ship, int limit, Optional<SurveyRegion> region) {
        return window(ship, limit, region, false);
    }

    List<ComponentRecord> window(ShipKey ship, int limit, Optional<SurveyRegion> region, boolean tactical) {
        return window(ship, limit, region, tactical, 0);
    }

    // Every pass reads the same primary sixteen. Advance only through the indexed devices after them.
    // Never fetch a component record merely to skip it, or retain a cursor across a structural edit.
    ComponentTruthContributor.Scan panel(ShipKey ship, int limit, Optional<SurveyRegion> region) {
        if (region.isPresent() || limit != ComponentTruthContributor.DEFAULT_SCAN_LIMIT) {
            return new ComponentTruthContributor.Scan(window(ship, limit, region, true), region);
        }
        int offset = cursor.getOrDefault(ship, 0);
        int size = Math.min(limit, 16 + SurveyDetail.MAX_EXTRA - offset);
        var rows = window(ship, size, region, true, offset);
        if (rows.size() == limit && offset + limit - 16 < SurveyDetail.MAX_EXTRA) {
            cursor.put(ship, offset + limit - 16);
        } else {
            cursor.remove(ship);
        }
        return new ComponentTruthContributor.Scan(rows, region, offset, generation.getOrDefault(ship, 0L));
    }

    private List<ComponentRecord> window(ShipKey ship, int limit, Optional<SurveyRegion> region,
            boolean tactical, int skip) {
        NavigableSet<Entry> entries = ships.get(ship);
        if (entries == null) {
            return List.of();
        }
        if (region.isPresent()) {
            SurveyRegion selected = region.get();
            Buckets buckets = regions.get(ship);
            if (buckets == null || !buckets.partition.equals(selected.partition())) {
                // Repartition indexed cells on first use or a changed box, never on a moving frame.
                buckets = new Buckets(selected.partition(), entries);
                regions.put(ship, buckets);
            }
            entries = buckets.groups.get(selected.area());
        }
        List<ComponentRecord> result = new ArrayList<>(Math.min(entries.size(), limit));
        Entry last = null;
        for (Entry entry : entries) {
            result.add(registry.get(entry.key(), ship).orElseThrow());
            if (result.size() == limit) {
                return List.copyOf(result);
            }
            if (tactical && region.isEmpty() && result.size() == 16) {
                last = entry;
                break;
            }
        }
        if (last != null) {
            for (var entry : hardware.get(ship)) {
                // Wiring and unclassified fixtures are not independent combat systems.
                if (entry.tactical() > 8) {
                    break;
                }
                if (ORDER.compare(entry, last) <= 0 || skip-- > 0) {
                    continue;
                }
                result.add(registry.get(entry.key(), ship).orElseThrow());
                if (result.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(result);
    }

    private Entry entry(ComponentRecord record) {
        int rank = priority(catalog.classify(registry, record));
        int panel = record.typeId().equals(PowerTypes.BREAKER) ? 2
                : record.typeId().equals(ThrusterTypes.MAIN_ENGINE) ? 3
                : rank == 3 ? 8 : rank;
        return new Entry(rank, panel, record.key(), record.placement().cell());
    }

    private static int priority(SubsystemClass type) {
        return switch (type) {
            case WEAPON, LAUNCHER -> 0;
            case SHIELD_EMITTER -> 1;
            case POWER_PLANT, POWER_STORAGE -> 2;
            case PROPULSION -> 3;
            case SENSOR -> 4;
            case EWAR -> 5;
            case POINT_DEFENSE -> 6;
            case LIFE_SUPPORT -> 7;
            case DOOR -> 8;
            case OTHER -> 9;
            case POWER -> 10;
        };
    }
}
