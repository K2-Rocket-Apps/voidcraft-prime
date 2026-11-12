package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.transporter.ProjectorBinding;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Which holographic projector table draws which transporter console's hologram (plan section 5.7), bound once a tick a
 * ship by {@link ProjectorBinding} from her station registry's transporter consoles and her tables. A table's three
 * cells above must be air, read through the Ship API; a cell that cannot be read counts as blocked.
 */
public final class ProjectorTables {

    private final TransporterSystem system;
    private final StationRegistry stations;
    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final LongSupplier tick;
    private final Map<ShipKey, Map<BlockCell, ComponentRecord>> bound = new HashMap<>();
    private long boundAt = Long.MIN_VALUE;

    /**
     * @param system the transporter system, which holds the tables
     * @param stations the station registry, which holds the consoles
     * @param directory the live ships
     * @param blocks their blocks
     * @param tick the server tick now
     */
    public ProjectorTables(TransporterSystem system, StationRegistry stations, ShipDirectory directory,
            ShipBlockPort blocks, LongSupplier tick) {
        this.system = Objects.requireNonNull(system, "system");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.tick = Objects.requireNonNull(tick, "tick");
    }

    /**
     * @param ship a ship
     * @param console one of her transporter consoles
     * @return the table bound to it, if any
     */
    public Optional<ComponentRecord> tableOf(ShipKey ship, BlockCell console) {
        return Optional.ofNullable(of(ship).get(console));
    }

    /**
     * @param ship a ship
     * @param table one of her tables
     * @return whether a console is bound to it, so it asks for its watts
     */
    public boolean wanted(ShipKey ship, ComponentKey table) {
        return of(ship).values().stream().anyMatch(record -> record.key().equals(table));
    }

    /**
     * @param ship a ship
     * @param table one of her tables
     * @return the console it is bound to, if any, for the inspector
     */
    public Optional<BlockCell> consoleOf(ShipKey ship, ComponentKey table) {
        return of(ship).entrySet().stream().filter(entry -> entry.getValue().key().equals(table))
                .map(Map.Entry::getKey).findFirst();
    }

    private Map<BlockCell, ComponentRecord> of(ShipKey ship) {
        long now = tick.getAsLong();
        if (now != boundAt) {
            bound.clear();
            boundAt = now;
        }
        return bound.computeIfAbsent(ship, this::bind);
    }

    private Map<BlockCell, ComponentRecord> bind(ShipKey ship) {
        List<ComponentRecord> tables = system.projectorsOf(ship);
        if (tables.isEmpty()) {
            return Map.of();
        }
        List<BlockCell> consoles = stations.stationsOf(ship, StationRoles.TRANSPORTER).stream()
                .map(StationDescriptor::cell).toList();
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (consoles.isEmpty() || !handle.isAvailable()) {
            return Map.of();
        }
        return ProjectorBinding.bind(consoles, tables, cell -> {
            var sample = blocks.sample(handle.orElseThrow(), cell);
            return sample.isAvailable() && sample.orElseThrow().type().equals(BlockTypeId.AIR);
        });
    }
}
