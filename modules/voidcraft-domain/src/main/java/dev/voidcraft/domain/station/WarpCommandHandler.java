package dev.voidcraft.domain.station;

import dev.voidcraft.domain.warp.WarpCommands;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Applies a warp order (Issue #43, ADR-0171 D4): {@code voidcraft:warp.helm} from the Helm, {@code warp.engineering}
 * from Engineering, {@code warp.command} from the Captain. The pipeline has decided who may (the kind's domain is the
 * station's role, the seat holds its lease, and the order is not a replay); the warp runtime decides what the drive
 * may do from committed state and names every refusal to the crew. Here a refusal is also folded onto the station
 * fault vocabulary, so an order that changed nothing is never acknowledged {@code APPLIED}. A seat orders only its own
 * ship. ADR-0171 Amendment 5's emergency override is one more intent on the same kinds: the Captain's
 * {@code warp.command}, or the Helm's {@code warp.helm} on a ship with nobody in the Captain's chair, decided by the
 * warp runtime after the pipeline has decided the seat, its lease and replay exactly as for every other order.
 * ADR-0185's warp factor is its own payload on the same kinds, so it is admitted the same way.
 */
@CalledOn(ThreadRole.GAME)
public final class WarpCommandHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final WarpMachine.Actor actor;
    private final Supplier<Optional<WarpCommands>> warp;

    /**
     * @param kind one of the three warp kinds
     * @param actor the role its domain stands for
     * @param warp the warp runtime, empty while it is not running
     */
    public WarpCommandHandler(StationCommandKind kind, WarpMachine.Actor actor, Supplier<Optional<WarpCommands>> warp) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.actor = Objects.requireNonNull(actor, "actor");
        this.warp = Objects.requireNonNull(warp, "warp");
        if (!kind.equals(StationCommandKinds.WARP_HELM) && !kind.equals(StationCommandKinds.WARP_ENGINEERING)
                && !kind.equals(StationCommandKinds.WARP_COMMAND)) {
            throw new IllegalArgumentException("not a warp kind: " + kind);
        }
    }

    /**
     * The three handlers a bus registers.
     *
     * @param warp the warp runtime, empty while it is not running
     * @return the Helm's, Engineering's and the Captain's
     */
    public static java.util.List<WarpCommandHandler> all(Supplier<Optional<WarpCommands>> warp) {
        return java.util.List.of(new WarpCommandHandler(StationCommandKinds.WARP_HELM, WarpMachine.Actor.HELM, warp),
                new WarpCommandHandler(StationCommandKinds.WARP_ENGINEERING, WarpMachine.Actor.ENGINEERING, warp),
                new WarpCommandHandler(StationCommandKinds.WARP_COMMAND, WarpMachine.Actor.CAPTAIN, warp));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return (payload instanceof CommandPayload.WarpPayload || payload instanceof CommandPayload.WarpFactorPayload)
                && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        if (!command.envelope().ship().ship().equals(command.session().ship())) {
            return Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<WarpCommands> runtime = warp.get();
        if (runtime.isEmpty()) {
            return Optional.of(fault(command, StationFaultCode.COMPONENT_UNAVAILABLE));
        }
        CommandPayload payload = command.envelope().payload();
        Refusal refusal = payload instanceof CommandPayload.WarpFactorPayload factor
                ? runtime.get().factor(command.envelope().ship(), factor.factor(), actor, command.tick())
                : runtime.get().command(command.envelope().ship(), ((CommandPayload.WarpPayload) payload).intent(),
                        actor, command.tick());
        return refusal == Refusal.NONE ? Optional.empty() : Optional.of(fault(command, codeOf(refusal)));
    }

    /**
     * @param refusal a named refusal
     * @return the station fault it is folded onto; the name itself reaches the crew from the runtime
     */
    public static StationFaultCode codeOf(Refusal refusal) {
        return switch (refusal) {
            case NONE -> throw new IllegalArgumentException("an accepted order has no fault");
            case NOT_AUTHORISED -> StationFaultCode.NO_PERMISSION;
            case BUSY, COOLDOWN, TOO_LATE -> StationFaultCode.LIFECYCLE_BUSY;
            case NO_ROUTE, ROUTE_STALE, NO_WARP_LEG, DESTINATION_UNAVAILABLE, NOTHING_TO_RESUME, NO_WARP_READING,
                    NO_INTERCEPT_ROUTE ->
                    StationFaultCode.TARGET_UNAVAILABLE;
            case ROUTE_SUPERSEDED -> StationFaultCode.SUPERSEDED;
            case INSUFFICIENT_POWER, NOT_CHARGED -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case DISABLED, UNAVAILABLE, NO_DRIVE, COIL_DAMAGED, CORE_OFFLINE, NAVIGATION_LOST, NO_FUNCTIONAL_COIL,
                    NO_DRIVE_CORE, LANE_NOT_READ, NEEDS_TRANSWARP -> StationFaultCode.COMPONENT_UNAVAILABLE;
            default -> StationFaultCode.WRONG_CONTEXT;
        };
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
