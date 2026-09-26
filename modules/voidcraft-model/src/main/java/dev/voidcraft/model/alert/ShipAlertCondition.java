package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.Objects;
import java.util.Optional;

/**
 * One condition that is true of a ship right now and that the crew should be told about while it
 * stays true.
 *
 * @param kind which alert the condition raises
 * @param subject the own-ship subject it names, if the kind names one
 * @param level how severe the source says it is, clamped into the kind's range when recorded
 */
public record ShipAlertCondition(ShipAlertKind kind, Optional<ShipAlertSubject> subject, AlertLevel level) {

    public ShipAlertCondition {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(level, "level");
        if (subject.isPresent() && subject.get().type() != kind.subjectType()) {
            throw new IllegalArgumentException(kind + " cannot name a " + subject.get().type());
        }
    }
}
