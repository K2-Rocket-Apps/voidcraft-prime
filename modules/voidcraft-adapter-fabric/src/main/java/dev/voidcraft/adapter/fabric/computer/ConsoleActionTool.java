package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship computer action (ADR-0136 D4, D5; ADR-0137 D5): the caller's own seat submits exactly one command under the
 * caller's own session — the console or chair they sit at, or their shipboard link.
 *
 * <p>The tool finds the caller's seat from server state ({@link ComputerSeat#of}), checks it is the very station the
 * server resolved as the caller's seat, asks its {@link Planner} what to submit, and submits it through that seat's own
 * entry point. It holds no authority of its own: stages 5 to 10 decide every request against the seat's role, claims
 * and lease, exactly as they decide the operator's own key.
 */
final class ConsoleActionTool implements ComputerTool {

    /** What a tool asks for, from validated arguments. */
    sealed interface Plan permits Plan.Submit, Plan.Engage, Plan.Refuse {

        /**
         * One command envelope.
         *
         * @param kind the command kind
         * @param target its target
         * @param payload its payload
         */
        record Submit(StationCommandKind kind, CommandTarget target, CommandPayload payload) implements Plan {
        }

        /**
         * The Tactical ENGAGE ALL key, as it would be pressed.
         *
         * @param engage engage or stand down
         * @param rules what a new engagement may choose
         */
        record Engage(boolean engage, dev.voidcraft.model.automation.EngagementRules rules) implements Plan {
        }

        /**
         * Nothing to submit, and why.
         *
         * @param explanation for the model to relay
         */
        record Refuse(String explanation) implements Plan {
        }
    }

    /** Facts a planner may use. */
    record Context(LumenCaller caller, JsonValue.Obj arguments, ShipKey ship, BridgeStatusSource status) {
    }

    /** Turns validated arguments into the one thing to submit. */
    @FunctionalInterface
    interface Planner {
        Plan plan(Context context);
    }

    private final LumenToolDescriptor descriptor;
    private final Planner planner;

    ConsoleActionTool(LumenToolDescriptor descriptor, Planner planner) {
        this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
        this.planner = Objects.requireNonNull(planner, "planner");
    }

    @Override
    public LumenToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
        Optional<ComputerSeat> found = ComputerSeat.of(caller, tick);
        if (found.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, "The station you are seated at is not open in front of you;"
                    + " sit at its console (or in its chair), or open the ship's computer link, and ask again.");
        }
        ComputerSeat seat = found.get();
        Optional<BridgeStatusSource> status = BridgeStationBridge.statusSource();
        if (status.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, "The ship's systems are not running right now.");
        }
        Plan plan;
        try {
            plan = planner.plan(new Context(caller, arguments, seat.ship(), status.get()));
        } catch (IllegalArgumentException | ArithmeticException outOfRange) {
            return done(LumenToolStatus.INVALID_ARGUMENTS, String.valueOf(outOfRange.getMessage()));
        }
        Optional<CommandAcknowledgement> ack;
        if (plan instanceof Plan.Refuse refuse) {
            return done(LumenToolStatus.REFUSED, refuse.explanation());
        } else if (plan instanceof Plan.Submit submit) {
            ack = seat.submit(submit.kind(), submit.target(), submit.payload());
        } else {
            Plan.Engage engage = (Plan.Engage) plan;
            if (seat.engageRunning() == engage.engage()) {
                return done(LumenToolStatus.REFUSED, engage.engage() ? "ENGAGE ALL is already running."
                        : "ENGAGE ALL is not running.");
            }
            if (engage.engage() && engage.rules() == dev.voidcraft.model.automation.EngagementRules.PURSUIT
                    && !seat.designates()) {
                return done(LumenToolStatus.REFUSED, "A pursuit needs a designated target first.");
            }
            ack = seat.engage(engage.engage(), engage.rules());
        }
        return answer(ack, arguments);
    }

    /**
     * The pipeline's answer as a tool reply: a refusal at submit is final; anything accepted waits on the drain.
     *
     * @param ack the submit-time answer, empty when the seat had no live session
     * @param arguments what was asked
     * @return the reply
     */
    static ToolReply answer(Optional<CommandAcknowledgement> ack, JsonValue.Obj arguments) {
        if (ack.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, "You do not hold a live session at this station.");
        }
        CommandAcknowledgement answer = ack.get();
        if (answer.status() == CommandStatus.REJECTED || answer.status() == CommandStatus.SUPERSEDED) {
            StationFaultCode reason = answer.reason().orElse(StationFaultCode.COMPONENT_UNAVAILABLE);
            return new ToolReply.Done(new LumenToolResult(LumenToolStatus.REFUSED, JsonValue.object()
                    .put("asked", arguments)
                    .put("command", answer.kind().id())
                    .put("reason", reason.name())
                    .put("explanation", LumenExplanations.of(reason)).build()));
        }
        return new ToolReply.Pending(answer.session(), answer.sequence(), arguments);
    }

    static ToolReply done(LumenToolStatus status, String explanation) {
        return new ToolReply.Done(LumenToolResult.of(status, explanation));
    }
}
