package dev.voidcraft.model.repair;

/** A stable, server-minted repair work-order identity. */
public record RepairTaskId(long value) {

    public RepairTaskId {
        if (value <= 0L) {
            throw new IllegalArgumentException("repair task id must be positive");
        }
    }
}
