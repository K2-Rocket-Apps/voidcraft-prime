package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.transporter.BeaconRatings;
import dev.voidcraft.model.transporter.BeaconState;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * Every transport beacon (plan section 5.9, ADR-0152 Amendment 23, decision D-21) and its cell.
 *
 * <ul>
 *   <li>A beacon on a ship is her component ({@link TransporterTypes#BEACON}): she owns it, it charges from her power
 *       while below full, and a hit that degrades it shows DAMAGED. Its record follows the component; destroyed, it is
 *       gone.</li>
 *   <li>A beacon off a ship is a world record: it belongs to the ship its placer crewed when they placed it, or, placed
 *       by someone who crewed none, to the ships they crew when it is used (the owner's decision). Nothing charges it:
 *       it transmits about ten minutes, then goes OFFLINE until it is picked up, its cell kept on the item, and placed
 *       again.</li>
 * </ul>
 *
 * <p>A beacon is offered to its owner's consoles and any ship friendly to its owner. Game thread only.
 */
public final class TransportBeacons {

    /** The most world beacons the server keeps. */
    public static final int MAX_WORLD_BEACONS = 256;

    /**
     * One beacon as the rest of the transporter reads it.
     *
     * @param id its identity, the token a console sends back
     * @param ship the ship it stands on, empty for a world beacon
     * @param component its component on that ship, empty for a world beacon
     * @param dimension a world beacon's dimension; for a ship beacon, empty (the ship's frame says)
     * @param cell the block's cell: model space on a ship, world space off one
     * @param owner the ship it belongs to, empty for a world beacon whose placer crewed none
     * @param placer who placed a world beacon, empty for a ship beacon
     * @param milli its cell's energy, milli watt-ticks
     * @param damaged whether a hit has degraded it
     */
    public record Beacon(UUID id, Optional<ShipKey> ship, Optional<ComponentKey> component,
            Optional<DimensionKey> dimension, BlockCell cell, Optional<ShipKey> owner, Optional<UUID> placer,
            long milli, boolean damaged) {

        public Beacon {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(placer, "placer");
        }

        /** @return how it looks and whether it may be used */
        public BeaconState state() {
            if (milli <= 0) {
                return BeaconState.OFFLINE;
            }
            if (damaged) {
                return BeaconState.DAMAGED;
            }
            return BeaconRatings.permille(milli) < BeaconRatings.LOW_SHARE * 1000 ? BeaconState.LOW_CELL
                    : BeaconState.TRANSMITTING;
        }

        /** @return whether it stands on a ship */
        public boolean onShip() {
            return ship.isPresent();
        }
    }

    /**
     * A world beacon as saved: everything its record holds.
     *
     * @param id its identity
     * @param dimension its dimension
     * @param cell its world cell
     * @param owner its owner ship, if any
     * @param placer who placed it
     * @param milli its cell
     */
    public record SavedWorldBeacon(UUID id, DimensionKey dimension, BlockCell cell, Optional<ShipKey> owner,
            UUID placer, long milli) {

        public SavedWorldBeacon {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(placer, "placer");
        }
    }

    private record WorldKey(DimensionKey dimension, BlockCell cell) {
    }

    private final ComponentRegistry components;
    private final Map<WorldKey, SavedWorldBeacon> world = new LinkedHashMap<>();
    /** Ship beacons' cells by beacon id; a beacon first seen starts full, as one taken from the creative tab does. */
    private final Map<UUID, Long> shipCells = new LinkedHashMap<>();
    /** The cells beacons placed on ships brought with them, until discovery makes each a component. */
    private final Map<ShipKey, Map<BlockCell, Long>> placedOnShips = new LinkedHashMap<>();
    /** Which ship beacons each ship had at her last step, so one no longer standing is forgotten. */
    private final Map<ShipKey, java.util.Set<UUID>> beaconsOf = new LinkedHashMap<>();
    private long version;

    /** @param components the component registry ship beacons are read from */
    public TransportBeacons(ComponentRegistry components) {
        this.components = Objects.requireNonNull(components, "components");
    }

    /**
     * @param ship a ship
     * @param component one of her beacon components
     * @return its stable identity
     */
    public static UUID shipBeaconId(ShipKey ship, ComponentKey component) {
        return UUID.nameUUIDFromBytes(("voidcraft:beacon:" + ship.value() + ":" + component.value())
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Registers a beacon placed off a ship.
     *
     * @param dimension its dimension
     * @param cell its world cell
     * @param placer who placed it
     * @param owner the ship the placer crews now, if any
     * @param milli the cell the item carried
     * @return its identity, or empty when the server already keeps {@link #MAX_WORLD_BEACONS}
     */
    public Optional<UUID> placeWorld(DimensionKey dimension, BlockCell cell, UUID placer, Optional<ShipKey> owner,
            long milli) {
        WorldKey key = new WorldKey(Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(cell,
                "cell"));
        if (!world.containsKey(key) && world.size() >= MAX_WORLD_BEACONS) {
            return Optional.empty();
        }
        UUID id = UUID.randomUUID();
        world.put(key, new SavedWorldBeacon(id, dimension, cell, Objects.requireNonNull(owner, "owner"),
                Objects.requireNonNull(placer, "placer"), BeaconRatings.clamp(milli)));
        version++;
        return Optional.of(id);
    }

    /**
     * Unregisters a beacon off a ship: broken, picked up, or blown up.
     *
     * @param dimension its dimension
     * @param cell its world cell
     * @return what was left in its cell, for the item it drops; empty when no beacon was there
     */
    public OptionalLong removeWorld(DimensionKey dimension, BlockCell cell) {
        SavedWorldBeacon gone = world.remove(new WorldKey(dimension, cell));
        if (gone == null) {
            return OptionalLong.empty();
        }
        version++;
        return OptionalLong.of(gone.milli());
    }

    /**
     * One ship tick: her beacons' cells drain while they transmit and fill by what her power served them.
     *
     * @param ship the ship
     * @param servedWatts what her power served a beacon component in the last solve
     */
    public void stepShip(ShipKey ship, java.util.function.ToDoubleFunction<ComponentKey> servedWatts) {
        java.util.Set<UUID> standing = new java.util.HashSet<>();
        for (ComponentRecord record : components.byCapability(ship, TransporterTypes.BEACON_SIGNAL)) {
            UUID id = shipBeaconId(ship, record.key());
            standing.add(id);
            if (!shipCells.containsKey(id)) {
                // First seen: the cell its item carried, if it was placed this run; else full.
                Map<BlockCell, Long> placed = placedOnShips.get(ship);
                Long carried = placed == null ? null : placed.remove(record.placement().cell());
                shipCells.put(id, carried == null ? BeaconRatings.CELL_MILLI : carried);
            }
            long milli = shipCells.get(id);
            if (TransporterInstallations.inService(record) && milli > 0) {
                milli -= BeaconRatings.DRAIN_MILLI_PER_TICK;
            }
            milli += Math.round(Math.max(0.0, servedWatts.applyAsDouble(record.key())) * 1_000);
            shipCells.put(id, BeaconRatings.clamp(milli));
        }
        // A beacon of hers that no longer stands (broken, or blown off) is forgotten: its cell went with its item.
        java.util.Set<UUID> before = beaconsOf.getOrDefault(ship, java.util.Set.of());
        for (UUID gone : before) {
            if (!standing.contains(gone)) {
                shipCells.remove(gone);
            }
        }
        if (standing.isEmpty()) {
            beaconsOf.remove(ship);
        } else if (!standing.equals(before)) {
            beaconsOf.put(ship, standing);
        }
    }

    /**
     * A beacon block was placed on a ship: discovery will make it her component, which starts with the cell its item
     * carried.
     *
     * @param ship the ship
     * @param cell its cell, model space
     * @param milli the cell its item carried
     */
    public void placedOnShip(ShipKey ship, BlockCell cell, long milli) {
        Map<BlockCell, Long> placed = placedOnShips.computeIfAbsent(Objects.requireNonNull(ship, "ship"),
                key -> new LinkedHashMap<>());
        if (placed.size() < 64) {
            placed.put(Objects.requireNonNull(cell, "cell"), BeaconRatings.clamp(milli));
        }
    }

    /**
     * @param ship a ship
     * @param cell a cell of hers, model space
     * @return the cell of the beacon component standing there, for the item a broken beacon drops
     */
    public OptionalLong shipCellAt(ShipKey ship, BlockCell cell) {
        for (ComponentRecord record : components.byCapability(ship, TransporterTypes.BEACON_SIGNAL)) {
            if (record.placement().cell().equals(cell)) {
                return OptionalLong.of(shipCells.getOrDefault(shipBeaconId(ship, record.key()),
                        BeaconRatings.CELL_MILLI));
            }
        }
        return OptionalLong.empty();
    }

    /** One server tick: every world beacon's cell drains while it transmits. Nothing charges one. */
    public void tickWorld() {
        for (Map.Entry<WorldKey, SavedWorldBeacon> entry : world.entrySet()) {
            SavedWorldBeacon beacon = entry.getValue();
            if (beacon.milli() > 0) {
                entry.setValue(new SavedWorldBeacon(beacon.id(), beacon.dimension(), beacon.cell(), beacon.owner(),
                        beacon.placer(), Math.max(0, beacon.milli() - BeaconRatings.DRAIN_MILLI_PER_TICK)));
                if (beacon.milli() - BeaconRatings.DRAIN_MILLI_PER_TICK <= 0) {
                    version++;
                }
            }
        }
    }

    /**
     * @param ship a ship
     * @param component one of her components
     * @return whether it is a beacon whose cell is below full: it asks her power for {@link
     *     BeaconRatings#CHARGE_WATTS}
     */
    public boolean wantsCharge(ShipKey ship, ComponentKey component) {
        return shipCells.getOrDefault(shipBeaconId(ship, component), BeaconRatings.CELL_MILLI)
                < BeaconRatings.CELL_MILLI;
    }

    /**
     * @param ships the ships whose beacons to list
     * @return every beacon: those of the ships named, then the world's
     */
    public List<Beacon> all(java.util.Collection<ShipKey> ships) {
        List<Beacon> out = new ArrayList<>();
        Set<UUID> present = new HashSet<>();
        for (ShipKey ship : ships) {
            for (ComponentRecord record : components.byCapability(ship, TransporterTypes.BEACON_SIGNAL)) {
                UUID id = shipBeaconId(ship, record.key());
                present.add(id);
                boolean intact = TransporterInstallations.inService(record);
                long milli = intact ? shipCells.getOrDefault(id, BeaconRatings.CELL_MILLI) : 0;
                out.add(new Beacon(id, Optional.of(ship), Optional.of(record.key()), Optional.empty(),
                        record.placement().cell(), Optional.of(ship), Optional.empty(), milli,
                        record.operatingState() == ComponentOperatingState.DEGRADED));
            }
        }
        for (SavedWorldBeacon saved : world.values()) {
            out.add(new Beacon(saved.id(), Optional.empty(), Optional.empty(), Optional.of(saved.dimension()),
                    saved.cell(), saved.owner(), Optional.of(saved.placer()), saved.milli(), false));
        }
        return List.copyOf(out);
    }

    /**
     * Whether a beacon is offered to a ship's consoles: its owner's own and any ship friendly to the owner; a world
     * beacon whose placer crewed no ship, to the ships its placer crews.
     *
     * @param beacon the beacon
     * @param console the console's ship
     * @param affiliation who is friendly to whom
     * @param crew who crews which ship
     * @return whether it is offered
     */
    public static boolean offered(Beacon beacon, ShipKey console, TransportAffiliation affiliation,
            TransportCrew crew) {
        if (beacon.owner().isPresent()) {
            ShipKey owner = beacon.owner().orElseThrow();
            return owner.equals(console) || affiliation.friendly(console, owner);
        }
        return beacon.placer().filter(placer -> crew.crew(placer, console)).isPresent();
    }

    /** @return the world beacons as saved */
    public List<SavedWorldBeacon> worldSnapshot() {
        return List.copyOf(world.values());
    }

    /** @return every ship beacon's cell, by beacon id, as saved */
    public Map<UUID, Long> shipCellSnapshot() {
        return Map.copyOf(shipCells);
    }

    /**
     * Puts back what was saved: the world beacons and the ship beacons' cells.
     *
     * @param worldBeacons the world beacons
     * @param cells the ship beacons' cells
     */
    public void restore(List<SavedWorldBeacon> worldBeacons, Map<UUID, Long> cells) {
        world.clear();
        for (SavedWorldBeacon saved : worldBeacons) {
            if (world.size() < MAX_WORLD_BEACONS) {
                world.put(new WorldKey(saved.dimension(), saved.cell()), saved);
            }
        }
        shipCells.clear();
        cells.forEach((id, milli) -> shipCells.put(id, BeaconRatings.clamp(milli)));
        version++;
    }

    /** @return a counter that moves whenever a world beacon is placed, removed or goes offline: save then */
    public long version() {
        return version;
    }
}
