package dev.voidcraft.domain.station;

import dev.voidcraft.domain.warp.BubbleSlots;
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
 * Applies SLIPSTREAM (ADR-0187), {@code voidcraft:nav.slipstream}: the Helm names a field or a wake by the handle her
 * crew's own warp scanner picture showed and the side she breaks in on, or calls the chase off. The pipeline has
 * decided the seat, its Helm lease and replay; the warp runtime decides the rest from committed state, and every
 * refusal is folded onto the station fault vocabulary as {@link WarpCommandHandler} does. A seat orders only its own
 * ship.
 */
@CalledOn(ThreadRole.GAME)
public final class SlipstreamCommandHandler implements StationCommandHandler {

    private final Supplier<Optional<WarpCommands>> warp;

    /** @param warp the warp runtime, empty while it is not running */
    public SlipstreamCommandHandler(Supplier<Optional<WarpCommands>> warp) {
        this.warp = Objects.requireNonNull(warp, "warp");
    }

    /**
     * @param payload a chase order
     * @return the side it names
     */
    public static BubbleSlots.Side sideOf(CommandPayload.SlipstreamPayload payload) {
        return BubbleSlots.Side.values()[payload.side()];
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_SLIPSTREAM;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return (payload instanceof CommandPayload.SlipstreamPayload
                || payload instanceof CommandPayload.SlipstreamCancelPayload) && target instanceof CommandTarget.None;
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
        Refusal refusal = command.envelope().payload() instanceof CommandPayload.SlipstreamPayload chase
                ? runtime.get().slipstream(command.envelope().ship(), chase.handle(), sideOf(chase),
                        WarpMachine.Actor.HELM, command.tick())
                : runtime.get().cancelSlipstream(command.envelope().ship(), WarpMachine.Actor.HELM, command.tick());
        return refusal == Refusal.NONE ? Optional.empty()
                : Optional.of(fault(command, WarpCommandHandler.codeOf(refusal)));
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
