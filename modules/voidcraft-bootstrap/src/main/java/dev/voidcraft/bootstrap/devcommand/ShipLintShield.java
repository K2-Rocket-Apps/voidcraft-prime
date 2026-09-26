package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Read-only shield coverage and power-attachment checks over published views. */
final class ShipLintShield {

    private static final int MAX_EMITTERS = 4_096;
    private static final int MAX_FINDINGS = 128;

    private ShipLintShield() {
    }

    static List<ShipLintFinding> check(
            ShieldBankSnapshot bank,
            List<ComponentRecord> components,
            PowerPublishedView power) {
        return check(bank, components, Optional.of(power));
    }

    static List<ShipLintFinding> check(
            ShieldBankSnapshot bank,
            List<ComponentRecord> components,
            Optional<PowerPublishedView> power) {
        Objects.requireNonNull(bank, "bank");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(power, "power");
        Map<ComponentKey, ComponentRecord> byKey = new HashMap<>();
        for (ComponentRecord record : components) {
            byKey.put(record.key(), record);
        }
        int associations = 0;
        for (ShieldRegion region : ShieldRegion.values()) {
            associations += bank.region(region).emitters().size();
        }
        if (associations > MAX_EMITTERS || components.size() > MAX_EMITTERS * 2) {
            return List.of(finding(ShipLintSeverity.WARN, "shield.budget",
                    "shield associations exceed bounded lint budget of " + MAX_EMITTERS,
                    null));
        }

        List<ShipLintFinding> findings = new ArrayList<>();
        List<PowerAttachedLoad> loads = new ArrayList<>();
        EnumMap<ShieldRegion, Integer> operational = new EnumMap<>(ShieldRegion.class);
        int omitted = 0;
        int max = 0;
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.region(region);
            int live = 0;
            for (ComponentKey key : state.emitters()) {
                ComponentRecord record = byKey.get(key);
                if (record == null) {
                    omitted += add(findings, finding(ShipLintSeverity.FAIL,
                            "shield.emitter_missing",
                            "region " + region + " refers to missing emitter " + key,
                            faceCell(bank.geometry(), region)));
                    continue;
                }
                if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                        || record.operatingState() == ComponentOperatingState.DESTROYED) {
                    omitted += add(findings, finding(ShipLintSeverity.FAIL,
                            "shield.emitter_inoperative",
                            "region " + region + " emitter " + key + " cannot operate",
                            record.placement().cell()));
                    continue;
                }
                live++;
                loads.add(new PowerAttachedLoad(key, record.placement().cell(), 1,
                        PowerPriority.NORMAL));
            }
            operational.put(region, live);
            max = Math.max(max, live);
            if (live == 0) {
                omitted += add(findings, finding(ShipLintSeverity.FAIL, "shield.region_bare",
                        "region " + region + " has no operational emitter",
                        faceCell(bank.geometry(), region)));
            }
        }
        if (max > 0) {
            for (ShieldRegion region : ShieldRegion.values()) {
                int count = operational.get(region);
                if (count > 0 && count < max) {
                    omitted += add(findings, finding(ShipLintSeverity.FAIL,
                            "shield.region_imbalanced",
                            "region " + region + " has " + count + " operational emitters;"
                                    + " strongest region has " + max,
                            faceCell(bank.geometry(), region)));
                }
            }
        }
        boolean regionsReady = max > 0;
        for (int count : operational.values()) {
            regionsReady &= count == max;
        }
        if (regionsReady) {
            omitted += add(findings, finding(ShipLintSeverity.PASS,
                    "shield.regions_ready", "all six regions have balanced emitters", null));
        }

        if (power.isEmpty() || power.get().dirty() || !power.get().ownershipValid()) {
            omitted += add(findings, finding(ShipLintSeverity.WARN,
                    "shield.power_unpublished",
                    "power topology is dirty or ownership-invalid; emitter adjacency unknown",
                    null));
        } else if (!loads.isEmpty()) {
            // Query the same allocator P5 uses, including its face-attachment rule. One watt per
            // emitter is enough to distinguish an unattached component from a merely busy trunk.
            PowerAllocationView allocation = PowerAllocator.allocate(power.orElseThrow(),
                    Map.of(), Map.of(),
                    Map.of(), loads);
            int isolated = 0;
            for (PowerAttachedLoad load : loads) {
                PowerConsumerShare share = allocation.attached().get(load.key());
                if (share == null || share.reason() == PowerShedReason.ISOLATED) {
                    isolated++;
                    omitted += add(findings, finding(ShipLintSeverity.FAIL,
                            "shield.emitter_unpowered",
                            "shield emitter " + load.key()
                                    + " is not face-adjacent to a conducting power node",
                            load.cell()));
                }
            }
            if (isolated == 0) {
                omitted += add(findings, finding(ShipLintSeverity.PASS,
                        "shield.emitters_power_adjacent",
                        "all operational emitters attach to the published power graph", null));
            }
        }
        if (omitted > 0) {
            findings.add(finding(ShipLintSeverity.WARN, "shield.findings_omitted",
                    omitted + " additional shield findings omitted by report limit", null));
        }
        return List.copyOf(findings);
    }

    private static BlockCell faceCell(ShieldFieldGeometry geometry, ShieldRegion region) {
        ModelPoint origin = geometry.origin();
        ModelVector half = geometry.halfExtents();
        return new BlockCell(
                (int) Math.floor(origin.x() + region.outwardAxis().x() * half.x()),
                (int) Math.floor(origin.y() + region.outwardAxis().y() * half.y()),
                (int) Math.floor(origin.z() + region.outwardAxis().z() * half.z()));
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
