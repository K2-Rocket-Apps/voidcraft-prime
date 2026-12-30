package dev.voidcraft.application.profile;

import dev.voidcraft.contract.profile.TickSummary;

/** Aggregate-only read model. Read from the server thread. */
@FunctionalInterface
public interface ProfileQuery {
    TickSummary summary();
}
