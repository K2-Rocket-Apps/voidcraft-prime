package dev.voidcraft.model.repair;

import java.util.Objects;

/** A resource escrow token whose inventory adapter guarantees one consume-or-refund outcome. */
public record RepairReservation(RepairActionKey action) {

    public RepairReservation {
        Objects.requireNonNull(action, "action");
    }
}
