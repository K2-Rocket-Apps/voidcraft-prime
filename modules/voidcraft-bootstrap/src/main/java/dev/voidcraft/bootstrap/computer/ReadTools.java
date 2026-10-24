package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * The ship computer's read tools (ADR-0136 D5). Each answers only from what the caller's own seat or HUD was already
 * sent ({@link SeatProjections}), or from a view whose words the caller's console already shows (the Helm's autopilot,
 * Tactical's ENGAGE ALL status), or from the computer's own status. None reads an operator inspector, and none names
 * a ship, session or component the client was not given.
 */
final class ReadTools {

    private static final RecordJson.Limits LIMITS = RecordJson.Limits.DEFAULT;

    private final SeatProjections seats;
    private final java.util.function.Function<ShipKey, AutopilotView> autopilot;
    private final java.util.function.Function<ShipKey, EngageAllAutomation.View> engagement;

    /**
     * @param seats what each seat was sent
     * @param autopilot each ship's autopilot, as the Helm reports it
     * @param engagement each ship's ENGAGE ALL, as the Tactical console reports it
     */
    ReadTools(SeatProjections seats, java.util.function.Function<ShipKey, AutopilotView> autopilot,
            java.util.function.Function<ShipKey, EngageAllAutomation.View> engagement) {
        this.seats = Objects.requireNonNull(seats, "seats");
        this.autopilot = Objects.requireNonNull(autopilot, "autopilot");
        this.engagement = Objects.requireNonNull(engagement, "engagement");
    }

    List<ComputerTool> all() {
        return List.of(
                tool("computer_status", "Read the ship computer's own state (its cores, power and health) and which"
                        + " station the speaker is seated at, with the command domains that station holds. Call it"
                        + " to know what you may do from here.", Set.of(), false, ToolSchema.none(),
                        (caller, args) -> LumenToolResult.ok(computer(caller))),
                tool("ship_overview", "Read the ship's alert level and active alerts as this crew member's station or"
                        + " HUD shows them, plus who is seated where on the bridge. Start here for 'what is wrong?'.",
                        Set.of(), false, ToolSchema.none(), this::overview),
                tool("helm_status", "Read the Helm's flight picture as the Helm console shows it: speed and"
                        + " attitude, control authority, degraded thrusters and why, the selected navigation target"
                        + " and tow state.", Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION), true,
                        ToolSchema.none(), (caller, args) -> readout(caller, "helm", BridgeReadoutProjection::helm)),
                tool("autopilot_status", "Read what the autopilot is doing: mode, status (en route, arrived, tracking,"
                        + " target lost, no thrust), destination, distance, bearing, ETA, standoff and why it last let"
                        + " go.", Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION), true, ToolSchema.none(),
                        this::autopilot),
                tool("engineering_status", "Read the Engineering console's power picture: each reactor's mode, output"
                        + " and target, heat and coolant, alarms and their causes, and each network's load and"
                        + " overload.", Set.of(CommandDomain.POWER), true, ToolSchema.none(),
                        (caller, args) -> readout(caller, "engineering", BridgeReadoutProjection::engineering)),
                tool("shield_status", "Read the six shield faces as Tactical shows them: charge, collapse,"
                        + " frequency and power feed.", Set.of(CommandDomain.SHIELDS), true, ToolSchema.none(),
                        (caller, args) -> readout(caller, "shields", BridgeReadoutProjection::tactical)),
                tool("weapons_status", "Read every weapon mount, launcher, point-defense mount and weapon bank as the"
                        + " Tactical console's readiness report shows them: what blocks each from firing (power,"
                        + " charge, heat, cooldown, ammunition, arc), and whether this station's target is known."
                        + " Use it to explain why a weapon will not fire.",
                        Set.of(CommandDomain.WEAPONS, CommandDomain.TRACTOR), true, ToolSchema.none(),
                        (caller, args) -> seated(caller).flatMap(observer -> seats.readiness(observer, ship(caller)))
                                .map(report -> LumenToolResult.ok(JsonValue.object()
                                        .put("weapons", RecordJson.render(report, LIMITS)).build()))
                                .orElseGet(ReadTools::notYet)),
                tool("tractor_status", "Read each tractor emitter (T1, T2, ...): its link, the hull it holds named by"
                        + " this station's own contact token, strain, power, heat and last fault.",
                        Set.of(CommandDomain.TRACTOR), true, ToolSchema.none(),
                        (caller, args) -> seated(caller).flatMap(observer -> seats.readiness(observer, ship(caller)))
                                .map(report -> LumenToolResult.ok(JsonValue.object()
                                        .put("tractors", RecordJson.render(report.tractors(), LIMITS))
                                        .put("omittedTractors", report.omittedTractors()).build()))
                                .orElseGet(ReadTools::notYet)),
                tool("sensor_contacts", "Read this station's own sensor picture: each contact with its token (the"
                        + " only way to name a contact to other tools), state, scan tier, confidence and whatever"
                        + " fields this station's scans have disclosed (class, range, bearing, IFF...), plus locks,"
                        + " the firing solution and jamming. A contact this station's sensors do not hold is not"
                        + " here, and must not be guessed at.", Set.of(), true, ToolSchema.object()
                                .integer("limit", "most contacts to return, default 12", 1, 24, false).build(),
                        this::contacts),
                tool("science_status", "Read the Science console's sensor arrays and their modes.",
                        Set.of(CommandDomain.SENSORS), true, ToolSchema.none(),
                        (caller, args) -> readout(caller, "science", BridgeReadoutProjection::science)),
                tool("damage_control_status", "Read the Damage Control console's picture: open repair tasks and the"
                        + " tool each needs, hull breaches, bulkheads, and equipment that is intact but unpowered,"
                        + " with positions relative to the console.", Set.of(CommandDomain.DAMAGE_CONTROL), true,
                        ToolSchema.none(), (caller, args) -> readout(caller, "damageControl",
                                BridgeReadoutProjection::damageControl)),
                tool("systems_overview", "Read the whole-ship systems display the Captain's console shows: components"
                        + " and their condition, shield faces, power summary, reactors, compartments with pressure"
                        + " and oxygen, breaches and hull damage. Ask for one section at a time on a large ship.",
                        Set.of(CommandDomain.COMMAND), true, ToolSchema.object()
                                .choice("section", "which part", List.of("summary", "components", "shields", "power",
                                        "reactors", "compartments", "breaches", "damage"), false)
                                .integer("limit", "most rows to return, default 24", 1, 48, false).build(),
                        this::systems),
                tool("combat_status", "Read the ship's ENGAGE ALL automation as the Tactical console shows it: phase,"
                        + " rules, targets engaged, hostiles held, range to its target, and why it last stood down.",
                        Set.of(CommandDomain.WEAPONS), true, ToolSchema.none(), this::combat),
                tool("recent_fire_results", "Read the latest answers to this station's own fire and launch presses"
                        + " (hit shield, hit hull, miss, refused with its reason, launched, dud).",
                        Set.of(CommandDomain.WEAPONS), true, ToolSchema.none(),
                        (caller, args) -> seated(caller).flatMap(observer -> seats.fireResults(observer,
                                ship(caller))).map(results -> LumenToolResult.ok(JsonValue.object()
                                .put("results", RecordJson.render(results, LIMITS)).build()))
                                .orElseGet(() -> LumenToolResult.ok(JsonValue.object()
                                        .put("results", JsonValue.array(List.of()))
                                        .put("explanation", "No fire results reported to this station yet.").build()))),
                tool("voidcraft_manual", "Read the crew manual: how the ship's systems work and which station"
                        + " operates what. It is general knowledge, never the state of this ship.", Set.of(), false,
                        ToolSchema.object().choice("topic", "the topic", LumenManual.topics(), true).build(),
                        (caller, args) -> LumenToolResult.ok(JsonValue.object()
                                .put("topic", args.string("topic").orElseThrow())
                                .put("text", LumenManual.text(args.string("topic").orElseThrow())).build())));
    }

    // -----------------------------------------------------------------

    private static ComputerTool tool(String name, String description, Set<CommandDomain> domains, boolean seat,
            JsonValue.Obj schema, BiFunction<LumenCaller, JsonValue.Obj, LumenToolResult> answer) {
        LumenToolDescriptor descriptor = new LumenToolDescriptor(name, description, LumenToolKind.READ, domains, seat,
                schema);
        return new ComputerTool() {
            @Override
            public LumenToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
                return new ToolReply.Done(answer.apply(caller, arguments));
            }
        };
    }

    private static JsonValue.Obj computer(LumenCaller caller) {
        ComputerStatus status = caller.computer();
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("availability", status.availability().name())
                .put("explanation", LumenExplanations.of(status.availability()))
                .put("cores", status.cores())
                .put("coresInService", status.inService())
                .put("coresPowered", status.served())
                .put("coreHealthPercent", status.bestHealthPermille() / 10.0)
                .put("damaged", status.damaged());
        caller.seat().ifPresentOrElse(seat -> body
                        .put("station", seat.role().id())
                        .putStrings("domains", seat.domains().stream().map(Enum::name).sorted().toList()),
                () -> body.put("station", "none: not seated, so no station authority"));
        return body.build();
    }

    private LumenToolResult overview(LumenCaller caller, JsonValue.Obj args) {
        long observer = caller.actor().value();
        ShipKey ship = ship(caller);
        JsonValue.ObjBuilder body = JsonValue.object();
        Optional<ShipAlertProjection> alerts = seats.alerts(observer, ship);
        alerts.ifPresent(projection -> body.put("alertLevel", projection.shipLevel().name())
                .put("alerts", RecordJson.render(projection.entries(), LIMITS))
                .put("alertScope", projection.scope().name()));
        if (caller.seat().isPresent()) {
            seats.readout(observer, ship).ifPresent(readout -> body
                    .put("bridgeAlerts", RecordJson.render(readout.alerts(), LIMITS))
                    .put("crew", RecordJson.render(readout.crew(), LIMITS))
                    .put("yourControl", RecordJson.render(readout.control(), LIMITS)));
        }
        JsonValue.Obj built = body.build();
        if (built.members().isEmpty()) {
            return notYet();
        }
        return LumenToolResult.ok(built);
    }

    private LumenToolResult readout(LumenCaller caller, String key,
            java.util.function.Function<BridgeReadoutProjection, Object> part) {
        return seated(caller).flatMap(observer -> seats.readout(observer, ship(caller)))
                .map(readout -> LumenToolResult.ok(JsonValue.object()
                        .put(key, RecordJson.render(part.apply(readout), LIMITS)).build()))
                .orElseGet(ReadTools::notYet);
    }

    private LumenToolResult autopilot(LumenCaller caller, JsonValue.Obj args) {
        AutopilotView view = autopilot.apply(ship(caller));
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("mode", view.mode().name())
                .put("status", view.status().name())
                .put("destination", RecordJson.render(view.destination(), LIMITS))
                .put("distanceMetres", RecordJson.render(view.distanceMetres(), LIMITS))
                .put("bearingDegrees", RecordJson.render(view.bearingDegrees(), LIMITS))
                .put("etaSeconds", RecordJson.render(view.etaSeconds(), LIMITS))
                .put("standoffMetres", view.standoffMetres())
                .put("lastRelease", RecordJson.render(view.lastRelease(), LIMITS));
        view.target().ifPresent(target -> {
            // A target token means something only in the picture of the seat that chose it (ADR-0031).
            if (pictureOf(caller).filter(observer -> observer == target.observer().value()).isPresent()) {
                body.put("targetContactToken", target.contact().value());
            } else {
                body.put("target", "a contact selected at another seat");
            }
        });
        return LumenToolResult.ok(body.build());
    }

    private LumenToolResult contacts(LumenCaller caller, JsonValue.Obj args) {
        int limit = args.number("limit").map(BigDecimal::intValue).orElse(12);
        Optional<ScienceProjection> picture = pictureOf(caller).flatMap(seats::science);
        if (picture.isEmpty()) {
            return LumenToolResult.ok(JsonValue.object()
                    .put("contacts", JsonValue.array(List.of()))
                    .put("explanation", "This station's sensors hold no picture yet.").build());
        }
        return LumenToolResult.ok(JsonValue.object()
                .put("picture", RecordJson.render(picture.get(), new RecordJson.Limits(LIMITS.maxDepth(), limit,
                        LIMITS.maxStringChars()))).build());
    }

    private LumenToolResult systems(LumenCaller caller, JsonValue.Obj args) {
        Optional<ShipSystemsProjection> display = seated(caller).flatMap(observer -> seats.systems(observer,
                ship(caller)));
        if (display.isEmpty()) {
            return notYet();
        }
        ShipSystemsProjection projection = display.get();
        int limit = args.number("limit").map(BigDecimal::intValue).orElse(24);
        RecordJson.Limits limits = new RecordJson.Limits(LIMITS.maxDepth(), limit, LIMITS.maxStringChars());
        String section = args.string("section").orElse("summary");
        JsonValue.ObjBuilder body = JsonValue.object().put("section", section);
        switch (section) {
            case "components" -> body.put("components", RecordJson.render(projection.components(), limits))
                    .put("omitted", projection.omittedComponents());
            case "shields" -> body.put("shields", RecordJson.render(projection.shields(), limits));
            case "power" -> body.put("power", RecordJson.render(projection.power(), limits));
            case "reactors" -> body.put("reactors", RecordJson.render(projection.reactors(), limits))
                    .put("omitted", projection.omittedReactors());
            case "compartments" -> body.put("compartments", RecordJson.render(projection.compartments(), limits))
                    .put("omitted", projection.omittedCompartments());
            case "breaches" -> body.put("breaches", RecordJson.render(projection.breaches(), limits))
                    .put("omitted", projection.omittedBreaches());
            case "damage" -> body.put("damage", RecordJson.render(projection.damage(), limits));
            default -> body
                    .put("power", RecordJson.render(projection.power(), limits))
                    .put("shields", RecordJson.render(projection.shields(), limits))
                    .put("reactorCount", projection.reactors().size() + projection.omittedReactors())
                    .put("componentCount", projection.components().size() + projection.omittedComponents())
                    .put("breachCount", projection.breaches().size() + projection.omittedBreaches());
        }
        return LumenToolResult.ok(body.build());
    }

    private LumenToolResult combat(LumenCaller caller, JsonValue.Obj args) {
        EngageAllAutomation.View view = engagement.apply(ship(caller));
        return LumenToolResult.ok(JsonValue.object()
                .put("phase", view.phase().name())
                .put("rules", view.rules().name())
                .put("lastEnd", RecordJson.render(view.lastEnd(), LIMITS))
                .put("targetsEngaged", view.targetsEngaged())
                .put("hostilesHeld", view.hostilesHeld())
                .put("targetRangeMetres", RecordJson.render(view.targetRangeMetres(), LIMITS))
                .build());
    }

    private static Optional<Long> seated(LumenCaller caller) {
        return caller.seat().map(seat -> caller.actor().value());
    }

    /**
     * The sensor observer a seat's picture is kept under: its session's id (the sensor ledger's key), which is the
     * player's own id at a console and the link's at a shipboard link (ADR-0137 D5). Readouts, alerts and fire
     * results are delivered per player and read through {@link #seated}.
     */
    private static Optional<Long> pictureOf(LumenCaller caller) {
        return caller.seat().map(seat -> seat.session().session());
    }

    private static ShipKey ship(LumenCaller caller) {
        return caller.ship().orElseThrow();
    }

    private static LumenToolResult notYet() {
        return LumenToolResult.of(LumenToolStatus.OK, "This station has not been sent that readout yet (it arrives"
                + " a moment after sitting down); ask again shortly.");
    }
}
