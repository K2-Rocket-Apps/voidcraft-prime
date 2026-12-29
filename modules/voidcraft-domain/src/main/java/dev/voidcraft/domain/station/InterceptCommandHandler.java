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
 * Applies INTERCEPT (ADR-0186), {@code voidcraft:nav.intercept}: the Helm names a field by the handle her crew's own
 * warp scanner picture showed. The pipeline has decided the seat, its Helm lease and replay; the warp runtime decides
 * the rest from committed state (that the handle is read now, that her scanner reads its lane, that her charts reach
 * its end, then her ordinary warp checks: cores, factor, power and the group) and names every refusal to the crew.
 * Here a refusal is folded onto the station fault vocabulary, as {@link WarpCommandHandler} does. A seat orders only
 * its own ship.
 */
@CalledOn(ThreadRole.GAME)
public final class InterceptCommandHandler implements StationCommandHandler {

    private final Supplier<Optional<WarpCommands>> warp;

    /** @param warp the warp runtime, empty while it is not running */
    public InterceptCommandHandler(Supplier<Optional<WarpCommands>> warp) {
        this.warp = Objects.requireNonNull(warp, "warp");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_INTERCEPT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.InterceptPayload && target instanceof CommandTarget.None;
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
        int handle = ((CommandPayload.InterceptPayload) command.envelope().payload()).handle();
        Refusal refusal = runtime.get().intercept(command.envelope().ship(), handle, WarpMachine.Actor.HELM,
                command.tick());
        return refusal == Refusal.NONE ? Optional.empty()
                : Optional.of(fault(command, WarpCommandHandler.codeOf(refusal)));
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
