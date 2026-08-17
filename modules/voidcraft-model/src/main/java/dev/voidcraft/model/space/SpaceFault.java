package dev.voidcraft.model.space;

import dev.voidcraft.model.fault.FaultClass;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable space-topology failure.
 *
 * @param code what went wrong
 * @param detail the key, index, or id it went wrong for, empty when the call named none
 */
public record SpaceFault(SpaceFaultCode code, Optional<String> detail) {

    public SpaceFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }

    /**
     * A fault about a particular subject.
     *
     * @param code what went wrong
     * @param detail the subject, rendered for a log line
     * @return the fault
     */
    public static SpaceFault of(SpaceFaultCode code, String detail) {
        return new SpaceFault(code, Optional.of(Objects.requireNonNull(detail, "detail")));
    }

    /**
     * A fault about no particular subject.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static SpaceFault of(SpaceFaultCode code) {
        return new SpaceFault(code, Optional.empty());
    }

    /**
     * How this fault must be handled, taken from its code so the two can never disagree.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return code.faultClass();
    }
}
