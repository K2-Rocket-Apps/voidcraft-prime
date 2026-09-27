package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockSample;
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
import java.util.function.Function;

/** Critical-component placement checks over published rooms and indexed components. */
final class ShipLintSurvivability {

    private static final int MAX_COMPONENTS = 4_096;
    private static final int MAX_HULL_SAMPLES = 256;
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
        return check(view, components, reactorKeys, hullExtent,
                cell -> Optional.empty(), false);
    }

    static List<ShipLintFinding> check(
            CompartmentPublishedView view,
            List<ComponentRecord> components,
            Set<ComponentKey> reactorKeys,
            Optional<BlockRegion> hullExtent,
            Function<BlockCell, Optional<BlockSample>> sampleAt) {
        return check(view, components, reactorKeys, hullExtent, sampleAt, false);
    }

    static List<ShipLintFinding> check(
            CompartmentPublishedView view,
            List<ComponentRecord> components,
            Set<ComponentKey> reactorKeys,
            Optional<BlockRegion> hullExtent,
            Function<BlockCell, Optional<BlockSample>> sampleAt,
            boolean topologyBehind) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(reactorKeys, "reactorKeys");
        Objects.requireNonNull(hullExtent, "hullExtent");
        Objects.requireNonNull(sampleAt, "sampleAt");
        if (view.dirty() || !view.ownershipValid() || topologyBehind) {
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
        checkOuterHull(view, hullExtent, critical, sampleAt, findings);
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
            CompartmentPublishedView view,
            Optional<BlockRegion> hullExtent,
            List<ComponentRecord> critical,
            Function<BlockCell, Optional<BlockSample>> sampleAt,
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
            return;
        }
        int[] samplesUsed = {0};
        boolean allBesideOuterFace = true;
        for (ComponentRecord record : critical) {
            BlockCell cell = record.placement().cell();
            boolean besideOuterFace = onExtentFace(cell, extent);
            for (int[] face : FACES) {
                if (besideOuterFace) {
                    break;
                }
                BlockCell neighbour = cell.offset(face[0], face[1], face[2]);
                if (!extent.contains(neighbour) || !onExtentFace(neighbour, extent)) {
                    continue;
                }
                Optional<BlockSample> sample = boundedSample(
                        sampleAt, neighbour, samplesUsed);
                if (samplesUsed[0] > MAX_HULL_SAMPLES) {
                    findings.add(finding(ShipLintSeverity.WARN, "survivability.hull_budget",
                            "outer-hull point samples capped at " + MAX_HULL_SAMPLES,
                            null));
                    return;
                }
                besideOuterFace = sample.isPresent() && sample.get().solid();
            }
            allBesideOuterFace &= besideOuterFace;
        }
        if (allBesideOuterFace) {
            findings.add(finding(ShipLintSeverity.FAIL,
                    "survivability.outer_hull_cluster",
                    "all critical units touch a solid ship-local outer extent face",
                    critical.get(0).placement().cell()));
            return;
        }
        for (ComponentRecord record : critical) {
            BlockCell cell = record.placement().cell();
            if (onExtentFace(cell, extent)) {
                continue;
            }
            boolean protectedUnit = true;
            for (int[] face : FACES) {
                BlockCell neighbour = cell.offset(face[0], face[1], face[2]);
                if (!extent.contains(neighbour)) {
                    protectedUnit = false;
                    break;
                }
                if (view.lookup().compartmentAt(neighbour).isPresent()) {
                    continue;
                }
                Optional<BlockSample> first = boundedSample(sampleAt, neighbour, samplesUsed);
                if (samplesUsed[0] > MAX_HULL_SAMPLES) {
                    findings.add(finding(ShipLintSeverity.WARN, "survivability.hull_budget",
                            "outer-hull point samples capped at " + MAX_HULL_SAMPLES,
                            null));
                    return;
                }
                if (first.isEmpty() || !first.get().solid()) {
                    protectedUnit = false;
                    break;
                }
                // A single solid neighbour may itself be the outer skin. Probe its
                // other faces; unclassified air there cannot prove depth.
                for (int[] secondFace : FACES) {
                    if (secondFace[0] == -face[0]
                            && secondFace[1] == -face[1]
                            && secondFace[2] == -face[2]) {
                        continue;
                    }
                    BlockCell beyond = neighbour.offset(
                            secondFace[0], secondFace[1], secondFace[2]);
                    if (!extent.contains(beyond)) {
                        protectedUnit = false;
                        break;
                    }
                    if (view.lookup().compartmentAt(beyond).isPresent()) {
                        continue;
                    }
                    Optional<BlockSample> second = boundedSample(sampleAt, beyond, samplesUsed);
                    if (samplesUsed[0] > MAX_HULL_SAMPLES) {
                        findings.add(finding(ShipLintSeverity.WARN, "survivability.hull_budget",
                                "outer-hull point samples capped at " + MAX_HULL_SAMPLES,
                                null));
                        return;
                    }
                    if (second.isEmpty() || !second.get().solid()) {
                        protectedUnit = false;
                        break;
                    }
                }
                if (!protectedUnit) {
                    break;
                }
            }
            if (protectedUnit) {
                findings.add(finding(ShipLintSeverity.PASS, "survivability.hull_protected",
                        "at least one critical unit is protected from exposed hull faces",
                        null));
                return;
            }
        }
        findings.add(finding(ShipLintSeverity.WARN,
                "survivability.hull_depth_unproven",
                "no critical unit can be proved protected from exposed hull recesses"
                        + " by bounded point samples",
                null));
    }

    private static Optional<BlockSample> boundedSample(
            Function<BlockCell, Optional<BlockSample>> sampleAt,
            BlockCell cell, int[] samplesUsed) {
        if (++samplesUsed[0] > MAX_HULL_SAMPLES) {
            return Optional.empty();
        }
        return sampleAt.apply(cell);
    }

    private static boolean onExtentFace(BlockCell cell, BlockRegion extent) {
        return cell.x() == extent.min().x() || cell.x() == extent.max().x()
                || cell.y() == extent.min().y() || cell.y() == extent.max().y()
                || cell.z() == extent.min().z() || cell.z() == extent.max().z();
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message, BlockCell cell) {
        return new ShipLintFinding(severity, code, message, Optional.ofNullable(cell));
    }
}
