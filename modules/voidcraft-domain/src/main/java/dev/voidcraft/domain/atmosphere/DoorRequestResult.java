package dev.voidcraft.domain.atmosphere;

import java.util.Objects;
import java.util.Optional;

/** Accepted P3 door request or its named refusal. */
public record DoorRequestResult(Optional<DoorRequestFault> fault) {

    public DoorRequestResult {
        Objects.requireNonNull(fault, "fault");
    }

    public static DoorRequestResult accepted() {
        return new DoorRequestResult(Optional.empty());
    }

    public static DoorRequestResult refused(DoorRequestFault fault) {
        return new DoorRequestResult(Optional.of(Objects.requireNonNull(fault, "fault")));
    }

    public boolean isAccepted() {
        return fault.isEmpty();
    }
}
