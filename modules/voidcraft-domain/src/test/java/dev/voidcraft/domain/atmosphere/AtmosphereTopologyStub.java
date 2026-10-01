package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A hand-built published topology, so a gas test can state the compartment graph it means.
 *
 * <p>The real {@link CompartmentTopologySystem} is exercised end to end by the bootstrap
 * integration test against a fake Ship API. What that path cannot do is state "these two rooms now
 * merge into one, and the anchor of the survivor is this cell" in one line, and the split/merge
 * conservation rules are precisely the ones that need to be stated rather than arranged for.
 */
final class AtmosphereTopologyStub implements CompartmentTopologySource {

    private final Map<ShipKey, CompartmentPublishedView> views = new LinkedHashMap<>();

    @Override
    public Optional<CompartmentPublishedView> published(ShipKey ship) {
        return Optional.ofNullable(views.get(ship));
    }

    void publish(ShipKey ship, CompartmentPublishedView view) {
        views.put(ship, view);
    }

    void clear(ShipKey ship) {
        views.remove(ship);
    }

    /** A builder for one published view. */
    static final class Builder {

        private final ShipKey ship;
        private final long version;
        private final Map<CompartmentId, CompartmentAggregates> compartments =
                new LinkedHashMap<>();
        private final Map<ConnectionId, CompartmentConnection> connections = new LinkedHashMap<>();
        private final Map<BlockCell, CompartmentId> members = new LinkedHashMap<>();
        private boolean ownershipValid = true;
        private boolean dirty;
        private long nextConnection = 1L;

        Builder(ShipKey ship, long version) {
            this.ship = ship;
            this.version = version;
        }

        /**
         * Add a compartment whose members are the given cells; the first is its anchor.
         *
         * @param id the compartment
         * @param volumeCells its volume
         * @param cells the cells that resolve to it, anchor first
         * @return this builder
         */
        Builder room(CompartmentId id, int volumeCells, BlockCell... cells) {
            compartments.put(
                    id, new CompartmentAggregates(volumeCells, 6, false, cells[0]));
            for (BlockCell cell : cells) {
                members.put(cell, id);
            }
            return this;
        }

        /** The same, but flagged as reaching vacuum through an open connection. */
        Builder breachedRoom(CompartmentId id, int volumeCells, BlockCell... cells) {
            room(id, volumeCells, cells);
            CompartmentAggregates existing = compartments.get(id);
            compartments.put(
                    id,
                    new CompartmentAggregates(
                            existing.volumeCells(), existing.boundaryFaces(), true,
                            existing.anchorCell()));
            return this;
        }

        Builder link(ConnectionKind kind, boolean open, int area, CompartmentId... endpoints) {
            return connection(kind, open, area, false, endpoints);
        }

        Builder vent(ConnectionKind kind, int area, CompartmentId... endpoints) {
            return connection(kind, true, area, true, endpoints);
        }

        Builder bulkhead(
                BlockCell cell, boolean open, CompartmentId... endpoints) {
            ConnectionId id = new ConnectionId(nextConnection++);
            connections.put(
                    id,
                    new CompartmentConnection(
                            id, ConnectionKind.DOOR, open, 1, List.of(cell), true,
                            List.of(endpoints), false));
            return this;
        }

        /** A bulkhead-graded doorway of several cells between compartments: a two-high blast door. */
        Builder bulkheadAt(List<BlockCell> cells, boolean open, CompartmentId... endpoints) {
            ConnectionId id = new ConnectionId(nextConnection++);
            connections.put(
                    id,
                    new CompartmentConnection(
                            id, ConnectionKind.DOOR, open, cells.size(), List.copyOf(cells), true,
                            List.of(endpoints), false));
            return this;
        }

        /**
         * A door aperture at named cells, with an explicit vacuum side.
         *
         * <p>{@link #bulkhead} cannot express an airlock's outer door: it is always
         * bulkhead-graded, always one cell, and never reaches vacuum. An airlock needs exactly
         * those three to vary.
         *
         * @param open whether the aperture conducts
         * @param vacuum whether the cluster also touches exterior air
         * @param cells the connector cells
         * @param endpoints the compartments it touches
         * @return this builder
         */
        Builder doorAt(
                boolean open,
                boolean vacuum,
                List<BlockCell> cells,
                CompartmentId... endpoints) {
            ConnectionId id = new ConnectionId(nextConnection++);
            connections.put(
                    id,
                    new CompartmentConnection(
                            id, ConnectionKind.DOOR, open, cells.size(), List.copyOf(cells), false,
                            List.of(endpoints), vacuum));
            return this;
        }

        /** The id the next {@code doorAt}, {@code bulkhead}, {@code link} or {@code vent} takes. */
        ConnectionId nextConnectionId() {
            return new ConnectionId(nextConnection);
        }

        Builder breachAt(BlockCell cell, CompartmentId endpoint) {
            ConnectionId id = new ConnectionId(nextConnection++);
            connections.put(
                    id,
                    new CompartmentConnection(
                            id, ConnectionKind.BREACH, true, 1, List.of(cell), false,
                            List.of(endpoint), true));
            return this;
        }

        private Builder connection(
                ConnectionKind kind,
                boolean open,
                int area,
                boolean vacuum,
                CompartmentId... endpoints) {
            ConnectionId id = new ConnectionId(nextConnection++);
            connections.put(
                    id,
                    new CompartmentConnection(
                            id, kind, open, area, cells(area), false, List.of(endpoints), vacuum));
            return this;
        }

        private static List<BlockCell> cells(int area) {
            List<BlockCell> cells = new ArrayList<>(Math.max(0, area));
            for (int index = 0; index < area; index++) {
                cells.add(new BlockCell(index, 0, 0));
            }
            return cells;
        }

        Builder ownershipInvalid() {
            ownershipValid = false;
            return this;
        }

        Builder dirty() {
            dirty = true;
            return this;
        }

        CompartmentPublishedView build() {
            Map<BlockCell, CompartmentId> frozen = Map.copyOf(members);
            CompartmentLookup lookup = cell -> Optional.ofNullable(frozen.get(cell));
            return new CompartmentPublishedView(
                    ship, version, ownershipValid, dirty,
                    new LinkedHashMap<>(compartments), new LinkedHashMap<>(connections), lookup);
        }
    }

    /** Cells laid out along +x, for fixtures that only need distinct member cells. */
    static List<BlockCell> row(int startX, int count) {
        List<BlockCell> cells = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            cells.add(new BlockCell(startX + i, 0, 0));
        }
        return cells;
    }
}
