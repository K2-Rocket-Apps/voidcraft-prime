package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Critical-component placement checks over published rooms and indexed components. */
final class ShipLintSurvivability {

    private static final int MAX_COMPONENTS = 4_096;
    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private ShipLintSurvivability() {
    }

    static List<ShipLintFinding> check(
            CompartmentPublishedView view,
            List<ComponentRecord> components,
            Set<ComponentKey> reactorKeys,
            Optional<BlockRegion> hullExtent) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(reactorKeys, "reactorKeys");
        Objects.requireNonNull(hullExtent, "hullExtent");
        if (view.dirty() || !view.ownershipValid()) {
            return List.of(finding(ShipLintSeverity.WARN, "survivability.unpublished",
                    "compartment topology is dirty or ownership-invalid", null));
        }
        if (view.compartments().isEmpty()) {
            return List.of(finding(ShipLintSeverity.WARN, "survivability.no_interior",
                    "no published compartments; critical-component distribution is inapplicable",
                    null));
        }
        if (components.size() > MAX_COMPONENTS) {
            return List.of(finding(ShipLintSeverity.WARN, "survivability.budget",
                    "component index exceeds bounded lint budget of " + MAX_COMPONENTS,
                    null));
        }
        List<ComponentRecord> sorted = new ArrayList<>(components);
        sorted.sort(Comparator.comparingLong(record -> record.key().value()));
        List<ComponentRecord> generators = new ArrayList<>();
        List<ComponentRecord> reactors = new ArrayList<>();
        List<ComponentRecord> lifeSupport = new ArrayList<>();
        for (ComponentRecord record : sorted) {
            if (record.operatingState() == ComponentOperatingState.DESTROYED) {
                continue;
            }
            if (record.typeId().equals(PowerTypes.GENERATOR)) {
                generators.add(record);
                if (reactorKeys.contains(record.key())) {
                    reactors.add(record);
                }
            } else if (record.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
                lifeSupport.add(record);
            }
        }

        List<ShipLintFinding> findings = new ArrayList<>();
        checkDistribution(view, reactors, "reactors", findings);
        checkDistribution(view, lifeSupport, "life_support", findings);
        checkDistribution(view, generators, "generators", findings);
        Set<ComponentKey> seen = new HashSet<>();
        List<ComponentRecord> critical = new ArrayList<>();
        for (ComponentRecord record : sorted) {
            if ((record.typeId().equals(PowerTypes.GENERATOR)
                    || record.typeId().equals(AtmosphereTypes.LIFE_SUPPORT))
                    && record.operatingState() != ComponentOperatingState.DESTROYED
                    && seen.add(record.key())) {
                critical.add(record);
            }
        }
        checkOuterHull(hullExtent, critical, findings);
        return List.copyOf(findings);
    }

    private static void checkDistribution(
            CompartmentPublishedView view,
            List<ComponentRecord> records,
            String name,
            List<ShipLintFinding> findings) {
        if (records.isEmpty()) {
            findings.add(finding(ShipLintSeverity.WARN, "survivability." + name + "_absent",
                    "no " + name.replace('_', ' ') + " are present to distribute", null));
            return;
        }
        if (records.size() == 1) {
            findings.add(finding(ShipLintSeverity.WARN, "survivability." + name + "_single",
                    "one " + name.replace('_', ' ') + " unit cannot provide compartment redundancy",
                    records.get(0).placement().cell()));
            return;
        }
        Set<CompartmentId> rooms = new HashSet<>();
        int unassigned = 0;
        for (ComponentRecord record : records) {
            Optional<CompartmentId> room = compartmentOf(view, record.placement().cell());
            if (room.isPresent()) {
                rooms.add(room.get());
            } else {
                unassigned++;
            }
        }
        if (unassigned > 0) {
            findings.add(finding(ShipLintSeverity.WARN,
                    "survivability." + name + "_unassigned",
                    unassigned + " " + name.replace('_', ' ')
                            + " units touch no published compartment",
                    records.get(0).placement().cell()));
        } else if (rooms.size() == 1) {
            findings.add(finding(ShipLintSeverity.FAIL,
                    "survivability." + name + "_one_room",
                    "all " + records.size() + " " + name.replace('_', ' ')
                            + " units occupy one compartment",
                    records.get(0).placement().cell()));
        } else {
            findings.add(finding(ShipLintSeverity.PASS,
                    "survivability." + name + "_distributed",
                    name.replace('_', ' ') + " units span " + rooms.size()
                            + " compartments", null));
        }
    }

    private static Optional<CompartmentId> compartmentOf(
            CompartmentPublishedView view, BlockCell cell) {
        Optional<CompartmentId> own = view.lookup().compartmentAt(cell);
        if (own.isPresent()) {
            return own;
        }
        CompartmentId best = null;
        for (int[] face : FACES) {
            CompartmentId neighbour = view.lookup().compartmentAt(
                    cell.offset(face[0], face[1], face[2])).orElse(null);
            if (neighbour != null && (best == null || neighbour.value() < best.value())) {
                best = neighbour;
            }
        }
        return Optional.ofNullable(best);
    }

    private static void checkOuterHull(
            Optional<BlockRegion> hullExtent,
            List<ComponentRecord> critical,
            List<ShipLintFinding> findings) {
        if (hullExtent.isPresent()) {
            for (ComponentRecord record : critical) {
                BlockCell cell = record.placement().cell();
                if (!hullExtent.get().contains(cell)) {
                    findings.add(finding(ShipLintSeverity.FAIL,
                            "survivability.outside_extent",
                            "critical unit " + record.key()
                                    + " lies outside the published hull extent", cell));
                    return;
                }
            }
        }
        if (critical.size() < 2 || hullExtent.isEmpty()) {
            findings.add(finding(ShipLintSeverity.WARN, "survivability.hull_unproven",
                    "outer-hull clustering needs at least two critical units and a hull extent",
                    null));
            return;
        }
        BlockRegion extent = hullExtent.get();
        boolean allOnFace = true;
        for (ComponentRecord record : critical) {
            BlockCell cell = record.placement().cell();
            allOnFace &= cell.x() == extent.min().x() || cell.x() == extent.max().x()
                    || cell.y() == extent.min().y() || cell.y() == extent.max().y()
                    || cell.z() == extent.min().z() || cell.z() == extent.max().z();
        }
        if (allOnFace) {
            findings.add(finding(ShipLintSeverity.FAIL,
                    "survivability.outer_hull_cluster",
                    "all critical units lie on a ship-local outer extent face",
                    critical.get(0).placement().cell()));
        } else {
            findings.add(finding(ShipLintSeverity.WARN,
                    "survivability.hull_depth_unproven",
                    "at least one critical unit is inside the ship's bounding extent, but"
                            + " exposed hull recesses cannot be ruled out from that extent",
                    null));
        }
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message, BlockCell cell) {
        return new ShipLintFinding(severity, code, message, Optional.ofNullable(cell));
    }
}
