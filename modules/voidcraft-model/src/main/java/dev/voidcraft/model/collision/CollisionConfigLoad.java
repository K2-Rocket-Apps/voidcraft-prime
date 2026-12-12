package dev.voidcraft.model.collision;

import dev.voidcraft.model.gravity.DamperRatings;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What loading the collision configuration produced, and where each value came from (Issue #660 scope 6). The
 * configuration is always usable: whenever the file or the override could not be trusted it is
 * {@link CollisionConfig#OFF}, never "on".
 *
 * @param config the effective configuration
 * @param outcome how it was obtained
 * @param detail the file path, the override, or the reason the file was refused
 * @param fileKeys the settings the file named; every other value is a default
 */
public record CollisionConfigLoad(CollisionConfig config, Outcome outcome, String detail, Set<String> fileKeys) {

    /** How the configuration was obtained. */
    public enum Outcome {
        /** No file: the defaults, with every gate off. */
        NO_FILE,
        /** The file was read. */
        FILE,
        /** {@code -Dvoidcraft.collision} switched collisions off. */
        KILL_SWITCH,
        /** The file was unreadable, corrupt, too large, or from a newer build: collisions are off. */
        REFUSED
    }

    public CollisionConfigLoad {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(detail, "detail");
        fileKeys = Set.copyOf(fileKeys);
    }

    /** @return the one boot line: whether collisions can act, the gates that are on, and why */
    public String bootLine() {
        String gates = config.gates().isEmpty() ? "none"
                : String.join(", ", config.gates().stream().map(CollisionGate::key).sorted().toList());
        String calibration = config.calibration().map(c -> "calibration v" + c.version())
                .orElse("no calibration (conversion refuses)");
        return "Collisions: " + (config.anyGateOn() ? "ON" : "OFF") + "; gates on: " + gates + "; " + calibration
                + "; " + switch (outcome) {
                    case NO_FILE -> "no " + CollisionConfigFiles.FILE + ", defaults";
                    case FILE -> "read " + detail;
                    case KILL_SWITCH -> detail;
                    case REFUSED -> detail;
                };
    }

    /** @return the effective values, one per line, each with where it came from */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        lines.add("collision config: " + bootLine());
        for (CollisionGate gate : CollisionGate.values()) {
            lines.add("gate." + gate.key() + " = " + (config.gates().contains(gate) ? "on" : "off")
                    + origin("gate." + gate.key()) + (CollisionGate.IMPLEMENTED.contains(gate) ? ""
                            : "  [not implemented: " + gate.owner() + "]"));
        }
        for (CollisionDimension dimension : CollisionDimension.values()) {
            lines.add("dimension." + dimension.key() + " = "
                    + (config.dimensions().contains(dimension) ? "on" : "off")
                    + origin("dimension." + dimension.key()));
        }
        CollisionCaps caps = config.caps();
        lines.add("caps.max_joules_per_episode = " + caps.maxJoulesPerEpisode() + origin("caps.max_joules_per_episode")
                + " (ceiling " + CollisionCaps.JOULES_CEILING + ")");
        lines.add("caps.max_cells_per_patch = " + caps.maxCellsPerPatch() + origin("caps.max_cells_per_patch")
                + " (ceiling " + CollisionCaps.CELLS_CEILING + ")");
        lines.add("caps.max_pending_per_ship = " + caps.maxPendingEpisodesPerShip()
                + origin("caps.max_pending_per_ship") + " (ceiling " + CollisionCaps.PER_SHIP_CEILING + ")");
        lines.add("caps.max_pending_server = " + caps.maxPendingEpisodesServer() + origin("caps.max_pending_server")
                + " (ceiling " + CollisionCaps.SERVER_CEILING + ")");
        lines.add("caps.max_impact_speed = " + caps.maxImpactSpeed() + " m/s" + origin("caps.max_impact_speed")
                + " (ceiling " + CollisionCaps.SPEED_CEILING + ")");
        lines.add("caps.shock_permille = " + caps.shockPermille() + origin("caps.shock_permille")
                + " (ceiling " + CollisionCaps.SHOCK_CEILING + ")");
        DamperRatings dampers = config.dampers();
        lines.add("damper.standard_acceleration = " + dampers.standardAcceleration() + " m/s^2"
                + origin("damper.standard_acceleration") + " (floor " + DamperRatings.ORDINARY_FLIGHT_FLOOR + ")");
        lines.add("damper.capital_acceleration = " + dampers.capitalAcceleration() + " m/s^2"
                + origin("damper.capital_acceleration") + " (floor " + DamperRatings.ORDINARY_FLIGHT_FLOOR + ")");
        lines.add("damper.standard_pulse = " + dampers.standardPulse() + " m/s" + origin("damper.standard_pulse"));
        lines.add("damper.capital_pulse = " + dampers.capitalPulse() + " m/s" + origin("damper.capital_pulse"));
        lines.add("damper.recovery_permille = " + dampers.recoveryPermillePerSecond() + " a second"
                + origin("damper.recovery_permille"));
        lines.add("damper.transient_joules = " + dampers.transientJoulesPerMetrePerSecond() + " J per m/s"
                + origin("damper.transient_joules"));
        lines.add(config.calibration().map(c -> "calibration = v" + c.version() + ": " + c.euPerRate() + " EU per "
                + c.joulesPerRate() + " J, at most " + c.maxEuPerConversion() + " EU per conversion"
                + origin("calibration.eu_per_rate")).orElse("calibration = none (default): conversion refuses"));
        return List.copyOf(lines);
    }

    private String origin(String key) {
        return switch (outcome) {
            case KILL_SWITCH -> " (" + detail + ")";
            case REFUSED -> " (file refused: collisions off)";
            default -> fileKeys.contains(key) ? " (file)" : " (default)";
        };
    }
}
