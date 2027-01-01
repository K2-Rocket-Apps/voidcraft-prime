package dev.voidcraft.adapter.fabric.computer;

import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.integer;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.number;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.optionalInteger;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.refuse;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.region;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.string;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.submit;
import static dev.voidcraft.adapter.fabric.computer.ConsoleTools.tool;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleAction;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The ship computer's console actions for the systems added after the first catalog (ADR-0136 D5): hull defense
 * (ADR-0148), routes and planet orbits (Issues #41, #42), hover, shield reinforcement and transport-window policy,
 * doors, airlocks and breakers, repair drones (#803), the Automation Console's switches (ADR-0147) and the
 * transporter's power and standby (ADR-0152). Each is exactly the command a console key sends, from the speaker's
 * console or the ship's computer seat, and the pipeline decides it against the seat's role, lease and claims.
 *
 * <p>Some keys are left out on purpose: the computer starts no involuntary transport, never authorizes one, never
 * releases the brig, and never acknowledges a vacuum landing for a passenger. Each of those stands for a person's
 * own consent or the Captain's judgement, which a voice order relayed through the computer must not stand in for.
 */
final class ConsoleSystemTools {

    /** Earth, the one body bound today, as {@code /helm orbit} names it. */
    static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");

    private static final List<String> FACES = List.of("pos_x", "neg_x", "pos_y", "neg_y", "pos_z", "neg_z");
    private static final List<String> DRONE_ORDERS = List.of("launch", "recall", "pause", "resume", "service",
            "recall_all", "auto_on", "auto_off");

    private ConsoleSystemTools() {
    }

    static List<ComputerTool> all() {
        return List.of(
                // --- Defense (ADR-0148) ---
                tool("defense_order", "The Defense console's keys: polarize the hull on or off, its power level"
                        + " 1-4, and stealth off, camouflage (no shields, half polarization, can fire) or cloak (no"
                        + " shields or polarization, weapons locked, unseen).", Set.of(CommandDomain.DEFENSE),
                        ToolSchema.object()
                                .bool("polarize", "hull polarization on or off", false)
                                .integer("level", "polarization power 1-4", 1, 4, false)
                                .choice("stealth", "stealth mode", List.of("off", "camouflage", "cloak"), false)
                                .build(),
                        ConsoleSystemTools::defense),
                // --- Navigation: routes and planets (Issues #41, #42) ---
                tool("navigation_set_route", "Confirm the route the server plans now from her charts to a"
                        + " destination key from navigation_map, or clear her route. A warp leg then needs warp_order"
                        + " arm.", Set.of(CommandDomain.NAVIGATION), ToolSchema.object()
                                .string("destination", "a place key", 140, false)
                                .choice("preference", "default fastest", List.of("fastest", "safest"), false)
                                .bool("clear", "clear the route instead", false).build(),
                        ConsoleSystemTools::route),
                tool("planet_orbit", "Ask to enter a planet's orbit (from rendezvous range, above the point beneath"
                        + " her or a chart point), leave it (from upper orbit) or cancel.",
                        Set.of(CommandDomain.NAVIGATION), ToolSchema.object()
                                .choice("action", "what to ask", List.of("enter", "leave", "cancel"), true)
                                .string("body", "default voidcraft:sol/earth", 140, false)
                                .choice("face", "chart point face", FACES, false)
                                .number("u", "chart point u", -1, 1, false)
                                .number("v", "chart point v", -1, 1, false).build(),
                        ConsoleSystemTools::planet),
                // --- Helm and shields ---
                tool("helm_hover_mode", "Hover Up/Down speed: full, or fine for landing and docking.",
                        Set.of(CommandDomain.FLIGHT), ToolSchema.object()
                                .choice("mode", "the mode", List.of("full", "fine"), true).build(),
                        c -> submit(StationCommandKinds.HELM_SET_VERTICAL_MODE, CommandTarget.NONE,
                                new CommandPayload.HelmVerticalPayload(Optional.of(HoverVertical.valueOf(
                                        string(c, "mode").toUpperCase(Locale.ROOT)))))),
                tool("shield_reinforce", "Set one shield face's reinforcement, 0-100%.",
                        Set.of(CommandDomain.SHIELDS), ToolSchema.object()
                                .choice("face", "the face", List.of("forward", "aft", "port", "starboard", "dorsal",
                                        "ventral"), true)
                                .integer("percent", "0-100", 0, 100, true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_REINFORCEMENT,
                                new CommandTarget.OnRegion(region(c)),
                                new CommandPayload.ShieldReinforcementPayload(integer(c, "percent") * 10))),
                tool("shield_window_policy", "Whether friendly transporters' shield-window requests are approved"
                        + " by themselves.", Set.of(CommandDomain.SHIELDS), ToolSchema.object()
                                .bool("auto_approve", "approve by themselves", true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_WINDOW_POLICY, CommandTarget.NONE,
                                new CommandPayload.TransportWindowPolicyPayload(
                                        c.arguments().bool("auto_approve").orElseThrow()))),
                // --- Damage Control and Engineering: doors, airlocks, breakers ---
                tool("door_airlock_order", "A door (open, close, automatic) or airlock (cycle to interior or"
                        + " exterior), numbered as ship_system_status fixtures lists them.",
                        Set.of(CommandDomain.DAMAGE_CONTROL), ToolSchema.object()
                                .choice("fixture", "which kind", List.of("door", "airlock"), true)
                                .integer("number", "1 first", 1, ComputerViews.MAX_PER_KIND, true)
                                .choice("order", "the order", List.of("open", "close", "automatic", "interior",
                                        "exterior"), true).build(),
                        ConsoleSystemTools::doorOrAirlock),
                tool("breaker_order", "Close or open a breaker, numbered as ship_system_status fixtures lists"
                        + " them; or turn the life support lock off until power returns.",
                        Set.of(CommandDomain.POWER), ToolSchema.object()
                                .choice("order", "breaker (default) or life_support_lock_off",
                                        List.of("breaker", "life_support_lock_off"), false)
                                .integer("number", "1 first, for a breaker", 1, ComputerViews.MAX_PER_KIND, false)
                                .bool("closed", "true feeds, false isolates", false).build(),
                        ConsoleSystemTools::breaker),
                // --- Repair drones (#803) ---
                tool("drone_order", "The Drones tab's keys: one drone (by its number from ship_system_status"
                        + " drones) launch, recall, pause, resume or service; or recall_all, auto_on, auto_off.",
                        Set.of(CommandDomain.DAMAGE_CONTROL), ToolSchema.object()
                                .choice("order", "the order", DRONE_ORDERS, true)
                                .integer("drone", "for one drone's order", 1, 255, false).build(),
                        ConsoleSystemTools::drone),
                // --- Automation Console (ADR-0147) ---
                tool("automation_switch", "Switch an automation on or off. Rules are written at the console.",
                        Set.of(CommandDomain.AUTOMATION), ToolSchema.object()
                                .choice("automation", "which", List.of("return_fire", "course_keeper",
                                        "custom_rules", "warp_follow_pursuit", "warp_follow_engage"), true)
                                .bool("on", "on or off", true).build(),
                        c -> submit(StationCommandKinds.AUTOMATION_REQUEST_EDIT, CommandTarget.NONE,
                                new CommandPayload.AutomationEditPayload(new AutomationEdit.SetSwitch(
                                        AutomationSwitch.valueOf(string(c, "automation").toUpperCase(Locale.ROOT)),
                                        c.arguments().bool("on").orElseThrow())))),
                // --- Transporter power and standby (ADR-0152) ---
                tool("transporters_power", "Engineering powers the ship's transporters, or stands them down.",
                        Set.of(CommandDomain.POWER), ToolSchema.object()
                                .bool("on", "on or off", true).build(),
                        c -> submit(StationCommandKinds.TRANSPORTER_SET_ENABLED, CommandTarget.NONE,
                                new CommandPayload.TransportersEnabledPayload(c.arguments().bool("on")
                                        .orElseThrow()))),
                tool("transporter_standby", "The transporter console's standby key.",
                        Set.of(CommandDomain.TRANSPORTER), ToolSchema.object()
                                .bool("standby", "true for standby", true).build(),
                        c -> ConsoleTools.withInstallation(c, installation -> submit(
                                StationCommandKinds.TRANSPORTER_SET_STANDBY, CommandTarget.NONE,
                                new CommandPayload.TransporterStandbyPayload(installation.core(),
                                        c.arguments().bool("standby").orElseThrow())))));
    }

    /** The Defense console's keys in the order a crew presses them: the level, polarization, then stealth. */
    private static ConsoleActionTool.Plan defense(ConsoleActionTool.Context c) {
        List<ConsoleActionTool.Plan.Submit> steps = new java.util.ArrayList<>();
        optionalInteger(c, "level").ifPresent(level -> steps.add(new ConsoleActionTool.Plan.Submit(
                StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER, CommandTarget.NONE,
                new CommandPayload.DefensePowerPayload(level))));
        c.arguments().bool("polarize").ifPresent(on -> steps.add(new ConsoleActionTool.Plan.Submit(
                StationCommandKinds.DEFENSE_SET_POLARIZATION, CommandTarget.NONE,
                new CommandPayload.DefensePolarizationPayload(on))));
        c.arguments().string("stealth").ifPresent(mode -> steps.add(new ConsoleActionTool.Plan.Submit(
                StationCommandKinds.DEFENSE_SET_STEALTH, CommandTarget.NONE,
                new CommandPayload.DefenseStealthPayload(StealthMode.valueOf(mode.toUpperCase(Locale.ROOT))))));
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("give 'polarize', 'level' or 'stealth'");
        }
        return steps.size() == 1 ? steps.get(0) : new ConsoleActionTool.Plan.Sequence(steps);
    }

    /**
     * The route the star map would confirm: the server's own plan for this destination now, with the catalog
     * revision and digest it was planned under, so the handler confirms exactly that route or says it changed.
     */
    private static ConsoleActionTool.Plan route(ConsoleActionTool.Context c) {
        if (c.arguments().bool("clear").orElse(false)) {
            return submit(StationCommandKinds.NAV_SET_ROUTE, CommandTarget.NONE, CommandPayload.RoutePayload.clear());
        }
        CelestialKey destination = key(c.arguments().string("destination")
                .orElseThrow(() -> new IllegalArgumentException("give 'destination', or 'clear': true")));
        RoutePreference preference = RoutePreference.valueOf(c.arguments().string("preference").orElse("fastest")
                .toUpperCase(Locale.ROOT));
        var maps = BridgeStationBridge.navMaps();
        if (maps.isEmpty()) {
            return refuse("The ship's navigation is not running right now.");
        }
        NavMapView view = maps.orElseThrow().apply(c.ship(),
                new NavMapRequest(Optional.of(destination), Optional.of(destination), 0));
        Optional<NavMapView.Selection> selection = view.selection()
                .filter(chosen -> chosen.place().key().equals(destination));
        if (selection.isEmpty()) {
            return refuse("Her charts hold no destination " + destination + ". Read navigation_map.");
        }
        if (!selection.orElseThrow().routable()) {
            return refuse("Her charts do not let her plan a route to " + selection.orElseThrow().place().name()
                    + " yet.");
        }
        Optional<NavMapView.RouteOption> option = selection.orElseThrow().options().stream()
                .filter(candidate -> candidate.preference() == preference).findFirst();
        if (option.isEmpty()) {
            return refuse("There is no " + preference.name().toLowerCase(Locale.ROOT) + " route to "
                    + selection.orElseThrow().place().name() + ".");
        }
        if (option.orElseThrow().fault().isPresent()) {
            return refuse("No route to " + selection.orElseThrow().place().name() + ": "
                    + option.orElseThrow().fault().orElseThrow().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + ".");
        }
        return submit(StationCommandKinds.NAV_SET_ROUTE, CommandTarget.NONE, new CommandPayload.RoutePayload(
                Optional.of(destination), preference, view.catalogRevision(), option.orElseThrow().digest()));
    }

    private static ConsoleActionTool.Plan planet(ConsoleActionTool.Context c) {
        PlanetTransition.Intent intent = switch (string(c, "action")) {
            case "enter" -> PlanetTransition.Intent.ENTER_ORBIT;
            case "leave" -> PlanetTransition.Intent.LEAVE_ORBIT;
            default -> PlanetTransition.Intent.CANCEL;
        };
        CelestialKey body = c.arguments().string("body").map(ConsoleSystemTools::key).orElse(EARTH);
        Optional<String> face = c.arguments().string("face");
        Optional<PlanetTransition.Target> target = Optional.empty();
        if (face.isPresent()) {
            if (intent != PlanetTransition.Intent.ENTER_ORBIT) {
                throw new IllegalArgumentException("only enter takes a chart point");
            }
            target = Optional.of(new PlanetTransition.Target(CubeFace.valueOf(face.get().toUpperCase(Locale.ROOT)),
                    number(c, "u"), number(c, "v")));
        }
        return submit(StationCommandKinds.NAV_PLANET_TRANSITION, CommandTarget.NONE,
                new CommandPayload.PlanetTransitionPayload(intent, body, target));
    }

    private static ConsoleActionTool.Plan doorOrAirlock(ConsoleActionTool.Context c) {
        boolean door = string(c, "fixture").equals("door");
        String order = string(c, "order");
        int number = integer(c, "number");
        AutomationActionKind kind = door ? AutomationActionKind.DOOR : AutomationActionKind.AIRLOCK;
        Optional<ComputerViews.Fixture> fixture = ComputerViews.fixture(c.ship(), kind, number);
        if (fixture.isEmpty()) {
            return refuse("This ship has no " + (door ? "door " : "airlock ") + number
                    + ". Read ship_system_status fixtures.");
        }
        CommandTarget target = new CommandTarget.OnComponent(new ComponentKey(fixture.orElseThrow().component()));
        if (door) {
            if (!List.of("open", "close", "automatic").contains(order)) {
                throw new IllegalArgumentException("a door takes open, close or automatic");
            }
            return submit(StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, target,
                    new CommandPayload.DoorControlPayload(DoorControlCommand.valueOf(order.toUpperCase(Locale.ROOT))));
        }
        if (!List.of("interior", "exterior").contains(order)) {
            throw new IllegalArgumentException("an airlock takes interior or exterior");
        }
        return submit(StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK, target,
                new CommandPayload.AirlockCyclePayload(AirlockSide.valueOf(order.toUpperCase(Locale.ROOT))));
    }

    /** A breaker by its fixture number, or the life support lock-off order. */
    private static ConsoleActionTool.Plan breaker(ConsoleActionTool.Context c) {
        if (c.arguments().string("order").filter("life_support_lock_off"::equals).isPresent()) {
            return submit(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK, new CommandTarget.OnShip(c.ship()),
                    new CommandPayload.LifeSupportLockReleasePayload());
        }
        int number = integer(c, "number");
        boolean closed = c.arguments().bool("closed")
                .orElseThrow(() -> new IllegalArgumentException("missing 'closed'"));
        return ComputerViews.fixture(c.ship(), AutomationActionKind.BREAKER, number)
                .map(breaker -> submit(StationCommandKinds.POWER_REQUEST_BREAKER,
                        new CommandTarget.OnComponent(new ComponentKey(breaker.component())),
                        new CommandPayload.BreakerPayload(closed)))
                .orElseGet(() -> refuse("This ship has no breaker " + number + ". Read ship_system_status fixtures."));
    }

    /** One Drones tab key, resolved against the report the tab itself is drawn from. */
    private static ConsoleActionTool.Plan drone(ConsoleActionTool.Context c) {
        String order = string(c, "order");
        Optional<Integer> number = optionalInteger(c, "drone");
        DroneConsoleAction action;
        long argument = 0;
        switch (order) {
            case "launch" -> action = DroneConsoleAction.LAUNCH;
            case "recall" -> action = DroneConsoleAction.RECALL;
            case "pause" -> action = DroneConsoleAction.PAUSE;
            case "resume" -> action = DroneConsoleAction.RESUME;
            case "service" -> action = DroneConsoleAction.SERVICE;
            case "recall_all" -> action = DroneConsoleAction.RECALL_ALL;
            case "auto_on" -> {
                action = DroneConsoleAction.AUTO;
                argument = 1;
            }
            default -> action = DroneConsoleAction.AUTO;
        }
        boolean perDrone = List.of("launch", "recall", "pause", "resume", "service").contains(order);
        if (perDrone && number.isEmpty()) {
            throw new IllegalArgumentException(order + " needs 'drone'");
        }
        Optional<dev.voidcraft.model.drone.DroneConsoleReport> report = DroneConsoleNetwork.report(c.ship());
        if (report.isEmpty()) {
            return refuse("This ship has no repair drones.");
        }
        int slot = number.orElse(0);
        Optional<dev.voidcraft.model.drone.DroneCommand> command = action.order(report.orElseThrow(), slot, argument);
        if (command.isEmpty()) {
            return refuse(perDrone ? "This ship has no drone " + slot + ". Read ship_system_status drones."
                    : "The Drones tab cannot take that order now.");
        }
        return submit(action.kind, CommandTarget.NONE, new CommandPayload.DronePayload(command.orElseThrow()));
    }

    /**
     * @param text a key as {@code namespace:path}
     * @return the key
     */
    static CelestialKey key(String text) {
        String trimmed = text.trim().toLowerCase(Locale.ROOT);
        int colon = trimmed.indexOf(':');
        if (colon <= 0 || colon == trimmed.length() - 1) {
            throw new IllegalArgumentException("a key is namespace:path, such as voidcraft:sol/earth");
        }
        return new CelestialKey(trimmed.substring(0, colon), trimmed.substring(colon + 1));
    }
}
