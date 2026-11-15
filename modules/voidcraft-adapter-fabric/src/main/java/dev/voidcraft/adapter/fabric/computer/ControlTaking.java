package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource;
import dev.voidcraft.application.computer.ComputerConsoles;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The ship computer takes the controls an order needs, as part of carrying it out (ADR-0141 D2).
 *
 * <p>The crew's order is the authority: the computer does not stop to ask whether it may take an unattended console,
 * any more than a crew member walks to one and asks. It takes a console nobody sits at; a console its own ENGAGE ALL or
 * kept course holds, it takes the way a crew member's key press would, standing that automation down; a console a
 * crew member attends, or the Captain has claimed, it never takes, and says who has it. Every take is one ordinary,
 * audited {@code command.claim_console} under the computer's own seat, decided by the pipeline like any other command,
 * and the claim it makes yields to the crew exactly as ADR-0137's always have.
 */
final class ControlTaking {

    /** The contact argument every targeting tool takes. */
    static final String CONTACT_TOKEN = "contact_token";

    /**
     * What taking the controls came to.
     *
     * @param refusal why the computer cannot take them, in words for the speaker, when it cannot
     * @param note what it did, in words the answer carries, empty when it held them already
     * @param claim the claim's acknowledgement when one was submitted: the pipeline decides it on the next drain
     */
    record Taken(Optional<String> refusal, String note, Optional<CommandAcknowledgement> claim) {

        Taken {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(note, "note");
            Objects.requireNonNull(claim, "claim");
        }

        Taken(Optional<String> refusal, String note) {
            this(refusal, note, Optional.empty());
        }

        static Taken refused(String why) {
            return new Taken(Optional.of(why), "");
        }
    }

    private ControlTaking() {
    }

    /**
     * Makes sure the computer's seat holds one of {@code needs}, taking the console that gives it if it must.
     *
     * @param caller the resolved caller, for the reasons the resolver gave
     * @param seat the ship computer's seat
     * @param needs the domains the order needs, any one of them
     * @param tick the tick
     * @return what was done, or why it could not be
     */
    static Taken forOrder(LumenCaller caller, ComputerSeat seat, Set<CommandDomain> needs, TickStamp tick) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(seat, "seat");
        if (needs.isEmpty()) {
            return new Taken(Optional.empty(), "");
        }
        Optional<StationGateway> gateway = BridgeStationBridge.gateway();
        if (gateway.isEmpty()) {
            return Taken.refused("The ship's systems are not running right now.");
        }
        Set<CommandDomain> held = EnumSet.noneOf(CommandDomain.class);
        held.addAll(gateway.get().permissions().commandRoles().getOrDefault(StationRoles.COMPUTER, Set.of()));
        held.addAll(gateway.get().claimsOf(seat.session(), seat.ship()));
        if (!Collections.disjoint(held, needs)) {
            return new Taken(Optional.empty(), "");
        }
        List<ComputerConsoles.Console> consoles = new ComputerConsoles(gateway.get()).of(seat.session());
        Optional<ComputerConsoles.Console> pick = first(consoles, needs, ComputerConsoles.State.FREE)
                .or(() -> first(consoles, needs, ComputerConsoles.State.AUTOMATION));
        if (pick.isEmpty()) {
            for (CommandDomain domain : needs) {
                String why = caller.unreachable().get(domain);
                if (why != null) {
                    return Taken.refused(why);
                }
            }
            return Taken.refused("No console aboard this ship gives the computer those controls.");
        }
        ComputerConsoles.Console console = pick.get();
        String named = nameOf(console.role());
        String note = "The computer took the " + named + " console's controls to do this.";
        if (console.state() == ComputerConsoles.State.AUTOMATION) {
            // The crew's order outranks the ship's own automation, as a crew member's key press at that console
            // does (ADR-0087, ADR-0100). The gateway stands nothing down unless the claim would then stand.
            gateway.get().yieldRoleTo(seat.session(), console.role(), tick);
            note = "The computer stood down the automation at the " + named + " console and took its controls to do"
                    + " this.";
        }
        Optional<CommandAcknowledgement> claim = seat.submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console.role(), true));
        if (claim.isEmpty()) {
            return Taken.refused("The ship's computer lost its seat at the Computer Station; ask again.");
        }
        if (claim.get().status() == CommandStatus.REJECTED || claim.get().status() == CommandStatus.SUPERSEDED) {
            StationFaultCode reason = claim.get().reason().orElse(StationFaultCode.COMPONENT_UNAVAILABLE);
            return Taken.refused("The computer could not take the " + named + " controls: "
                    + LumenExplanations.of(reason));
        }
        return new Taken(Optional.empty(), note, claim);
    }

    /**
     * The arguments as the acting seat must send them: a contact token from the picture the model read, renamed to
     * the acting seat's own token for the same contact when the two seats differ.
     *
     * @param arguments the validated arguments
     * @param picture the seat whose picture the model read, when it has one
     * @param seat the seat that will act
     * @param status the bridge's status source
     * @return the arguments to plan with, or empty when the acting seat's own sensors do not hold that contact
     */
    static Optional<JsonValue.Obj> forSeat(JsonValue.Obj arguments, Optional<LumenCaller.Seat> picture,
            ComputerSeat seat, BridgeStatusSource status) {
        Optional<BigDecimal> token = arguments.number(CONTACT_TOKEN);
        if (token.isEmpty() || picture.isEmpty() || picture.get().session().equals(seat.session())) {
            return Optional.of(arguments);
        }
        Optional<Long> same = status.sameContact(picture.get().session(), token.get().longValue(), seat.session());
        if (same.isEmpty()) {
            return Optional.empty();
        }
        Map<String, JsonValue> members = new LinkedHashMap<>(arguments.members());
        members.put(CONTACT_TOKEN, new JsonValue.Num(BigDecimal.valueOf(same.get())));
        return Optional.of(new JsonValue.Obj(members));
    }

    /**
     * A console role as a crew member says it.
     *
     * @param role the role
     * @return its name, such as "Damage Control"
     */
    static String nameOf(StationRole role) {
        StringBuilder out = new StringBuilder();
        for (String word : role.path().split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }

    private static Optional<ComputerConsoles.Console> first(List<ComputerConsoles.Console> consoles,
            Set<CommandDomain> needs, ComputerConsoles.State state) {
        return consoles.stream()
                .filter(console -> console.state() == state && !Collections.disjoint(console.domains(), needs))
                .findFirst();
    }
}
