package dev.voidcraft.model.condition;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * One ship's condition: the single server-side answer to "how is this ship" that every Voidcraft
 * surface shows (ADR-0068).
 *
 * <p>The level is not a separate judgement. It is the worst of the causes, each clamped into its
 * kind's range exactly as {@code ShipAlertBook} clamps a held condition, so the ship-alert channel's
 * condition, the bridge readout's level, the console lights and the console arrays are the same
 * number by construction rather than by agreement.
 *
 * @param ship the ship
 * @param computedAt the tick this condition was derived on
 * @param level the worst cause's clamped level; {@link AlertLevel#NOMINAL} exactly when there is none
 * @param causes every condition true of the ship, at most {@link #MAX_CAUSES}
 * @param unpowered intact equipment the allocation did not feed, at most {@link #MAX_UNPOWERED}
 * @param unpoweredOmitted how many further unfed pieces of equipment were counted and not listed
 */
public record ShipCondition(
        ShipKey ship,
        long computedAt,
        AlertLevel level,
        List<ShipAlertCondition> causes,
        List<UnpoweredSystem> unpowered,
        int unpoweredOmitted) {

    /** The most causes one condition carries; past it, a kind's book counts rather than keeps. */
    public static final int MAX_CAUSES = 1_024;

    /** The most unfed pieces of equipment listed by name. */
    public static final int MAX_UNPOWERED = 16;

    public ShipCondition {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(level, "level");
        causes = List.copyOf(Objects.requireNonNull(causes, "causes"));
        unpowered = List.copyOf(Objects.requireNonNull(unpowered, "unpowered"));
        if (causes.size() > MAX_CAUSES) {
            throw new IllegalArgumentException("a condition carries at most " + MAX_CAUSES + " causes");
        }
        if (unpowered.size() > MAX_UNPOWERED || unpoweredOmitted < 0) {
            throw new IllegalArgumentException("unpowered equipment is bounded and its overflow counted");
        }
        if (level != levelOf(causes)) {
            throw new IllegalArgumentException("the ship's level must be its worst cause's clamped level");
        }
    }

    /**
     * A ship with nothing wrong.
     *
     * @param ship the ship
     * @param tick the derivation tick
     * @return a nominal condition
     */
    public static ShipCondition nominal(ShipKey ship, long tick) {
        return new ShipCondition(ship, tick, AlertLevel.NOMINAL, List.of(), List.of(), 0);
    }

    /**
     * The level a set of causes amounts to: the worst, each clamped into its kind's range.
     *
     * @param causes the causes
     * @return their level, nominal when there are none
     */
    /**
     * The level without ADR-0180's heat and radiation warnings, for gates that refuse on damage: a ship in the sun
     * must be able to flee it.
     *
     * @param causes the ship's causes
     * @return the worst level of everything else
     */
    public static AlertLevel levelIgnoringEnvironment(List<ShipAlertCondition> causes) {
        return levelOf(causes.stream()
                .filter(cause -> cause.kind() != ShipAlertKind.HULL_HEAT
                        && cause.kind() != ShipAlertKind.RADIATION_EXPOSURE
                        && cause.kind() != ShipAlertKind.SOLAR_FLARE)
                .toList());
    }

    public static AlertLevel levelOf(List<ShipAlertCondition> causes) {
        AlertLevel worst = AlertLevel.NOMINAL;
        for (ShipAlertCondition cause : causes) {
            AlertLevel level = cause.kind().clamp(cause.level());
            if (level.compareTo(worst) > 0) {
                worst = level;
            }
        }
        return worst;
    }

    /**
     * Whether any cause of a kind holds.
     *
     * @param kind the kind
     * @return true when at least one cause is of it
     */
    public boolean has(ShipAlertKind kind) {
        Objects.requireNonNull(kind, "kind");
        for (ShipAlertCondition cause : causes) {
            if (cause.kind() == kind) {
                return true;
            }
        }
        return false;
    }

    /**
     * The worst clamped level among one kind's causes.
     *
     * @param kind the kind
     * @return its level, nominal when it holds no cause
     */
    public AlertLevel levelOf(ShipAlertKind kind) {
        Objects.requireNonNull(kind, "kind");
        AlertLevel worst = AlertLevel.NOMINAL;
        for (ShipAlertCondition cause : causes) {
            if (cause.kind() == kind && kind.clamp(cause.level()).compareTo(worst) > 0) {
                worst = kind.clamp(cause.level());
            }
        }
        return worst;
    }

    /**
     * How many causes of one kind hold.
     *
     * @param kind the kind
     * @return the count
     */
    public int count(ShipAlertKind kind) {
        Objects.requireNonNull(kind, "kind");
        int count = 0;
        for (ShipAlertCondition cause : causes) {
            if (cause.kind() == kind) {
                count++;
            }
        }
        return count;
    }
}
