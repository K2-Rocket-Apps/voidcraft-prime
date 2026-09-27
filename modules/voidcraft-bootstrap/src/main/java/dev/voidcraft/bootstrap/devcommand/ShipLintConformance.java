package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/** Exact ADR-0003 ship-class comparison over already counted, published summaries. */
final class ShipLintConformance {

    private static final List<String> KINDS = List.of(
            "power-network", "shield-quadrant", "thruster-group", "weapon-mount",
            "life-support-unit", "sensor-array", "reactor", "coolant-loop",
            "bulkhead-controller");
    private static final Map<String, String> MISSING_IDENTITIES = Map.of(
            "class.system.thruster-group",
            "propulsion publishes actuators but no canonical runtime identity for a"
                    + " thruster group",
            "class.system.coolant-loop",
            "reactor thermal state publishes coolant quantities but no coolant-loop"
                    + " runtime identity",
            "class.system.bulkhead-controller",
            "door and airlock state publish no bulkhead-controller runtime identity");

    /*
     * The runtime dev command cannot read files in the repository when installed on a server.
     * The test compares every value here against the canonical ADR-0003 machine-readable spec.
     */
    private static final Map<String, Target> TARGETS = Map.of(
            "ship-patrol", new Target(25_000, 150, 30, Map.of(
                    "power-network", 2, "shield-quadrant", 6, "thruster-group", 4,
                    "weapon-mount", 4, "life-support-unit", 2, "sensor-array", 2,
                    "reactor", 1, "coolant-loop", 1, "bulkhead-controller", 2)),
            "ship-capital", new Target(250_000, 1_500, 300, Map.of(
                    "power-network", 12, "shield-quadrant", 6, "thruster-group", 16,
                    "weapon-mount", 32, "life-support-unit", 24, "sensor-array", 6,
                    "reactor", 2, "coolant-loop", 8, "bulkhead-controller", 14)),
            "ship-mega", new Target(1_000_000, 6_000, 1_200, Map.of(
                    "power-network", 40, "shield-quadrant", 6, "thruster-group", 48,
                    "weapon-mount", 96, "life-support-unit", 96, "sensor-array", 12,
                    "reactor", 4, "coolant-loop", 32, "bulkhead-controller", 66)));

    private ShipLintConformance() {
    }

    /** A missing measurement is explicit WARN, never a guessed zero. */
    static List<ShipLintFinding> check(
            String shipClass,
            OptionalInt authoredBlocks,
            int componentCount,
            int compartmentCount,
            Map<String, Integer> observedSystemKinds) {
        return check(shipClass, authoredBlocks, componentCount,
                OptionalInt.of(compartmentCount), observedSystemKinds);
    }

    static List<ShipLintFinding> check(
            String shipClass,
            OptionalInt authoredBlocks,
            int componentCount,
            OptionalInt compartmentCount,
            Map<String, Integer> observedSystemKinds) {
        Objects.requireNonNull(shipClass, "shipClass");
        Objects.requireNonNull(authoredBlocks, "authoredBlocks");
        Objects.requireNonNull(observedSystemKinds, "observedSystemKinds");
        Target target = TARGETS.get(shipClass);
        if (target == null) {
            return List.of(finding(ShipLintSeverity.WARN, "class.unknown",
                    "unknown ADR-0003 ship class " + shipClass + "; choose ship-patrol,"
                            + " ship-capital, or ship-mega"));
        }
        List<ShipLintFinding> findings = new ArrayList<>();
        findings.add(compare("class.blocks", "authored blocks", target.blocks(),
                authoredBlocks.isPresent() ? Optional.of(authoredBlocks.getAsInt())
                        : Optional.empty()));
        findings.add(compare("class.components", "components", target.components(),
                Optional.of(componentCount)));
        findings.add(compare("class.compartments", "compartments", target.compartments(),
                compartmentCount.isPresent()
                        ? Optional.of(compartmentCount.getAsInt()) : Optional.empty()));
        for (String kind : KINDS) {
            findings.add(compare("class.system." + kind, kind + " systems",
                    target.systemKinds().get(kind),
                    Optional.ofNullable(observedSystemKinds.get(kind))));
        }
        return List.copyOf(findings);
    }

    static Target targetFor(String shipClass) {
        return TARGETS.get(shipClass);
    }

    private static ShipLintFinding compare(
            String code, String name, int expected, Optional<Integer> actual) {
        String target = format(expected);
        if (actual.isEmpty()) {
            String identityGap = MISSING_IDENTITIES.get(code);
            if (identityGap != null) {
                return finding(ShipLintSeverity.WARN, code,
                        name + " unavailable: " + identityGap + "; ADR-0003 target "
                                + target + " cannot be checked (follow-up #245)");
            }
            return finding(ShipLintSeverity.WARN, code,
                    name + " not published; ADR-0003 target " + target + " cannot be checked");
        }
        if (actual.get() == expected) {
            return finding(ShipLintSeverity.PASS, code,
                    name + " match ADR-0003 target " + target);
        }
        return finding(ShipLintSeverity.FAIL, code,
                name + " expected " + target + " for ADR-0003 class; found "
                        + format(actual.get()));
    }

    private static String format(int number) {
        return String.format(Locale.ROOT, "%,d", number);
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message) {
        return new ShipLintFinding(severity, code, message, Optional.empty());
    }

    record Target(int blocks, int components, int compartments, Map<String, Integer> systemKinds) {
        Target {
            systemKinds = Map.copyOf(systemKinds);
        }
    }
}
