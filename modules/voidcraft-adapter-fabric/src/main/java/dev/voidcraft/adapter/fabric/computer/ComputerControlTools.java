package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.ComputerConsoles;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ShipComputerSeats;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The ship computer's whole-ship control (ADR-0137 D1 to D3, ADR-0141 D2): take one console's controls for the ship's
 * own computer seat, hand them back, and see who has each console.
 *
 * <p>Ordinary orders need none of these: an action tool takes the console it needs as part of the order
 * ({@link ControlTaking}). They are for the crew's explicit word — "Lumen, take the Helm", "hand everything back" — and
 * for reading who has what. Taking sends {@code voidcraft:command.claim_console} under the computer's seat, which the
 * pipeline decides: refused while any crew member sits at a console holding those controls or the Captain has claimed
 * them, refused unless the ship's computer works. A crew member who sits down or presses a key at that console has the
 * controls back at once. These are the same commands, and the same facts, the Computer Station's panel sends and shows
 * without any model.
 */
final class ComputerControlTools {

    /** The console names a speaker may use, in {@link ComputerConsoles#OFFERED} order. */
    static final List<String> CONSOLES = List.of("helm", "tactical", "operations", "engineering", "science",
            "damage_control", "transporter", "defense", "automation");

    private ComputerControlTools() {
    }

    /**
     * @return the three tools
     */
    static List<ComputerTool> all() {
        return List.of(new Take(), new Release(), new Status());
    }

    static StationRole console(String name) {
        return switch (name) {
            case "helm" -> StationRoles.HELM;
            case "tactical" -> StationRoles.TACTICAL;
            case "operations" -> StationRoles.OPERATIONS;
            case "engineering" -> StationRoles.ENGINEERING;
            case "science" -> StationRoles.SCIENCE;
            case "damage_control" -> StationRoles.DAMAGE_CONTROL;
            case "transporter" -> StationRoles.TRANSPORTER;
            case "defense" -> StationRoles.DEFENSE;
            case "automation" -> StationRoles.AUTOMATION;
            default -> throw new IllegalArgumentException("no console named '" + name + "'");
        };
    }

    static String nameOf(StationRole role) {
        return role.path();
    }

    /** The ship computer's own seat for this caller, when the ship has one open. */
    private static Optional<ComputerSeat> computerSeat(LumenCaller caller, TickStamp tick) {
        Optional<ShipComputerSeats> seats = BridgeStationBridge.shipComputers();
        return caller.seat()
                .filter(seat -> seats.map(held -> held.ownsSession(seat.session())).orElse(false))
                .map(seat -> new ComputerSeat.Ship(seats.orElseThrow(), caller.ship().orElseThrow(), seat.session(),
                        tick));
    }

    private static ToolReply noSeat(LumenCaller caller) {
        return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, caller.seatless().isEmpty()
                ? "This ship's computer has no seat at a Computer Station to take consoles from." : caller.seatless());
    }

    /** Takes one console's controls for the ship's computer, on the crew's word. */
    private static final class Take implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_take_control",
                "Take one console's controls for the ship's computer when the crew tells you to (\"take the Helm\")."
                        + " Ordinary orders do not need this: every action tool takes the console it needs by"
                        + " itself. A console a crew member sits at is never taken, and one the Captain has claimed"
                        + " stays the Captain's; ship automation (ENGAGE ALL, a kept course) holding it is stood down,"
                        + " as a crew member's key press would. A crew member who sits down there gets it back at"
                        + " once.",
                LumenToolKind.ACTION, Set.of(CommandDomain.COMMAND), true, ToolSchema.object()
                        .choice("console", "which console's controls to take", CONSOLES, true)
                        .build());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            StationRole console = console(arguments.string("console").orElseThrow());
            Optional<ComputerSeat> seat = computerSeat(caller, tick);
            Optional<StationGateway> gateway = BridgeStationBridge.gateway();
            if (seat.isEmpty() || gateway.isEmpty()) {
                return noSeat(caller);
            }
            Optional<ComputerConsoles.Console> state = new ComputerConsoles(gateway.get())
                    .of(seat.get().session()).stream()
                    .filter(entry -> entry.role().equals(console)).findFirst();
            if (state.isEmpty()) {
                return ConsoleActionTool.done(LumenToolStatus.REFUSED, "The computer cannot take that console.");
            }
            ControlTaking.Taken taken = switch (state.get().state()) {
                case YOURS -> new ControlTaking.Taken(Optional.empty(), "The computer already holds the "
                        + ControlTaking.nameOf(console) + " controls.");
                case FREE, AUTOMATION -> ControlTaking.forOrder(caller, seat.get(), state.get().domains(), tick);
                default -> ControlTaking.Taken.refused(state.get().domains().stream()
                        .map(caller.unreachable()::get).filter(why -> why != null).findFirst()
                        .orElse("Somebody else has the " + ControlTaking.nameOf(console) + " controls."));
            };
            if (taken.refusal().isPresent()) {
                return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, taken.refusal().get());
            }
            if (taken.claim().isPresent()) {
                // The claim is decided on the next drain (a crew member may sit down first): answer with that.
                return ConsoleActionTool.answer(taken.claim(), arguments, taken.note().replace(" to do this.", "."));
            }
            return new ToolReply.Done(LumenToolResult.ok(JsonValue.object().put("console", nameOf(console))
                    .put("computer", taken.note()).build()));
        }
    }

    /** Hands a console's controls back to the crew. */
    private static final class Release implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_release_control",
                "Hand one console's controls, or all of them, back from the ship's computer to the crew, when the"
                        + " crew tells you to. A course or a beam the computer was running through that console is"
                        + " left to whoever takes the console next.",
                LumenToolKind.ACTION, Set.of(CommandDomain.COMMAND), true, ToolSchema.object()
                        .choice("console", "which console, or all", concat(CONSOLES, "all"), true).build());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            Optional<ComputerSeat> seat = computerSeat(caller, tick);
            if (seat.isEmpty()) {
                return noSeat(caller);
            }
            String name = arguments.string("console").orElseThrow();
            if (!name.equals("all")) {
                return ConsoleActionTool.answer(seat.get().submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                        CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console(name), false)), arguments);
            }
            // Handing back is always admitted, and each is its own audited command; the last one's answer stands for
            // them all, since a hand-back of nothing held is applied as a no-op.
            ToolReply last = ConsoleActionTool.done(LumenToolStatus.OK, "The computer held no console's controls.");
            for (StationRole role : ComputerConsoles.OFFERED) {
                if (holds(seat.get(), role)) {
                    last = ConsoleActionTool.answer(seat.get().submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                            CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(role, false)), arguments);
                }
            }
            return last;
        }

        private static boolean holds(ComputerSeat seat, StationRole role) {
            return BridgeStationBridge.gateway().map(gateway -> new ComputerConsoles(gateway).of(seat.session())
                    .stream().anyMatch(entry -> entry.role().equals(role)
                            && entry.state() == ComputerConsoles.State.YOURS))
                    .orElse(false);
        }
    }

    /** Who has each console, as the Computer Station's panel shows it. */
    private static final class Status implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_control_status",
                "Who has each console's controls, as the ship's computer sees them: FREE (the computer takes it"
                        + " when an order needs it), COMPUTER (the computer holds it), CREWED (a crew member sits"
                        + " there, named; the computer leaves it to them), AUTOMATION (ENGAGE ALL or a kept course;"
                        + " an order that needs it stands that down), or CAPTAIN (claimed from the command chair).",
                LumenToolKind.READ, Set.of(CommandDomain.COMMAND), true, ToolSchema.none());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            Optional<ComputerSeat> seat = computerSeat(caller, tick);
            Optional<StationGateway> gateway = BridgeStationBridge.gateway();
            if (seat.isEmpty() || gateway.isEmpty()) {
                return noSeat(caller);
            }
            List<JsonValue> rows = new ArrayList<>();
            for (ComputerConsoles.Console console : new ComputerConsoles(gateway.get()).of(seat.get().session())) {
                List<String> domains = new ArrayList<>();
                console.domains().forEach(domain -> domains.add(domain.name().toLowerCase(Locale.ROOT)));
                domains.sort(String::compareTo);
                Optional<String> why = console.domains().stream().map(caller.unreachable()::get)
                        .filter(reason -> reason != null).findFirst();
                String state = switch (console.state()) {
                    case FREE -> "FREE";
                    case YOURS -> "COMPUTER";
                    case CREWED -> "CREWED";
                    case AUTOMATION -> "AUTOMATION";
                    case CAPTAIN -> "CAPTAIN";
                    case ANOTHER_COMPUTER -> "COMPUTER_STATION";
                };
                JsonValue.ObjBuilder row = JsonValue.object()
                        .put("console", nameOf(console.role()))
                        .put("state", state)
                        .putStrings("controls", domains)
                        .put("consolesAboard", console.consoles());
                why.ifPresent(reason -> row.put("why", reason));
                rows.add(row.build());
            }
            return new ToolReply.Done(LumenToolResult.ok(JsonValue.object().put("consoles", JsonValue.array(rows))
                    .build()));
        }
    }

    private static List<String> concat(List<String> names, String extra) {
        List<String> all = new ArrayList<>(names);
        all.add(extra);
        return List.copyOf(all);
    }
}
