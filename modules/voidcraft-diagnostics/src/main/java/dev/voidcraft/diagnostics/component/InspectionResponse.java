package dev.voidcraft.diagnostics.component;

import java.util.Objects;
import java.util.Optional;

/** A permissioned diagnostic value or a state-independent named refusal. */
public record InspectionResponse<T>(Optional<T> value, Optional<InspectionRefusal> refusal) {

    public InspectionResponse {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(refusal, "refusal");
        if (value.isPresent() == refusal.isPresent()) {
            throw new IllegalArgumentException("an inspection response has exactly one of value or refusal");
        }
    }

    public static <T> InspectionResponse<T> allowed(T value) {
        return new InspectionResponse<>(Optional.of(Objects.requireNonNull(value, "value")), Optional.empty());
    }

    public static <T> InspectionResponse<T> refused(InspectionRefusal refusal) {
        return new InspectionResponse<>(Optional.empty(), Optional.of(Objects.requireNonNull(refusal, "refusal")));
    }
}
