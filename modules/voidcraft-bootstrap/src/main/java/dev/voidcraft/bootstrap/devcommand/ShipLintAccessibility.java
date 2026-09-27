package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationDescriptor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Bounded walking proxy over the already published compartment-door graph. */
final class ShipLintAccessibility {

    private static final int MAX_COMPARTMENTS = 2_048;
    private static final int MAX_CONNECTIONS = 4_096;
    private static final int MAX_STATIONS = 8_192;
    private static final int MAX_FINDINGS = 128;
    private static final int[][] NEIGHBORS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private ShipLintAccessibility() {
    }

    static List<ShipLintFinding> check(
            CompartmentPublishedView topology,
            Optional<AirlockShipView> airlocks,
            List<StationDescriptor> stations) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(airlocks, "airlocks");
        Objects.requireNonNull(stations, "stations");
        if (!topology.ownershipValid() || topology.dirty()) {
            return List.of(finding(ShipLintSeverity.WARN, "access.unpublished",
                    "compartment topology is dirty or ownership-invalid", null));
        }
        if (topology.compartments().isEmpty()) {
            return List.of(finding(ShipLintSeverity.WARN, "access.no_interior",
                    "no published crew interior; station walking reachability is inapplicable", null));
        }
        if (topology.compartments().size() > MAX_COMPARTMENTS
                || topology.connections().size() > MAX_CONNECTIONS
                || stations.size() > MAX_STATIONS) {
            return List.of(finding(ShipLintSeverity.WARN, "access.budget",
                    "published graph exceeds one-pass walking budget", null));
        }
        if (airlocks.isEmpty() || airlocks.get().topologyVersion() != topology.topologyVersion()
                || airlocks.get().exhausted()) {
            return List.of(finding(ShipLintSeverity.WARN, "access.airlock_unpublished",
                    "matching complete airlock status is unavailable", null));
        }
        if (!topology.ship().equals(airlocks.get().ship())) {
            return List.of(finding(ShipLintSeverity.WARN, "access.ship_mismatch",
                    "airlock status names another ship", null));
        }

        Set<CompartmentId> roots = new HashSet<>();
        for (AirlockStatus airlock : airlocks.get().airlocks()) {
            if (airlock.lock().isEmpty() || airlock.interior().isEmpty()
                    || airlock.interiorDoor().isEmpty() || airlock.exteriorDoor().isEmpty()) {
                continue;
            }
            CompartmentConnection inner = topology.connections().get(airlock.interiorDoor().get());
            CompartmentConnection outer = topology.connections().get(airlock.exteriorDoor().get());
            if (inner == null || outer == null || inner.kind() != ConnectionKind.DOOR
                    || outer.kind() != ConnectionKind.DOOR || !outer.vacuum()
                    || !outer.endpoints().contains(airlock.lock().get())
                    || !inner.endpoints().containsAll(List.of(
                            airlock.lock().get(), airlock.interior().get()))) {
                continue;
            }
            roots.add(airlock.lock().get());
        }
        if (roots.isEmpty()) {
            return List.of(finding(ShipLintSeverity.FAIL, "access.no_airlock",
                    "no published airlock joins an interior compartment to vacuum", null));
        }

        Map<CompartmentId, List<CompartmentId>> doors = doorGraph(topology);
        Set<CompartmentId> visited = new HashSet<>(roots);
        ArrayDeque<CompartmentId> pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            for (CompartmentId adjacent : doors.getOrDefault(pending.removeFirst(), List.of())) {
                if (visited.add(adjacent)) {
                    pending.addLast(adjacent);
                }
            }
        }
        List<StationDescriptor> sorted = new ArrayList<>(stations);
        sorted.sort(Comparator.comparingLong(station -> station.id().value()));
        List<ShipLintFinding> findings = new ArrayList<>();
        int omitted = 0;
        for (StationDescriptor station : sorted) {
            if (!station.ship().equals(topology.ship())) {
                continue;
            }
            if (!stationCompartments(topology, station.cell()).stream().anyMatch(visited::contains)) {
                if (findings.size() < MAX_FINDINGS) {
                    findings.add(finding(ShipLintSeverity.FAIL, "access.station_unreachable",
                            "station " + station.id().value()
                                    + " has no walkable door path from an airlock",
                            station.cell()));
                } else {
                    omitted++;
                }
            }
        }
        if (omitted > 0) {
            findings.add(finding(ShipLintSeverity.WARN, "access.findings_omitted",
                    omitted + " additional unreachable stations omitted by report cap", null));
        }
        if (findings.isEmpty()) {
            findings.add(finding(ShipLintSeverity.PASS, "access.stations_reachable",
                    "every station has a walkable compartment-door path from an airlock", null));
        }
        return List.copyOf(findings);
    }

    private static Map<CompartmentId, List<CompartmentId>> doorGraph(
            CompartmentPublishedView topology) {
        Map<CompartmentId, List<CompartmentId>> doors = new HashMap<>();
        for (CompartmentConnection connection : topology.connections().values()) {
            if (connection.kind() != ConnectionKind.DOOR || connection.endpoints().size() != 2) {
                continue;
            }
            CompartmentId left = connection.endpoints().get(0);
            CompartmentId right = connection.endpoints().get(1);
            doors.computeIfAbsent(left, ignored -> new ArrayList<>()).add(right);
            doors.computeIfAbsent(right, ignored -> new ArrayList<>()).add(left);
        }
        return doors;
    }

    private static Set<CompartmentId> stationCompartments(
            CompartmentPublishedView topology, BlockCell cell) {
        Set<CompartmentId> rooms = new HashSet<>();
        topology.lookup().compartmentAt(cell).ifPresent(rooms::add);
        for (int[] neighbor : NEIGHBORS) {
            try {
                topology.lookup().compartmentAt(
                        cell.offset(neighbor[0], neighbor[1], neighbor[2]))
                        .ifPresent(rooms::add);
            } catch (IllegalArgumentException overflow) {
                // A coordinate at the integer limit has no neighbor past that limit.
            }
        }
        return rooms;
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message, BlockCell cell) {
        return new ShipLintFinding(severity, code, message, Optional.ofNullable(cell));
    }
}
