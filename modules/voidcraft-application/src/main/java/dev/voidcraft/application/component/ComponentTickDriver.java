package dev.voidcraft.application.component;

import dev.voidcraft.domain.component.DiscoveryTickResult;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** Applies the configured P2 discovery and P8 ownership budgets without naming a game runtime. */
@CalledOn(ThreadRole.GAME)
public final class ComponentTickDriver {

    private final IncrementalComponentDiscovery discovery;
    private final int discoveryCellBudget;
    private final int ownershipComponentBudget;

    public ComponentTickDriver(
            IncrementalComponentDiscovery discovery,
            int discoveryCellBudget,
            int ownershipComponentBudget) {
        this.discovery = Objects.requireNonNull(discovery, "discovery");
        if (discoveryCellBudget < 1 || ownershipComponentBudget < 1) {
            throw new IllegalArgumentException("component tick budgets must be positive");
        }
        this.discoveryCellBudget = discoveryCellBudget;
        this.ownershipComponentBudget = ownershipComponentBudget;
    }

    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public DiscoveryTickResult applyStructureEvents(TickStamp tick) {
        return discovery.processDiscovery(Objects.requireNonNull(tick, "tick"), discoveryCellBudget);
    }

    /** Retires topology publications after this tick's direct structural consumers have run. */
    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public int acknowledgePublishedInvalidations() {
        return discovery.acknowledgePublishedInvalidations();
    }

    @CalledIn(TickPhase.P8_COMMIT)
    public DiscoveryTickResult commitOwnership(TickStamp tick) {
        return discovery.processOwnership(
                Objects.requireNonNull(tick, "tick"), ownershipComponentBudget);
    }
}
