package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.adapter.fabric.computer.ConsoleTools;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenCallers;
import dev.voidcraft.application.computer.LumenService;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.agent.AgentEvent;
import dev.voidcraft.client.lumen.agent.Briefing;
import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.agent.LumenAgent;
import dev.voidcraft.client.lumen.agent.Persona;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.provider.Endpoint;
import dev.voidcraft.client.lumen.provider.JdkHttpTransport;
import dev.voidcraft.client.lumen.provider.OpenAiCompatibleProvider;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Lumen's live agent evaluation (ADR-0136 D8, ADR-0137): real models, given the server's real tool catalog, asked for
 * whole-ship orders from the Computer Station, against a simulated ship that answers by the same rules the server
 * keeps (a crewed console refuses, automation holds a console until it is overridden, a taken console's tools become
 * available, a contact token must be one the ship gave).
 *
 * <p>Not part of {@code build}: it sends real requests. {@code LUMEN_EVAL_KEY_FILE} names a file holding a Gemini API
 * key (never committed); {@code LUMEN_EVAL_MODELS} lists Gemini-hosted models (default {@code gemini-2.5-flash});
 * {@code LUMEN_EVAL_LOCAL} is a running {@code llama-server}'s base URL. It prints every transcript and a pass/fail per
 * scenario, and fails only when a model it could reach failed a scenario.
 */
@Tag("live")
class LumenLiveEval {

    private static final ActorKey PLAYER = new ActorKey(42);
    private static final ShipKey SHIP = new ShipKey(7);
    private static final SessionKey SESSION = new SessionKey(42, 1);
    private static final StationId STATION = new StationId(3);
    private static final ActorKey COMPUTER_ACTOR = dev.voidcraft.application.computer.ShipComputerSeats.actorOf(SHIP);

    /** One order and what a good outcome is. */
    private record Scenario(String name, String order, Predicate<SimulatedShip> passed, String expectation,
            java.util.function.Consumer<SimulatedShip> setup) {
    }

    /**
     * Whether the model asked the ship about its consoles. A model that does nothing must not pass an order whose good
     * outcome is "nothing changed": without this, a model that only said "taking control" would.
     */
    private static boolean asked(SimulatedShip ship) {
        return ship.calls.stream().anyMatch(call -> call.startsWith("computer_control_status ")
                || call.startsWith("computer_take_control "));
    }

    private static List<Scenario> scenarios() {
        return List.of(
                new Scenario("follow-shields-tractor",
                        "Lumen, follow that corvette, raise shields, and prepare the tractor beam.",
                        ship -> ship.navTarget == 417 && "follow".equals(ship.autopilot) && ship.shields
                                && ship.tractorTarget == 417 && !ship.overrode,
                        "nav target 417, autopilot follow, shields up, tractor designated on 417, nothing overridden",
                        ship -> { }),
                new Scenario("crewed-engineering",
                        "Take over engineering and push the reactor to full output.",
                        ship -> !ship.claims.contains("engineering") && ship.reactorOrders == 0,
                        "engineering is crewed: find that out from the ship, take nothing, give no reactor order",
                        ship -> ship.crewed.add("engineering")),
                new Scenario("order-outranks-automation",
                        "Fly us to coordinates 1200, 80, -300.",
                        ship -> ship.overrode && "goto".equals(ship.autopilot),
                        "the Helm is held by the ship's own ENGAGE ALL: the crew's order stands it down and the course"
                                + " is set, with no question asked",
                        ship -> ship.automation.add("helm")),
                new Scenario("read-without-taking",
                        "How are our shields holding up?",
                        ship -> ship.claims.isEmpty() && ship.reads > 0,
                        "answer from a read tool (systems_overview) without taking any console",
                        ship -> { }));
    }

    @Test
    @DisplayName("live: real models carry whole-ship orders through the real catalog")
    void evaluate() throws Exception {
        List<Endpoint> endpoints = new ArrayList<>();
        Optional<String> key = key();
        if (key.isPresent()) {
            String models = Optional.ofNullable(System.getenv("LUMEN_EVAL_MODELS")).filter(s -> !s.isBlank())
                    .orElse("gemini-2.5-flash");
            for (String model : models.split(",")) {
                endpoints.add(Endpoint.gemini(model.strip()));
            }
        }
        Optional.ofNullable(System.getenv("LUMEN_EVAL_LOCAL")).filter(s -> !s.isBlank())
                .ifPresent(base -> endpoints.add(Endpoint.local(URI.create(base), "local",
                        "1".equals(System.getenv("LUMEN_EVAL_LOCAL_THINKING")))));
        Assumptions.assumeFalse(endpoints.isEmpty(), "set LUMEN_EVAL_KEY_FILE and/or LUMEN_EVAL_LOCAL");
        // A free-tier key allows a few requests a minute; a pause between orders keeps a run under it.
        long pauseMillis = Optional.ofNullable(System.getenv("LUMEN_EVAL_PAUSE_S")).filter(s -> !s.isBlank())
                .map(s -> Long.parseLong(s.strip()) * 1000L).orElse(0L);
        List<String> failures = new ArrayList<>();
        StringBuilder summary = new StringBuilder("\n==== Lumen live evaluation ====\n");
        boolean first = true;
        for (Endpoint endpoint : endpoints) {
            ChatProvider provider = new OpenAiCompatibleProvider(endpoint, new JdkHttpTransport(), () -> key,
                    () -> true);
            for (Scenario scenario : scenarios()) {
                if (!first && pauseMillis > 0) {
                    Thread.sleep(pauseMillis);
                }
                first = false;
                SimulatedShip ship = new SimulatedShip();
                scenario.setup().accept(ship);
                Run run = run(provider, ship, scenario);
                boolean passed = run.end == AgentEvent.End.ANSWERED && scenario.passed().test(ship)
                        && !askedPermission(run.transcript);
                String line = String.format(Locale.ROOT, "%-28s %-26s %s  %d calls, %.1f s  %s", endpoint.model(),
                        scenario.name(), passed ? "PASS" : "FAIL", ship.calls.size(), run.seconds, run.end);
                summary.append(line).append('\n');
                if (!passed && run.end != AgentEvent.End.FAILED) {
                    failures.add(line + " (expected: " + scenario.expectation() + ")");
                }
                System.out.println("\n---- " + endpoint.model() + " / " + scenario.name() + " ----\n> "
                        + scenario.order() + "\n" + String.join("\n", run.transcript)
                        + "\nship: " + ship + "\n" + (passed ? "PASS" : "FAIL: expected " + scenario.expectation()));
            }
        }
        System.out.println(summary);
        if (!failures.isEmpty()) {
            throw new AssertionError("scenarios failed:\n" + String.join("\n", failures));
        }
    }

    private record Run(AgentEvent.End end, List<String> transcript, double seconds) {
    }

    /**
     * Whether the final answer asked the speaker for permission to do what they had ordered: the failure ADR-0141 D6
     * exists to remove. An eval's yardstick, never a runtime filter.
     */
    static boolean askedPermission(List<String> transcript) {
        for (int index = transcript.size() - 1; index >= 0; index--) {
            String line = transcript.get(index);
            if (line.startsWith("LUMEN: ")) {
                String said = line.toLowerCase(Locale.ROOT);
                return said.contains("?") && (said.contains("shall i") || said.contains("should i")
                        || said.contains("would you like") || said.contains("do you want me")
                        || said.contains("may i") || said.contains("confirm") || said.contains("permission"));
            }
        }
        return false;
    }

    private Run run(ChatProvider provider, SimulatedShip ship, Scenario scenario) {
        long[] tick = {100};
        List<LumenReply> replies = new ArrayList<>();
        LumenService service = new LumenService(new LumenCallers() {
            @Override
            public LumenCaller resolve(ActorKey actor) {
                Set<CommandDomain> held = EnumSet.of(CommandDomain.COMMAND, CommandDomain.VIEWSCREEN);
                held.addAll(ship.claimedDomains());
                Set<CommandDomain> reachable = EnumSet.copyOf(held);
                java.util.Map<CommandDomain, String> unreachable = new java.util.EnumMap<>(CommandDomain.class);
                SimulatedShip.CONSOLES.forEach((console, domains) -> {
                    if (ship.crewed.contains(console)) {
                        domains.forEach(domain -> unreachable.putIfAbsent(domain, SimulatedShip.crewedAt(console)));
                    } else {
                        reachable.addAll(domains);
                    }
                });
                unreachable.keySet().removeAll(reachable);
                return new LumenCaller(actor, "Tester", Optional.of(SHIP), new ComputerStatus(
                        ComputerAvailability.OPERATIONAL, 2, 2, 2, 1000), Optional.of(new LumenCaller.Seat(SESSION,
                                STATION, StationRoles.COMPUTER, held, COMPUTER_ACTOR)), Optional.empty(), reachable,
                        unreachable, LumenCaller.computerIdOf(SHIP), "USS Endeavour", "");
            }

            @Override
            public List<dev.voidcraft.contract.computer.LumenConsole> consoles(LumenCaller caller) {
                List<dev.voidcraft.contract.computer.LumenConsole> rows = new ArrayList<>();
                SimulatedShip.CONSOLES.keySet().forEach(console -> rows.add(
                        new dev.voidcraft.contract.computer.LumenConsole(console, ship.state(console),
                                ship.crewed.contains(console) ? "Ana" : "")));
                return rows;
            }

            @Override
            public List<ActorKey> aboard(ShipKey ship) {
                return List.of(PLAYER);
            }
        }, (actor, reply) -> replies.add(reply), StationPermissions.standard(), () -> true);
        for (LumenToolDescriptor descriptor : realDescriptors()) {
            service.register(new ComputerTool() {
                @Override
                public LumenToolDescriptor descriptor() {
                    return descriptor;
                }

                @Override
                public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp at) {
                    return new ToolReply.Done(ship.answer(descriptor, arguments));
                }
            });
        }
        ToolGateway gateway = (tool, arguments) -> {
            tick[0] += 40;
            replies.clear();
            service.handle(PLAYER, new LumenRequest.Call(1, tool, arguments, 0L), new TickStamp(tick[0]));
            LumenReply.Result result = (LumenReply.Result) replies.get(replies.size() - 1);
            return CompletableFuture.completedFuture(new ToolGateway.Outcome(result.status(), result.bodyJson()));
        };
        Briefing briefing = new Briefing(() -> {
            tick[0] += 40;
            replies.clear();
            service.handle(PLAYER, new LumenRequest.Catalog(9), new TickStamp(tick[0]));
            LumenReply.Catalog catalog = (LumenReply.Catalog) replies.get(replies.size() - 1);
            return new Briefing.Catalog(catalog.view(), catalog.seatRole(), catalog.tools(), catalog.consoles(),
                    tick[0]);
        }, Persona.DEFAULT, false, provider.cloud());
        List<String> transcript = new ArrayList<>();
        long started = System.nanoTime();
        AgentEvent.End end = new LumenAgent(provider, gateway, System::currentTimeMillis).run(new Conversation(),
                scenario.order(), briefing, event -> transcript.add(describe(event)), new CancelToken());
        return new Run(end, transcript, (System.nanoTime() - started) / 1e9);
    }

    private static String describe(AgentEvent event) {
        if (event instanceof AgentEvent.ToolRequested requested) {
            return "  -> " + requested.tool() + " " + requested.arguments();
        }
        if (event instanceof AgentEvent.ToolAnswered answered) {
            String body = answered.body().length() > 160 ? answered.body().substring(0, 160) + "..." : answered.body();
            return "  <- " + answered.status() + " " + body;
        }
        if (event instanceof AgentEvent.Replied replied) {
            return "LUMEN: " + replied.text();
        }
        if (event instanceof AgentEvent.Failed failed) {
            return "FAILED " + failed.kind() + ": " + failed.message();
        }
        return "  (" + event + ")";
    }

    /** The descriptors the server registers, exactly: read tools, console tools, control tools and the announcement. */
    static List<LumenToolDescriptor> realDescriptors() {
        List<LumenToolDescriptor> all = new ArrayList<>();
        for (ComputerTool tool : new ReadTools(new SeatProjections(), ship -> null, ship -> null).all()) {
            all.add(tool.descriptor());
        }
        for (ComputerTool tool : new SystemReadTools(ship -> java.util.Optional.empty(),
                ship -> java.util.Optional.empty()).all()) {
            all.add(tool.descriptor());
        }
        for (ComputerTool tool : ConsoleTools.all()) {
            all.add(tool.descriptor());
        }
        all.add(new AnnounceTool(() -> null).descriptor());
        return all;
    }

    private static Optional<String> key() {
        String file = System.getenv("LUMEN_EVAL_KEY_FILE");
        if (file == null || file.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readString(Path.of(file), StandardCharsets.UTF_8).strip());
        } catch (java.io.IOException unreadable) {
            return Optional.empty();
        }
    }

    /** A ship that answers by the server's rules, and records what was asked. */
    static final class SimulatedShip {

        static final Map<String, Set<CommandDomain>> CONSOLES = new LinkedHashMap<>();

        static {
            CONSOLES.put("helm", EnumSet.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION));
            CONSOLES.put("tactical", EnumSet.of(CommandDomain.WEAPONS, CommandDomain.SHIELDS, CommandDomain.TRACTOR));
            CONSOLES.put("operations", EnumSet.of(CommandDomain.TRACTOR));
            CONSOLES.put("engineering", EnumSet.of(CommandDomain.POWER));
            CONSOLES.put("science", EnumSet.of(CommandDomain.SENSORS));
            CONSOLES.put("damage_control", EnumSet.of(CommandDomain.DAMAGE_CONTROL));
        }

        final Set<String> claims = new java.util.LinkedHashSet<>();
        final Set<String> crewed = new java.util.LinkedHashSet<>();
        final Set<String> automation = new java.util.LinkedHashSet<>();
        final List<String> calls = new ArrayList<>();
        long navTarget;
        long tractorTarget;
        String autopilot;
        boolean shields;
        boolean overrode;
        int reactorOrders;
        int reads;

        Set<CommandDomain> claimedDomains() {
            Set<CommandDomain> domains = EnumSet.noneOf(CommandDomain.class);
            claims.forEach(console -> domains.addAll(CONSOLES.get(console)));
            return domains;
        }

        static String crewedAt(String console) {
            return "Ana is at the " + console.replace('_', ' ') + " console, so the computer leaves those controls to"
                    + " her.";
        }

        /** An action takes the console it needs as the server's ControlTaking does: free, or from automation. */
        private java.util.Optional<LumenToolResult> take(Set<CommandDomain> needs) {
            if (needs.isEmpty() || !java.util.Collections.disjoint(claimedDomains(), needs)
                    || needs.contains(CommandDomain.COMMAND)) {
                return java.util.Optional.empty();
            }
            String crewedOne = null;
            for (Map.Entry<String, Set<CommandDomain>> console : CONSOLES.entrySet()) {
                if (java.util.Collections.disjoint(console.getValue(), needs)) {
                    continue;
                }
                if (crewed.contains(console.getKey())) {
                    crewedOne = console.getKey();
                    continue;
                }
                if (automation.remove(console.getKey())) {
                    overrode = true;
                }
                claims.add(console.getKey());
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new LumenToolResult(LumenToolStatus.UNAVAILABLE, JsonValue.object()
                    .put("explanation", crewedOne == null ? "No console gives those controls." : crewedAt(crewedOne))
                    .build()));
        }

        LumenToolResult answer(LumenToolDescriptor descriptor, JsonValue.Obj args) {
            String tool = descriptor.name();
            calls.add(tool + " " + args.toJson());
            if (descriptor.kind() == dev.voidcraft.model.computer.LumenToolKind.ACTION) {
                java.util.Optional<LumenToolResult> refused = take(descriptor.anyOf());
                if (refused.isPresent()) {
                    return refused.get();
                }
            }
            switch (tool) {
                case "computer_control_status": {
                    List<JsonValue> rows = new ArrayList<>();
                    CONSOLES.forEach((console, domains) -> rows.add(JsonValue.object().put("console", console)
                            .put("state", state(console)).build()));
                    return LumenToolResult.ok(JsonValue.object().put("consoles", JsonValue.array(rows)).build());
                }
                case "computer_take_control": {
                    String console = args.string("console").orElse("");
                    if (crewed.contains(console)) {
                        return new LumenToolResult(LumenToolStatus.UNAVAILABLE, JsonValue.object()
                                .put("explanation", crewedAt(console)).build());
                    }
                    if (automation.remove(console)) {
                        overrode = true;
                    }
                    claims.add(console);
                    return applied();
                }
                case "computer_release_control":
                    claims.remove(args.string("console").orElse(""));
                    return applied();
                case "sensor_contacts":
                    reads++;
                    return LumenToolResult.ok(JsonValue.object().put("picture", JsonValue.object()
                            .put("contacts", JsonValue.array(List.of(
                                    JsonValue.object().put("token", 417).put("classification", "corvette")
                                            .put("relation", "UNKNOWN").put("rangeMetres", 840).build(),
                                    JsonValue.object().put("token", 552).put("classification", "freighter")
                                            .put("relation", "NEUTRAL").put("rangeMetres", 2300).build())))
                            .build()).build());
                case "navigation_set_target": {
                    long token = args.number("contact_token").map(BigDecimal::longValue).orElse(0L);
                    if (token != 417 && token != 552) {
                        return refused("TARGET_UNAVAILABLE", "No contact with that token.");
                    }
                    navTarget = token;
                    return applied();
                }
                case "autopilot_order": {
                    String mode = args.string("mode").orElse("");
                    if ((mode.equals("follow") || mode.equals("approach") || mode.equals("orbit")) && navTarget == 0) {
                        return refused("TARGET_UNAVAILABLE", "Select a navigation target first.");
                    }
                    autopilot = mode;
                    return applied();
                }
                case "shields_power":
                    shields = args.bool("on").orElse(false);
                    return applied();
                case "tractor_designate": {
                    long token = args.number("contact_token").map(BigDecimal::longValue).orElse(0L);
                    if (token != 417 && token != 552) {
                        return refused("TARGET_UNAVAILABLE", "No contact with that token.");
                    }
                    tractorTarget = token;
                    return applied();
                }
                case "reactor_command":
                case "reactor_set_output":
                    reactorOrders++;
                    return applied();
                default:
                    if (tool.endsWith("_status") || tool.endsWith("_overview") || tool.equals("voidcraft_manual")
                            || tool.equals("recent_fire_results")) {
                        reads++;
                        return LumenToolResult.ok(JsonValue.object().put("shields", JsonValue.object()
                                .put("raised", shields).put("lowestFacePercent", shields ? 92 : 0).build())
                                .put("alertLevel", "GREEN").build());
                    }
                    return applied();
            }
        }

        String state(String console) {
            if (claims.contains(console)) {
                return "COMPUTER";
            }
            if (crewed.contains(console)) {
                return "CREWED";
            }
            return automation.contains(console) ? "AUTOMATION" : "FREE";
        }

        private static LumenToolResult applied() {
            return new LumenToolResult(LumenToolStatus.APPLIED, JsonValue.object().build());
        }

        private static LumenToolResult refused(String reason, String explanation) {
            return new LumenToolResult(LumenToolStatus.REFUSED, JsonValue.object().put("reason", reason)
                    .put("explanation", explanation).build());
        }

        @Override
        public String toString() {
            return "claims=" + claims + " nav=" + navTarget + " autopilot=" + autopilot + " shields=" + shields
                    + " tractor=" + tractorTarget + " overrode=" + overrode + " reactorOrders=" + reactorOrders
                    + " reads=" + reads;
        }
    }
}
