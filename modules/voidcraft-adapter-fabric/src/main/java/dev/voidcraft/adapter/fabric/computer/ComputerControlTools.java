package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.ComputerConsoles;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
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
 * The ship computer's whole-ship control (ADR-0137 D1 to D4): from a Computer Station or a shipboard link, take the
 * controls of an unattended console, hand them back, and see who has each console.
 *
 * <p>Taking sends {@code voidcraft:command.claim_console} under the caller's own computer session, which the pipeline
 * decides: refused while any crew member sits at a console holding those controls, refused while automation holds
 * them unless the speaker asked to stand it down, refused unless the ship's computer works. A crew member who sits down
 * or presses a key at that console has the controls back at once. These are the same commands, and the same facts,
 * the Computer Station's own panel keys send and show without any model.
 */
final class ComputerControlTools {

    /** The console names a speaker may use, in {@link ComputerConsoles#OFFERED} order. */
    static final List<String> CONSOLES = List.of("helm", "tactical", "operations", "engineering", "science",
            "damage_control");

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
            default -> throw new IllegalArgumentException("no console named '" + name + "'");
        };
    }

    static String nameOf(StationRole role) {
        return role.path();
    }

    /** Takes an unattended console's controls for the caller's computer session. */
    private static final class Take implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_take_control",
                "From the Computer Station or a shipboard computer link: take the controls of one unattended console"
                        + " (helm, tactical, operations, engineering, science, damage_control), so this station can"
                        + " fly, fight, tow, run power, scan or repair through it. Refused while a crew member sits at"
                        + " that console; ask them instead. If automation (ENGAGE ALL or a kept autopilot course)"
                        + " holds it, set override_automation true ONLY after the speaker confirms they want it"
                        + " stood down. Take a console only when the speaker asks for something that needs it. A crew"
                        + " member who sits down there gets it back at once.",
                LumenToolKind.ACTION, Set.of(CommandDomain.COMMAND), true, ToolSchema.object()
                        .choice("console", "which console's controls to take", CONSOLES, true)
                        .bool("override_automation", "stand down ENGAGE ALL or a kept course holding it; only with"
                                + " the speaker's confirmation", false)
                        .build());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            StationRole console = console(arguments.string("console").orElseThrow());
            Optional<ComputerSeat> seat = ComputerSeat.of(caller, tick);
            Optional<StationGateway> gateway = BridgeStationBridge.gateway();
            if (seat.isEmpty() || gateway.isEmpty()) {
                return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, "You hold no computer station seat or"
                        + " link right now.");
            }
            LumenCaller.Seat held = caller.seat().orElseThrow();
            if (!gateway.get().permissions().claimsUnattended(held.role())) {
                return ConsoleActionTool.done(LumenToolStatus.REFUSED, "Only the Computer Station or a shipboard"
                        + " computer link takes consoles this way; in the Captain's chair use claim_console.");
            }
            Optional<ComputerConsoles.Console> state = new ComputerConsoles(gateway.get()).of(held.session()).stream()
                    .filter(entry -> entry.role().equals(console)).findFirst();
            if (state.isPresent() && state.get().state() == ComputerConsoles.State.YOURS) {
                return new ToolReply.Done(LumenToolResult.of(LumenToolStatus.OK, "This station already holds the "
                        + nameOf(console) + " controls."));
            }
            if (state.isPresent() && state.get().state() == ComputerConsoles.State.AUTOMATION
                    && arguments.bool("override_automation").orElse(false)) {
                if (seat.get() instanceof ComputerSeat.Link link
                        && !link.links().stillGood(link.link().actor(), tick)) {
                    return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, "The shipboard computer link has"
                            + " closed; nothing was stood down.");
                }
                // Exactly what a crew member's key press at that console does (ADR-0087, ADR-0100), and only on the
                // speaker's say-so. The gateway stands nothing down unless the claim below would stand on every
                // count but attendance, and the claim is still decided by the pipeline.
                gateway.get().yieldRoleTo(held.session(), console, tick);
            }
            return ConsoleActionTool.answer(seat.get().submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                    CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console, true)), arguments);
        }
    }

    /** Hands a console's controls back. */
    private static final class Release implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_release_control",
                "Hand one console's controls back from this Computer Station or link, or all of them. Do this when"
                        + " the speaker is done with them.",
                LumenToolKind.ACTION, Set.of(CommandDomain.COMMAND), true, ToolSchema.object()
                        .choice("console", "which console, or all", concat(CONSOLES, "all"), true).build());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            Optional<ComputerSeat> seat = ComputerSeat.of(caller, tick);
            if (seat.isEmpty()) {
                return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, "You hold no computer station seat or"
                        + " link right now.");
            }
            String name = arguments.string("console").orElseThrow();
            if (!name.equals("all")) {
                return ConsoleActionTool.answer(seat.get().submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                        CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(console(name), false)), arguments);
            }
            // Handing back is always admitted, and each is its own audited command; the last one's answer stands for
            // them all, since a hand-back of nothing held is applied as a no-op.
            ToolReply last = ConsoleActionTool.done(LumenToolStatus.OK, "This station held no console's controls.");
            for (StationRole role : ComputerConsoles.OFFERED) {
                if (holds(caller, role)) {
                    last = ConsoleActionTool.answer(seat.get().submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                            CommandTarget.NONE, new CommandPayload.ConsoleClaimPayload(role, false)), arguments);
                }
            }
            return last;
        }

        private static boolean holds(LumenCaller caller, StationRole role) {
            return BridgeStationBridge.gateway().map(gateway -> new ComputerConsoles(gateway)
                    .of(caller.seat().orElseThrow().session()).stream()
                    .anyMatch(entry -> entry.role().equals(role) && entry.state() == ComputerConsoles.State.YOURS))
                    .orElse(false);
        }
    }

    /** Who has each console, as the Computer Station's panel shows it. */
    private static final class Status implements ComputerTool {

        private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("computer_control_status",
                "Which consoles this Computer Station or link could take, and who has each: FREE (take it),"
                        + " CREWED (a crew member sits there; ask them), AUTOMATION (ENGAGE ALL or a kept course; ask"
                        + " the speaker before overriding), YOURS, CAPTAIN (claimed from the chair) or"
                        + " ANOTHER_COMPUTER. Read this before taking a console.",
                LumenToolKind.READ, Set.of(CommandDomain.COMMAND), true, ToolSchema.none());

        @Override
        public LumenToolDescriptor descriptor() {
            return DESCRIPTOR;
        }

        @Override
        public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
            Optional<StationGateway> gateway = BridgeStationBridge.gateway();
            if (gateway.isEmpty()) {
                return ConsoleActionTool.done(LumenToolStatus.UNAVAILABLE, "The ship's systems are not running.");
            }
            List<ComputerConsoles.Console> consoles = new ComputerConsoles(gateway.get())
                    .of(caller.seat().orElseThrow().session());
            if (consoles.isEmpty()) {
                return ConsoleActionTool.done(LumenToolStatus.REFUSED, "Only a Computer Station or a shipboard"
                        + " computer link takes consoles' controls.");
            }
            List<JsonValue> rows = new ArrayList<>();
            for (ComputerConsoles.Console console : consoles) {
                List<String> domains = new ArrayList<>();
                console.domains().forEach(domain -> domains.add(domain.name().toLowerCase(Locale.ROOT)));
                domains.sort(String::compareTo);
                rows.add(JsonValue.object()
                        .put("console", nameOf(console.role()))
                        .put("state", console.state().name())
                        .putStrings("controls", domains)
                        .put("consolesAboard", console.consoles()).build());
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
