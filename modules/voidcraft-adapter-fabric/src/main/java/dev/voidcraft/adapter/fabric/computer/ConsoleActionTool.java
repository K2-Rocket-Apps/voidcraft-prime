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
 * One ship computer action (ADR-0136 D5, ADR-0141 D2): exactly one command, submitted from the speaker's own console
 * when it holds the controls the action needs, or else from the ship's own computer seat.
 *
 * <p>The tool finds that seat from server state ({@link ComputerSeat#of}); when it is the computer's and lacks the
 * controls, it takes the console that gives them ({@link ControlTaking}), as part of the order. It renames a contact
 * token from the picture the model read to the acting seat's own, asks its {@link Planner} what to submit, and submits
 * it.
 * It holds no authority of its own: stages 5 to 10 decide every request against the seat's role, claims and lease,
 * exactly as they decide a crew member's own key.
 */
final class ConsoleActionTool implements ComputerTool {

    /** What a tool asks for, from validated arguments. */
    sealed interface Plan permits Plan.Submit, Plan.Sequence, Plan.Engage, Plan.Refuse {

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
         * Several envelopes from the same seat, in order, as a crew member presses one key after another: one order
         * a small model can give in one call. The pipeline drains them in sequence; the last one's answer is the
         * reply, and a step refused at submit stops the rest.
         *
         * @param steps the envelopes, in order, at least one
         */
        record Sequence(java.util.List<Submit> steps) implements Plan {

            public Sequence {
                steps = java.util.List.copyOf(steps);
                if (steps.isEmpty()) {
                    throw new IllegalArgumentException("a sequence has at least one step");
                }
            }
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

    /**
     * What this tool would submit for already-validated arguments, without a seat: for tests of the catalog.
     *
     * @param context the arguments and the ship
     * @return the plan
     */
    Plan plan(Context context) {
        return planner.plan(context);
    }

    @Override
    public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
        Optional<ComputerSeat> found = ComputerSeat.of(caller, descriptor.anyOf(), tick);
        if (found.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, caller.seatless().isEmpty()
                    ? "The ship's computer has no seat to act from right now." : caller.seatless());
        }
        ComputerSeat seat = found.get();
        Optional<BridgeStatusSource> status = BridgeStationBridge.statusSource();
        if (status.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, "The ship's systems are not running right now.");
        }
        Optional<JsonValue.Obj> forSeat = ControlTaking.forSeat(arguments, caller.seat(), seat, status.get());
        if (forSeat.isEmpty()) {
            return done(LumenToolStatus.REFUSED, "The console carrying this out does not hold that contact on its own"
                    + " sensors, so it cannot act on it. Read sensor_contacts again and use a contact it shows.");
        }
        // Every check an order can fail comes before the computer takes a console for it: a refused order must leave
        // the crew's consoles, the ship's automation and any course flown through them as they were.
        Plan plan;
        try {
            plan = planner.plan(new Context(caller, forSeat.get(), seat.ship(), status.get()));
        } catch (IllegalArgumentException | ArithmeticException outOfRange) {
            return done(LumenToolStatus.INVALID_ARGUMENTS, String.valueOf(outOfRange.getMessage()));
        }
        if (plan instanceof Plan.Refuse refuse) {
            return done(LumenToolStatus.REFUSED, refuse.explanation());
        }
        if (plan instanceof Plan.Engage engage) {
            if (seat.engageRunning() == engage.engage()) {
                return done(LumenToolStatus.REFUSED, engage.engage() ? "ENGAGE ALL is already running."
                        : "ENGAGE ALL is not running.");
            }
            if (engage.engage() && engage.rules() == dev.voidcraft.model.automation.EngagementRules.PURSUIT
                    && !seat.designates()) {
                return done(LumenToolStatus.REFUSED, "A pursuit needs a designated target first.");
            }
        }
        String note = "";
        if (seat.computer()) {
            ControlTaking.Taken taken = ControlTaking.forOrder(caller, seat, descriptor.anyOf(), tick);
            if (taken.refusal().isPresent()) {
                return done(LumenToolStatus.UNAVAILABLE, taken.refusal().get());
            }
            note = taken.note();
        }
        Optional<CommandAcknowledgement> ack;
        if (plan instanceof Plan.Submit submit) {
            ack = seat.submit(submit.kind(), submit.target(), submit.payload());
        } else if (plan instanceof Plan.Sequence sequence) {
            ack = Optional.empty();
            for (Plan.Submit step : sequence.steps()) {
                ack = seat.submit(step.kind(), step.target(), step.payload());
                if (ack.isEmpty() || ack.get().status() == CommandStatus.REJECTED
                        || ack.get().status() == CommandStatus.SUPERSEDED) {
                    break;
                }
            }
        } else {
            Plan.Engage engage = (Plan.Engage) plan;
            if (!engage.engage() && !seat.engageRunning()) {
                // ENGAGE ALL held Tactical, and taking that console from it stood it down: that was the order.
                return new ToolReply.Done(LumenToolResult.ok(JsonValue.object().put("asked", arguments)
                        .put("result", "ENGAGE ALL has stood down.").put("computer", note).build()));
            }
            ack = seat.engage(engage.engage(), engage.rules());
        }
        return answer(ack, arguments, note);
    }

    /**
     * The pipeline's answer as a tool reply: a refusal at submit is final; anything accepted waits on the drain.
     *
     * @param ack the submit-time answer, empty when the seat had no live session
     * @param arguments what was asked
     * @return the reply
     */
    static ToolReply answer(Optional<CommandAcknowledgement> ack, JsonValue.Obj arguments) {
        return answer(ack, arguments, "");
    }

    /**
     * The pipeline's answer as a tool reply, with what the computer did first to carry it out.
     *
     * @param ack the submit-time answer, empty when the seat had no live session
     * @param arguments what was asked
     * @param note what the computer did first, empty when nothing
     * @return the reply
     */
    static ToolReply answer(Optional<CommandAcknowledgement> ack, JsonValue.Obj arguments, String note) {
        if (ack.isEmpty()) {
            return done(LumenToolStatus.UNAVAILABLE, "The seat carrying this out has no live session any more; ask"
                    + " again.");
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
        return new ToolReply.Pending(answer.session(), answer.sequence(), arguments, note);
    }

    static ToolReply done(LumenToolStatus status, String explanation) {
        return new ToolReply.Done(LumenToolResult.of(status, explanation));
    }
}
