package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentCause;
import dev.voidcraft.domain.atmosphere.CompartmentGrid;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of one ship's compartment topology.
 *
 * <p>This is the surface that answers "why is this room not sealed?": which compartments exist
 * and how big they are, which apertures connect them and whether any of them reaches vacuum, how
 * far behind the published view is, how many cells are still queued for classification, and what
 * last marked the ship dirty. Every line is derived from retained authoritative state — the
 * published view, the live mirror's per-cell bytes, and the system's own backlog counters — never
 * from a fresh traversal, and every list is capped so a mega ship cannot turn one inspection into
 * an unbounded payload.
 *
 * <p>The one spatial answer is {@link #visualize}: the compartment id of every cell in a region
 * the caller names, refused outright above {@link #DEFAULT_VISUALIZATION_CELLS}. That keeps the
 * "visualize compartments and boundaries" requirement bounded by construction — a caller asks for
 * a slice, not for a ship. This is a server-side developer surface; no ordinary client projection
 * contains it, and nothing here is replicated to a client that could learn an enemy's interior
 * from it.
 */
@CalledOn(ThreadRole.GAME)
public final class CompartmentInspector {

    /** The most compartment and connection lines one inspection returns. */
    public static final int DEFAULT_LINE_LIMIT = 64;

    /** The most cells one {@link #visualize} call will resolve. */
    public static final int DEFAULT_VISUALIZATION_CELLS = 4_096;

    private final CompartmentTopologySystem system;
    private final CompartmentAtmosphereSystem gas;
    private final int lineLimit;
    private final int visualizationCells;

    /**
     * @param system the live compartment topology
     */
    public CompartmentInspector(CompartmentTopologySystem system) {
        this(system, null, DEFAULT_LINE_LIMIT, DEFAULT_VISUALIZATION_CELLS);
    }

    /**
     * The same inspector with Issue #29's gas simulation attached.
     *
     * @param system the live compartment topology
     * @param gas the live gas simulation, or {@code null} for topology alone
     */
    public CompartmentInspector(
            CompartmentTopologySystem system, CompartmentAtmosphereSystem gas) {
        this(system, gas, DEFAULT_LINE_LIMIT, DEFAULT_VISUALIZATION_CELLS);
    }

    /**
     * @param system the live compartment topology
     * @param lineLimit the most compartment and connection lines one inspection returns; positive
     * @param visualizationCells the most cells one visualization resolves; positive
     */
    public CompartmentInspector(
            CompartmentTopologySystem system, int lineLimit, int visualizationCells) {
        this(system, null, lineLimit, visualizationCells);
    }

    /**
     * @param system the live compartment topology
     * @param gas the live gas simulation, or {@code null} for topology alone
     * @param lineLimit the most compartment and connection lines one inspection returns; positive
     * @param visualizationCells the most cells one visualization resolves; positive
     */
    public CompartmentInspector(
            CompartmentTopologySystem system,
            CompartmentAtmosphereSystem gas,
            int lineLimit,
            int visualizationCells) {
        this.system = Objects.requireNonNull(system, "system");
        this.gas = gas;
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive, got " + lineLimit);
        }
        if (visualizationCells < 1) {
            throw new IllegalArgumentException(
                    "visualization cell limit must be positive, got " + visualizationCells);
        }
        this.lineLimit = lineLimit;
        this.visualizationCells = visualizationCells;
    }

    /**
     * One ship's compartments, apertures, and the health of its derived state.
     *
     * @param ship the ship
     * @return the inspection; an untracked ship answers a present, empty inspection saying so
     */
    public ShipInspection inspectShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<CompartmentPublishedView> published = system.published(ship);
        if (published.isEmpty()) {
            return ShipInspection.untracked(ship);
        }
        CompartmentPublishedView view = published.orElseThrow();
        List<CompartmentLine> compartments = new ArrayList<>();
        int compartmentsOmitted = 0;
        int volume = 0;
        int breached = 0;
        for (var entry : view.compartments().entrySet()) {
            CompartmentAggregates aggregates = entry.getValue();
            volume += aggregates.volumeCells();
            if (aggregates.breached()) {
                breached++;
            }
            if (compartments.size() < lineLimit) {
                compartments.add(new CompartmentLine(
                        entry.getKey(),
                        aggregates.volumeCells(),
                        aggregates.boundaryFaces(),
                        aggregates.breached()));
            } else {
                compartmentsOmitted++;
            }
        }
        List<ConnectionLine> connections = new ArrayList<>();
        int connectionsOmitted = 0;
        for (CompartmentConnection connection : view.connections().values()) {
            if (connections.size() < lineLimit) {
                connections.add(new ConnectionLine(
                        connection.id(),
                        connection.kind().name(),
                        connection.open(),
                        connection.areaCells(),
                        List.copyOf(connection.endpoints()),
                        connection.vacuum()));
            } else {
                connectionsOmitted++;
            }
        }
        CompartmentGrid mirror = system.grid(ship).orElse(null);
        return new ShipInspection(
                ship,
                true,
                view.topologyVersion(),
                mirror == null ? 0L : mirror.version(),
                view.dirty() || system.dirty(ship),
                view.ownershipValid(),
                system.pendingCells(ship),
                system.wholeShipPending(ship),
                mirror == null ? 0 : mirror.occupiedRegionCount(),
                volume,
                breached,
                system.breachCells(ship).size(),
                compartments,
                compartmentsOmitted,
                connections,
                connectionsOmitted,
                system.lastCause(ship));
    }

    /**
     * The compartment of every cell in a bounded region.
     *
     * @param ship the ship
     * @param region the region to resolve, no larger than the configured cell limit
     * @return one line per cell, in x-then-y-then-z order
     * @throws IllegalArgumentException the region exceeds the cell limit
     */
    public List<CellLine> visualize(ShipKey ship, BlockRegion region) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (region.cellCount() > visualizationCells) {
            throw new IllegalArgumentException(
                    "visualization region is " + region.cellCount() + " cells, limit is "
                            + visualizationCells);
        }
        Optional<CompartmentPublishedView> published = system.published(ship);
        Optional<CompartmentGrid> mirror = system.grid(ship);
        if (published.isEmpty() || mirror.isEmpty()) {
            return List.of();
        }
        CompartmentPublishedView view = published.orElseThrow();
        CompartmentGrid grid = mirror.orElseThrow();
        List<CellLine> lines = new ArrayList<>();
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int y = region.min().y(); y <= region.max().y(); y++) {
                for (int z = region.min().z(); z <= region.max().z(); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    CellSubstance substance = grid.substanceAt(cell);
                    lines.add(new CellLine(
                            cell,
                            substance,
                            grid.stateAt(cell).bulkhead(),
                            view.lookup().compartmentAt(cell)));
                }
            }
        }
        return List.copyOf(lines);
    }

    /**
     * One human-readable summary line per compartment, for a console that renders text.
     *
     * @param ship the ship
     * @return the lines, capped at the configured limit
     */
    public List<String> describe(ShipKey ship) {
        ShipInspection inspection = inspectShip(ship);
        List<String> lines = new ArrayList<>();
        if (!inspection.tracked()) {
            lines.add("ship " + ship.value() + " has no compartment mirror");
            return List.copyOf(lines);
        }
        lines.add(String.format(
                Locale.ROOT,
                "topology v%d of mirror v%d, %s, ownership %s, backlog %d cells%s",
                inspection.publishedVersion(),
                inspection.mirrorVersion(),
                inspection.dirty() ? "DIRTY" : "clean",
                inspection.ownershipValid() ? "valid" : "INVALID",
                inspection.pendingCells(),
                inspection.wholeShipPending() ? " (whole-ship rebuild queued)" : ""));
        lines.add(String.format(
                Locale.ROOT,
                "%d compartments, %d cells of volume, %d breached, %d durable breach cells",
                inspection.compartments().size() + inspection.compartmentsOmitted(),
                inspection.totalVolumeCells(),
                inspection.breachedCompartments(),
                inspection.durableBreachCells()));
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses =
                gas == null ? Map.of() : gas.statuses(ship);
        gasSummary(ship).ifPresent(lines::add);
        for (CompartmentLine line : inspection.compartments()) {
            lines.add(String.format(
                    Locale.ROOT,
                    "  %s volume=%d boundary=%d%s%s",
                    line.id(), line.volumeCells(), line.boundaryFaces(),
                    line.breached() ? " BREACHED" : "",
                    describeGas(statuses.get(line.id()))));
        }
        for (ConnectionLine line : inspection.connections()) {
            lines.add(String.format(
                    Locale.ROOT,
                    "  %s %s %s area=%d endpoints=%s%s",
                    line.id(), line.kind(), line.open() ? "open" : "closed", line.areaCells(),
                    line.endpoints(), line.vacuum() ? " +vacuum" : ""));
        }
        inspection.lastCause().ifPresent(cause -> lines.add(String.format(
                Locale.ROOT,
                "  last cause %s at tick %d over %s, %d causes coalesced",
                cause.source(),
                cause.tick().tick(),
                cause.region().map(Object::toString).orElse("whole ship"),
                cause.causeCount())));
        if (inspection.compartmentsOmitted() > 0 || inspection.connectionsOmitted() > 0) {
            lines.add(String.format(
                    Locale.ROOT,
                    "  %d compartments and %d connections omitted by the line limit",
                    inspection.compartmentsOmitted(), inspection.connectionsOmitted()));
        }
        return List.copyOf(lines);
    }

    /**
     * The ship-level Issue #29 line: whether the last solve ran, and what its ledger said.
     *
     * <p>Empty when no gas simulation is attached, rather than a line of zeroes. A reader has to be
     * able to tell "this build does not simulate gas" from "this ship is at hard vacuum", and a
     * fabricated row would make those two look identical.
     */
    private Optional<String> gasSummary(ShipKey ship) {
        if (gas == null) {
            return Optional.empty();
        }
        return gas.last(ship).map(view -> String.format(
                Locale.ROOT,
                "atmosphere %s, active %d compartments / %d connections,"
                        + " vented %.4f mol, life support +%.4f/-%.4f mol",
                view.solvable() ? "solved" : "DEGRADED " + view.degrade(),
                view.activeCompartments(),
                view.activeConnections(),
                view.vacuumLossMoles(),
                view.lifeSupportAddedMoles(),
                view.lifeSupportRemovedMoles()));
    }

    private static String describeGas(CompartmentAtmosphereStatus status) {
        if (status == null) {
            return "";
        }
        return String.format(
                Locale.ROOT,
                " %.0f Pa, O2 %.1f%%%s",
                status.pressurePascals(),
                100.0 * status.oxygenFraction(),
                status.lifeSupportUnits() == 0
                        ? ""
                        : ", life support x" + status.lifeSupportUnits()
                                + (status.lifeSupportStarved() ? " STARVED" : ""));
    }

    /**
     * One compartment's published figures.
     *
     * @param id the compartment
     * @param volumeCells member cells
     * @param boundaryFaces faces touching anything other than the same compartment's air
     * @param breached whether an open connection reaches vacuum
     */
    public record CompartmentLine(
            CompartmentId id, int volumeCells, int boundaryFaces, boolean breached) {
    }

    /**
     * One published aperture.
     *
     * @param id the connection
     * @param kind door, vent, or breach
     * @param open whether gas currently crosses
     * @param areaCells connector cells in the cluster
     * @param endpoints the compartments it joins
     * @param vacuum whether it also reaches the exterior
     */
    public record ConnectionLine(
            dev.voidcraft.model.atmosphere.ConnectionId id,
            String kind,
            boolean open,
            int areaCells,
            List<CompartmentId> endpoints,
            boolean vacuum) {
    }

    /**
     * One cell of a bounded visualization.
     *
     * @param cell the ship-local cell
     * @param substance what the mirror holds there
     * @param bulkhead whether the cell is bulkhead grade
     * @param compartment the compartment it belongs to, empty for anything that is not a member
     */
    public record CellLine(
            BlockCell cell,
            CellSubstance substance,
            boolean bulkhead,
            Optional<CompartmentId> compartment) {
    }

    /**
     * One ship's compartment diagnostics.
     *
     * @param ship the ship
     * @param tracked whether a mirror exists at all
     * @param publishedVersion mirror version the published view was computed from
     * @param mirrorVersion the live mirror's version
     * @param dirty whether derived topology is behind the mirror
     * @param ownershipValid whether split/merge ownership is assigned
     * @param pendingCells cells still queued for classification
     * @param wholeShipPending whether an unsized whole-ship rebuild is queued
     * @param occupiedRegions stored 8x8x8 regions in the mirror
     * @param totalVolumeCells summed member cells over every compartment
     * @param breachedCompartments compartments with an open path to vacuum
     * @param durableBreachCells persisted breach cells
     * @param compartments capped compartment lines
     * @param compartmentsOmitted compartments the cap dropped
     * @param connections capped connection lines
     * @param connectionsOmitted connections the cap dropped
     * @param lastCause why the mirror was last marked dirty
     */
    public record ShipInspection(
            ShipKey ship,
            boolean tracked,
            long publishedVersion,
            long mirrorVersion,
            boolean dirty,
            boolean ownershipValid,
            long pendingCells,
            boolean wholeShipPending,
            int occupiedRegions,
            int totalVolumeCells,
            int breachedCompartments,
            int durableBreachCells,
            List<CompartmentLine> compartments,
            int compartmentsOmitted,
            List<ConnectionLine> connections,
            int connectionsOmitted,
            Optional<CompartmentCause> lastCause) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            compartments = List.copyOf(compartments);
            connections = List.copyOf(connections);
            Objects.requireNonNull(lastCause, "lastCause");
        }

        static ShipInspection untracked(ShipKey ship) {
            return new ShipInspection(
                    ship, false, 0L, 0L, false, false, 0L, false, 0, 0, 0, 0,
                    List.of(), 0, List.of(), 0, Optional.empty());
        }
    }
}
