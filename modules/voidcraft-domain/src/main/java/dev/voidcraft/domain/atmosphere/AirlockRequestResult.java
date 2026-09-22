package dev.voidcraft.domain.atmosphere;

import java.util.Objects;
import java.util.Optional;

/** Accepted P3 airlock-cycle request or its named refusal. */
public record AirlockRequestResult(Optional<AirlockRequestFault> fault) {

    public AirlockRequestResult {
        Objects.requireNonNull(fault, "fault");
    }

    public static AirlockRequestResult accepted() {
        return new AirlockRequestResult(Optional.empty());
    }

    public static AirlockRequestResult refused(AirlockRequestFault fault) {
        return new AirlockRequestResult(Optional.of(Objects.requireNonNull(fault, "fault")));
    }

    public boolean isAccepted() {
        return fault.isEmpty();
    }
}
