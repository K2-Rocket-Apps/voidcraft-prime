package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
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

/** Read-only checks over the published room graph, gas status, and airlock view. */
final class ShipLintAtmosphere {

    private static final int MAX_COMPARTMENTS = 2_048;
    private static final int MAX_CONNECTIONS = 8_192;
    private static final int MAX_FINDINGS = 128;

    private ShipLintAtmosphere() {
    }

    static List<ShipLintFinding> check(
            CompartmentPublishedView view,
            Map<CompartmentId, CompartmentAtmosphereStatus> statuses,
            Optional<AirlockShipView> airlocks) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(statuses, "statuses");
        Objects.requireNonNull(airlocks, "airlocks");
        if (view.dirty() || !view.ownershipValid()) {
            return List.of(finding(ShipLintSeverity.WARN, "atmosphere.unpublished",
                    "compartment topology is dirty or ownership-invalid", null));
        }
        if (view.compartments().isEmpty()) {
            return List.of(finding(ShipLintSeverity.WARN, "atmosphere.absent",
                    "no built interior is published; sealing, life support, airlock, and"
                            + " reachability are inapplicable", null));
        }
        if (view.compartments().size() > MAX_COMPARTMENTS
                || view.connections().size() > MAX_CONNECTIONS) {
            return List.of(finding(ShipLintSeverity.WARN, "atmosphere.budget",
                    "room graph exceeds bounded lint budget of " + MAX_COMPARTMENTS
                            + " compartments and " + MAX_CONNECTIONS + " connections", null));
        }

        List<CompartmentId> rooms = new ArrayList<>(view.compartments().keySet());
        rooms.sort(Comparator.comparingLong(CompartmentId::value));
        List<ShipLintFinding> findings = new ArrayList<>();
        int omitted = 0;
        int breaches = 0;
        int unsupported = 0;
        int unknownSupport = 0;
        for (CompartmentId room : rooms) {
            CompartmentAggregates compartment = view.compartments().get(room);
            if (compartment.breached()) {
                breaches++;
                omitted += add(findings, finding(ShipLintSeverity.FAIL, "atmosphere.unsealed",
                        "compartment " + room.value() + " has an open path to vacuum",
                        compartment.anchorCell()));
            }
            CompartmentAtmosphereStatus status = statuses.get(room);
            if (status == null) {
                unknownSupport++;
                omitted += add(findings, finding(ShipLintSeverity.WARN,
                        "atmosphere.life_support_unpublished",
                        "no gas status is published for compartment " + room.value(),
                        compartment.anchorCell()));
            } else if (status.lifeSupportUnits() == 0) {
                unsupported++;
                omitted += add(findings, finding(ShipLintSeverity.FAIL,
                        "atmosphere.life_support_absent",
                        "compartment " + room.value() + " has no operational life-support unit",
                        compartment.anchorCell()));
            }
        }
        if (breaches == 0) {
            omitted += add(findings, finding(ShipLintSeverity.PASS, "atmosphere.sealed",
                    "all " + rooms.size() + " compartments are sealed", null));
        }
        if (unsupported == 0 && unknownSupport == 0) {
            omitted += add(findings, finding(ShipLintSeverity.PASS, "atmosphere.life_support",
                    "all compartments have serving life support", null));
        }

        omitted += checkReachability(view, rooms, findings);
        omitted += checkAirlocks(view, rooms.get(0), airlocks, findings);
        if (omitted > 0) {
            findings.add(finding(ShipLintSeverity.WARN, "atmosphere.findings_omitted",
                    omitted + " additional atmosphere findings omitted by report limit", null));
        }
        return List.copyOf(findings);
    }

    private static int checkReachability(
            CompartmentPublishedView view,
            List<CompartmentId> rooms,
            List<ShipLintFinding> findings) {
        Map<CompartmentId, List<CompartmentId>> graph = new HashMap<>();
        for (CompartmentConnection connection : view.connections().values()) {
            // Closed doors can be opened on foot; vents and breaches are gas paths, not corridors.
            if (connection.kind() != ConnectionKind.DOOR || connection.vacuum()) {
                continue;
            }
            for (CompartmentId from : connection.endpoints()) {
                List<CompartmentId> neighbours = graph.computeIfAbsent(from,
                        ignored -> new ArrayList<>());
                for (CompartmentId to : connection.endpoints()) {
                    if (!from.equals(to)) {
                        neighbours.add(to);
                    }
                }
            }
        }
        Set<CompartmentId> reached = new HashSet<>();
        ArrayDeque<CompartmentId> pending = new ArrayDeque<>();
        pending.add(rooms.get(0));
        while (!pending.isEmpty()) {
            CompartmentId current = pending.removeFirst();
            if (reached.add(current)) {
                pending.addAll(graph.getOrDefault(current, List.of()));
            }
        }
        int omitted = 0;
        for (CompartmentId room : rooms) {
            if (!reached.contains(room)) {
                omitted += add(findings, finding(ShipLintSeverity.FAIL,
                        "atmosphere.unreachable",
                        "compartment " + room.value() + " has no door path from compartment "
                                + rooms.get(0).value(),
                        view.compartments().get(room).anchorCell()));
            }
        }
        if (reached.size() == rooms.size()) {
            omitted += add(findings, finding(ShipLintSeverity.PASS,
                    "atmosphere.reachable", "all compartments share a door path", null));
        }
        return omitted;
    }

    private static int checkAirlocks(
            CompartmentPublishedView view,
            CompartmentId firstRoom,
            Optional<AirlockShipView> airlocks,
            List<ShipLintFinding> findings) {
        if (airlocks.isEmpty() || airlocks.get().topologyVersion() != view.topologyVersion()) {
            return add(findings, finding(ShipLintSeverity.WARN,
                    "atmosphere.airlock_unpublished",
                    "airlock status has not been published for this topology version",
                    view.compartments().get(firstRoom).anchorCell()));
        }
        AirlockShipView published = airlocks.get();
        if (published.exhausted()) {
            return add(findings, finding(ShipLintSeverity.WARN,
                    "atmosphere.airlock_budget", "airlock view was truncated", null));
        }
        if (published.airlocks().isEmpty()) {
            return add(findings, finding(ShipLintSeverity.FAIL,
                    "atmosphere.airlock_absent",
                    "built interior has no airlock controller connecting it to vacuum",
                    view.compartments().get(firstRoom).anchorCell()));
        }
        boolean valid = false;
        for (AirlockStatus airlock : published.airlocks()) {
            CompartmentConnection interior = airlock.interiorDoor()
                    .map(view.connections()::get).orElse(null);
            CompartmentConnection exterior = airlock.exteriorDoor()
                    .map(view.connections()::get).orElse(null);
            if (interior != null && exterior != null
                    && interior.kind() == ConnectionKind.DOOR && !interior.vacuum()
                    && exterior.kind() == ConnectionKind.DOOR && exterior.vacuum()
                    && airlock.lock().isPresent() && airlock.interior().isPresent()
                    && interior.endpoints().contains(airlock.lock().get())
                    && interior.endpoints().contains(airlock.interior().get())
                    && exterior.endpoints().contains(airlock.lock().get())) {
                valid = true;
            } else {
                add(findings, finding(ShipLintSeverity.FAIL, "atmosphere.airlock_invalid",
                        "airlock controller has no interior-door and vacuum-door route",
                        airlock.cell()));
            }
        }
        if (valid) {
            return add(findings, finding(ShipLintSeverity.PASS, "atmosphere.airlock",
                    "at least one airlock connects an interior room to vacuum", null));
        }
        return 0;
    }

    private static int add(List<ShipLintFinding> findings, ShipLintFinding finding) {
        if (findings.size() < MAX_FINDINGS - 1) {
            findings.add(finding);
            return 0;
        }
        return 1;
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message, BlockCell cell) {
        return new ShipLintFinding(severity, code, message, Optional.ofNullable(cell));
    }
}
