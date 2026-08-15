package dev.voidcraft.model.station;

import java.util.List;

/**
 * The command kinds Issue #18 registers, each with a handler that really runs.
 *
 * <p>Three, not twelve. ADR-0002 Decision D5 records that three earlier revisions declared twelve
 * kinds, implemented one, and acknowledged the other eleven {@code APPLIED} — "a fake success path
 * AGENTS.md prohibits outright". Between them these three exercise the whole pipeline: two
 * idempotent desired-state kinds that coalesce, one action kind that does not, both a
 * component-targeted and an untargeted shape, and two different consuming subsystems.
 *
 * <p>The remaining operator surface — shields, weapons, sensors, navigation, and Captain orders —
 * arrives with its own handler in its own issue, through {@link CommandDomain}'s declared
 * extension points. A domain with no kind registered grants nothing.
 */
public final class StationCommandKinds {

    /** Helm stick and assists. Desired state: a newer stick supersedes an older one. */
    public static final StationCommandKind HELM_SET_INTENT = new StationCommandKind(
            "voidcraft", "helm.set_intent", CommandDomain.FLIGHT, CommandDisposition.DESIRED_STATE);

    /** A consumer's shedding band. Desired state, per ADR-0002's own example list. */
    public static final StationCommandKind POWER_SET_PRIORITY = new StationCommandKind(
            "voidcraft", "power.set_priority", CommandDomain.POWER, CommandDisposition.DESIRED_STATE);

    /** A breaker throw. An action: losing one of two throws is not losing one of two throttles. */
    public static final StationCommandKind POWER_REQUEST_BREAKER = new StationCommandKind(
            "voidcraft", "power.request_breaker", CommandDomain.POWER, CommandDisposition.ACTION);

    private StationCommandKinds() {
    }

    /**
     * The kinds this issue ships.
     *
     * @return the registered kinds
     */
    public static List<StationCommandKind> registered() {
        return List.of(HELM_SET_INTENT, POWER_SET_PRIORITY, POWER_REQUEST_BREAKER);
    }
}
