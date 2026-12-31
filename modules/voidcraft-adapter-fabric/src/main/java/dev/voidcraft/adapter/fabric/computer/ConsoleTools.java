package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The ship computer's console actions (ADR-0136 D5): each is exactly one registered command kind, or one console key,
 * that a seated operator could already send by hand. None reaches an outcome no key can reach, and none carries
 * authority: the seat's role, claims and lease decide every one.
 *
 * <p>Components are named the way the consoles name them — reactor 1, sensor array 2, tractor emitter T3, weapon slot
 * 4 — in the order the consoles list them, so "the second reactor" means the same thing on the screen and to Lumen.
 * Contacts are named by the seat's own per-observer token, which the contact tools report.
 */
public final class ConsoleTools {

    private static final List<String> REGIONS = List.of("forward", "aft", "port", "starboard", "dorsal", "ventral");
    /**
     * The Helm's warp orders, the ways the warp panel's keys set and its factor keys (AGENTS.md's Lumen rule, review
     * 2026-12-28; ADR-0185): each is the {@code warp.helm} command its key sends.
     */
    static final List<String> WARP_ORDERS = List.of("arm", "engage", "abort", "resume", "return", "normal",
            "transwarp", "riptide", "factor", "intercept", "slipstream", "slipstream_cancel");
    /** ADR-0187: the sides a chaser breaks into a bubble on, the chase page's side keys, in the payload's order. */
    static final List<String> SIDES = List.of("behind", "above", "below");

    /** The Target page's aims, as {@code weapons_designate}'s {@code aim} choice names them (plan 3.1). */
    private static final List<String> AIMS = List.of("centre", "weapons", "shields", "engines", "power", "sensors",
            "science_mark", "bow_lower", "bow_upper", "midships_lower", "midships_upper", "stern_lower",
            "stern_upper", "defense", "support", "ewar", "disable_ship", "spread_ship");

    private static dev.voidcraft.model.targeting.AimSpec aimOf(String name) {
        return switch (name) {
            case "centre" -> dev.voidcraft.model.targeting.AimSpec.centre();
            case "defense", "support", "ewar" -> new dev.voidcraft.model.targeting.AimSpec.Salvo(
                    dev.voidcraft.model.targeting.TargetGroup.valueOf(name.toUpperCase(Locale.ROOT)).bit());
            case "disable_ship", "spread_ship" -> new dev.voidcraft.model.targeting.AimSpec.Salvo(
                    dev.voidcraft.model.targeting.AimSpec.Salvo.SHIP
                            | (name.equals("spread_ship") ? dev.voidcraft.model.targeting.AimSpec.Salvo.SPREAD : 0));
            case "science_mark" -> dev.voidcraft.model.targeting.AimSpec.scienceMark();
            case "weapons" -> system(dev.voidcraft.model.targeting.TargetSystem.WEAPONS);
            case "shields" -> system(dev.voidcraft.model.targeting.TargetSystem.SHIELDS);
            case "engines" -> system(dev.voidcraft.model.targeting.TargetSystem.PROPULSION);
            case "power" -> system(dev.voidcraft.model.targeting.TargetSystem.POWER);
            case "sensors" -> system(dev.voidcraft.model.targeting.TargetSystem.SENSORS);
            default -> new dev.voidcraft.model.targeting.AimSpec.Area(
                    dev.voidcraft.model.targeting.HullArea.valueOf(name.toUpperCase(Locale.ROOT)));
        };
    }

    private static dev.voidcraft.model.targeting.AimSpec system(dev.voidcraft.model.targeting.TargetSystem system) {
        return new dev.voidcraft.model.targeting.AimSpec.SystemClass(system);
    }

    private static ConsoleActionTool.Plan sensorMode(ConsoleActionTool.Context c) {
        String mode = string(c, "mode");
        Optional<Integer> array = optionalInteger(c, "array");
        OptionalLong token = optionalLong(c, "contact_token");
        Optional<Integer> region = optionalInteger(c, "region");
        Optional<Integer> part = optionalInteger(c, "subsystem_index");
        if (mode.equals("mark")) {
            if (token.isEmpty() || token.getAsLong() <= 0) {
                return refuse("A mark needs this Science seat's contact_token.");
            }
            if (array.isPresent() || region.isPresent()) {
                return refuse("A mark takes a contact_token and subsystem_index, no array or region.");
            }
            return submit(StationCommandKinds.SENSOR_MARK_SUBSYSTEM, CommandTarget.NONE,
                    new CommandPayload.SubsystemMarkPayload(token.getAsLong(),
                            part.map(OptionalInt::of).orElse(OptionalInt.empty())));
        }
        if (part.isPresent()) {
            return refuse("Only a mark takes a subsystem_index.");
        }
        if (mode.equals("focus")) {
            if (token.isEmpty() || token.getAsLong() <= 0 || array.isPresent()) {
                return refuse("Focus needs this Science seat's contact_token and no array number.");
            }
            var areas = dev.voidcraft.model.targeting.HullArea.values();
            if (region.isPresent() && (region.get() < 0 || region.get() >= areas.length)) {
                return refuse("Choose region 0 to 5, or omit it for automatic selection.");
            }
            var aim = region.isPresent() ? new dev.voidcraft.model.targeting.AimSpec.Area(areas[region.get()])
                    : dev.voidcraft.model.targeting.AimSpec.centre();
            return submit(StationCommandKinds.SENSOR_SET_SCAN_FOCUS, CommandTarget.NONE,
                    new CommandPayload.TargetSelectionPayload(token.getAsLong(), aim));
        }
        if (array.isEmpty() || token.isPresent() || region.isPresent()) {
            return refuse("An array mode needs one array number and no contact or region.");
        }
        List<Long> arrays = c.status().sensorArrayComponentKeys(c.ship());
        int index = array.get();
        if (index < 1 || index > arrays.size()) {
            return refuse("This ship has no sensor array " + index + ".");
        }
        return submit(StationCommandKinds.SENSOR_SET_MODE,
                new CommandTarget.OnComponent(new ComponentKey(arrays.get(index - 1))),
                new CommandPayload.SensorModePayload(SensorMode.valueOf(mode.toUpperCase(Locale.ROOT))));
    }

    private ConsoleTools() {
    }

    /**
     * Every console action, in the order a model is shown them.
     *
     * @return the tools
     */
    public static List<ComputerTool> all() {
        List<ComputerTool> all = new java.util.ArrayList<>(consoles());
        all.addAll(ComputerControlTools.all());
        return List.copyOf(all);
    }

    private static List<ComputerTool> consoles() {
        List<ComputerTool> all = new java.util.ArrayList<>(stations());
        all.addAll(transporter());
        all.addAll(ConsoleSystemTools.all());
        return List.copyOf(all);
    }

    /**
     * The transporter's actions (ADR-0152 Amendment 10, plan section 17.2): each the command a Transporter Operations
     * console key sends, on the ship's first installation. Pads are numbered as the console lists them; no tool takes
     * coordinates, and none starts an involuntary transport.
     */
    private static List<ComputerTool> transporter() {
        return List.of(
                tool("transporter_select_target", "Choose the transporter's source and destination pads on this ship,"
                        + " numbered as transporter_status lists them.", Set.of(CommandDomain.TRANSPORTER),
                        ToolSchema.object()
                                .integer("source_pad", "the pad passengers leave from", 1, 16, true)
                                .integer("destination_pad", "the pad they arrive on", 1, 16, true).build(),
                        c -> withInstallation(c, installation -> {
                            int source = (int) longValue(c, "source_pad");
                            int destination = (int) longValue(c, "destination_pad");
                            if (source > installation.pads().size() || destination > installation.pads().size()
                                    || source == destination) {
                                return new ConsoleActionTool.Plan.Refuse("There is no such pair of pads in service.");
                            }
                            return submit(StationCommandKinds.TRANSPORTER_SELECT_TARGET, CommandTarget.NONE,
                                    new CommandPayload.TransporterTargetPayload(installation.core(),
                                            installation.pads().get(source - 1),
                                            installation.pads().get(destination - 1)));
                        })),
                tool("transporter_choose", "Choose the transporter's destination from what its console offers: a"
                        + " ship, a landing site, a station or its site, or a beacon, by the token transporter_targets"
                        + " gives (for example \"ship 2\" or \"marker 3\"). The passenger leaves from the chosen"
                        + " source pad. Only what the console offers can be chosen.",
                        Set.of(CommandDomain.TRANSPORTER),
                        ToolSchema.object().string("target", "a token from transporter_targets", 16, true).build(),
                        ConsoleTools::chooseTarget),
                tool("transporter_lock", "Lock the transporter on its chosen target.",
                        Set.of(CommandDomain.TRANSPORTER), ToolSchema.none(),
                        c -> withInstallation(c, installation -> submit(StationCommandKinds.TRANSPORTER_LOCK,
                                CommandTarget.NONE, new CommandPayload.TransporterCorePayload(installation.core())))),
                tool("transporter_energize", "Energize: beam whoever stands on the chosen source pad to the chosen"
                        + " destination once the lock is stable and the capacitor full. State the destination to the"
                        + " speaker first when they did not name it.", Set.of(CommandDomain.TRANSPORTER),
                        ToolSchema.none(), c -> withInstallation(c, installation -> submit(
                                StationCommandKinds.TRANSPORTER_ENERGIZE, CommandTarget.NONE,
                                new CommandPayload.TransporterEnergizePayload(installation.core(), 0)))),
                tool("transporter_abort", "Abort the transporter's operation before the moment of transport.",
                        Set.of(CommandDomain.TRANSPORTER), ToolSchema.none(),
                        c -> withInstallation(c, installation -> submit(StationCommandKinds.TRANSPORTER_ABORT,
                                CommandTarget.NONE, new CommandPayload.TransporterCorePayload(installation.core())))),
                // Issue #43 (ADR-0171 D4): the warp drive's orders, the station commands the warp panel sends.
                tool("warp_order", "Helm warp orders: arm (check her systems, charge for the confirmed route's warp"
                        + " leg); engage (once the field is full and Engineering confirmed); abort (drop out now);"
                        + " resume (on down the lane); return (back along it); normal, transwarp, riptide (how she"
                        + " goes, before arming); factor; intercept (arm for where a read field's lane ends);"
                        + " slipstream (chase a ship into her bubble, arming at rest); slipstream_cancel (before the"
                        + " break-in). Refusals say what is wrong.",
                        Set.of(CommandDomain.NAVIGATION), ToolSchema.object()
                                .choice("order", "the order", WARP_ORDERS, true)
                                .integer("factor", "for factor", 1, 9, false)
                                .integer("handle", "intercept: from ship_system_status scanner; slipstream: its chase",
                                        1, Integer.MAX_VALUE, false)
                                .choice("side", "slipstream; default behind", SIDES, false)
                                .build(),
                        c -> switch (string(c, "order")) {
                            case "intercept" -> submit(StationCommandKinds.NAV_INTERCEPT, CommandTarget.NONE,
                                    new CommandPayload.InterceptPayload(integer(c, "handle")));
                            case "slipstream" -> submit(StationCommandKinds.NAV_SLIPSTREAM, CommandTarget.NONE,
                                    new CommandPayload.SlipstreamPayload(integer(c, "handle"), SIDES.indexOf(
                                            c.arguments().string("side").orElse("behind"))));
                            case "slipstream_cancel" -> submit(StationCommandKinds.NAV_SLIPSTREAM, CommandTarget.NONE,
                                    new CommandPayload.SlipstreamCancelPayload());
                            default -> submit(StationCommandKinds.WARP_HELM, CommandTarget.NONE, warpPayload(c));
                        }),
                tool("warp_confirm", "Engineering confirms the armed warp drive, which the Helm needs before it"
                        + " engages.", Set.of(CommandDomain.POWER), ToolSchema.none(),
                        c -> submit(StationCommandKinds.WARP_ENGINEERING, CommandTarget.NONE,
                                new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.CONFIRM))),
                // ADR-0171 Amendment 5: the emergency override, the key the Captain's warp panel holds down. From the
                // Captain's chair it is the Captain's warp.command; from anywhere else it is the Helm's warp.helm,
                // which the warp runtime accepts only on a ship with nobody in the Captain's chair.
                tool("warp_emergency", "Authorise an EMERGENCY WARP on the confirmed route, only when the speaker"
                        + " clearly orders one: it overrides Engineering's confirmation, critical condition, a mission"
                        + " kill, damaged coils and reactor heat warnings for this one warp, never her physical limits"
                        + " (working coils, power, navigation, the route, the field). A warp already charging keeps"
                        + " its field. Read ship_system_status system=warp first to say what it overrides and whether"
                        + " anything physical still stops her; then warp_order engage once the field is full.",
                        Set.of(CommandDomain.COMMAND, CommandDomain.NAVIGATION), ToolSchema.none(),
                        c -> submit(c.caller().own().filter(seat -> seat.domains().contains(CommandDomain.COMMAND))
                                .isPresent() ? StationCommandKinds.WARP_COMMAND : StationCommandKinds.WARP_HELM,
                                CommandTarget.NONE,
                                new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.EMERGENCY))),
                tool("transporter_recall_crew", "Beam a crew member home by their communicator's number from"
                        + " transporter_status. They are asked first unless they agreed in advance; an emergency"
                        + " extraction needs their emergency consent and a real emergency.",
                        Set.of(CommandDomain.TRANSPORTER), ToolSchema.object()
                                .integer("communicator", "the communicator's number", 1, Long.MAX_VALUE, true)
                                .bool("emergency", "true for an emergency extraction", false).build(),
                        c -> submit(StationCommandKinds.TRANSPORTER_RECALL_CREW, CommandTarget.NONE,
                                new CommandPayload.TransporterRecallPayload(longValue(c, "communicator"),
                                        c.arguments().bool("emergency").orElse(false)))),
                tool("shield_request_transport_window", "Stand one shield face down for a friendly transport, for 1 to"
                        + " 10 seconds. Fire passes it too while it is open.", Set.of(CommandDomain.SHIELDS),
                        ToolSchema.object()
                                .choice("face", "the shield face", REGIONS, true)
                                .integer("seconds", "how long, 1 to 10", 1, 10, true).build(),
                        c -> submit(StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW, CommandTarget.NONE,
                                new CommandPayload.TransportWindowPayload(region(c),
                                        (int) longValue(c, "seconds") * 20))));
    }

    private static CommandPayload warpPayload(ConsoleActionTool.Context c) {
        String order = string(c, "order");
        if (order.equals("factor")) {
            return new CommandPayload.WarpFactorPayload(integer(c, "factor"));
        }
        return new CommandPayload.WarpPayload(dev.voidcraft.model.warp.Warp.Intent.valueOf(
                order.toUpperCase(Locale.ROOT)));
    }

    /**
     * ADR-0152 Amendment 25: a target is chosen as the console key its row is, at the ship's first installation, so
     * the computer is refused exactly where a crew member's click would be, and in words.
     */
    private static ConsoleActionTool.Plan chooseTarget(ConsoleActionTool.Context c) {
        var source = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source();
        var view = source.flatMap(found -> found.computerView(c.ship()));
        if (source.isEmpty() || view.isEmpty() || !view.orElseThrow().bound()) {
            return new ConsoleActionTool.Plan.Refuse("This ship has no transporter.");
        }
        String token = c.arguments().string("target").orElse("");
        java.util.OptionalInt button = dev.voidcraft.adapter.fabric.transporter.TransporterTargetTokens.button(
                view.orElseThrow(), token);
        if (button.isEmpty()) {
            return new ConsoleActionTool.Plan.Refuse("The console offers nothing called \"" + token
                    + "\". Read transporter_targets for what it offers.");
        }
        java.util.Optional<dev.voidcraft.adapter.fabric.transporter.TransporterTargetTokens.Target> target =
                dev.voidcraft.adapter.fabric.transporter.TransporterTargetTokens.of(view.orElseThrow()).stream()
                        .filter(found -> found.token().equalsIgnoreCase(token.trim().replaceAll("\\s+", " ")))
                        .findFirst();
        if (target.isPresent() && target.orElseThrow().unavailable().isPresent()) {
            return new ConsoleActionTool.Plan.Refuse("The " + target.orElseThrow().label() + " cannot be chosen: "
                    + target.orElseThrow().unavailable().orElseThrow() + ".");
        }
        return source.orElseThrow().computerPress(c.ship(), button.getAsInt())
                .<ConsoleActionTool.Plan>map(press -> submit(press.kind(), CommandTarget.NONE, press.payload()))
                .orElse(new ConsoleActionTool.Plan.Refuse("The console cannot choose that now: it needs a source pad"
                        + " in service, or the target has gone."));
    }

    static ConsoleActionTool.Plan withInstallation(ConsoleActionTool.Context c,
            java.util.function.Function<dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.Installation,
                    ConsoleActionTool.Plan> plan) {
        return dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.source()
                .flatMap(source -> source.installation(c.ship())).map(plan)
                .orElse(new ConsoleActionTool.Plan.Refuse("This ship has no transporter."));
    }

    private static List<ComputerTool> stations() {
        return List.of(
                // --- Helm: flight and navigation ---
                tool("helm_set_throttle", "Set the Helm throttle lever, which is forward thrust as a share of full"
                        + " power. Takes effect through the ship's real engines; an autopilot keeps flying.",
                        Set.of(CommandDomain.FLIGHT),
                        ToolSchema.object().integer("percent", "throttle, 0 to 100 percent", 0, 100, true).build(),
                        c -> submit(StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                                new CommandPayload.HelmThrottlePayload(integer(c, "percent") * 10, false))),
                tool("helm_all_stop", "Press the Helm's ALL STOP: the ship brakes to a stop under her own thrust. It"
                        + " also releases any autopilot course.", Set.of(CommandDomain.FLIGHT), ToolSchema.none(),
                        c -> helmKey(HelmManeuvers.ALL_STOP.buttonId())),
                tool("helm_emergency_stop", "Press the Helm's EMERGENCY STOP, the hardest stop the ship can make. Use"
                        + " only when the crew asks for an emergency stop.", Set.of(CommandDomain.FLIGHT),
                        ToolSchema.none(), c -> helmKey(HelmManeuvers.EMERGENCY_STOP.buttonId())),
                tool("helm_power_distribution", "Move the Helm's power pips between engines, shields and weapons (12"
                        + " pips in all; the other two families rebalance), or put all three back to balanced.",
                        Set.of(CommandDomain.FLIGHT), ToolSchema.object()
                                .choice("family", "which family to set, or balance", List.of("engines", "shields",
                                        "weapons", "balance"), true)
                                .integer("pips", "pips for that family, 2 to 8 (ignored for balance)", 2, 8, false)
                                .build(),
                        c -> {
                            String family = string(c, "family");
                            if (family.equals("balance")) {
                                return submit(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION, CommandTarget.NONE,
                                        CommandPayload.PowerDistributionPayload.balance());
                            }
                            return submit(StationCommandKinds.HELM_SET_POWER_DISTRIBUTION, CommandTarget.NONE,
                                    new CommandPayload.PowerDistributionPayload(Optional.of(PowerFamily.valueOf(
                                            family.toUpperCase(Locale.ROOT))), optionalInteger(c, "pips")
                                            .orElseThrow(() -> new IllegalArgumentException(
                                                    "'pips' is needed for engines, shields or weapons"))));
                        }),
                tool("navigation_set_target", "Select which contact the Helm navigates to, by the contact token from"
                        + " this station's own contact list (sensor_contacts), or clear it. APPROACH, FOLLOW and"
                        + " ORBIT steer on this selection. When the crew name a ship (\"the drone\"), call"
                        + " sensor_contacts first and use its token: the crew never know tokens.",
                        Set.of(CommandDomain.NAVIGATION), ToolSchema.object()
                                .integer("contact_token", "the contact's token from this station's own list", 1,
                                        Long.MAX_VALUE, false)
                                .bool("clear", "true to clear the selection instead", false).build(),
                        c -> {
                            boolean clear = c.arguments().bool("clear").orElse(false);
                            OptionalLong token = optionalLong(c, "contact_token");
                            if (clear == token.isPresent()) {
                                throw new IllegalArgumentException("give either 'contact_token' or 'clear': true");
                            }
                            return submit(StationCommandKinds.NAV_SET_TARGET, CommandTarget.NONE,
                                    new CommandPayload.NavTargetPayload(token));
                        }),
                tool("autopilot_order", "Set autopilot. Use world coordinates for goto. Approach, follow and "
                        + "orbit accept a sensor_contacts token or use the selected contact. "
                        + "Check autopilot_status.",
                        Set.of(CommandDomain.NAVIGATION), ToolSchema.object()
                                .choice("mode", "the order", List.of("off", "hold", "cruise", "goto", "approach",
                                        "follow", "orbit"), true)
                                .number("x", "goto: world X", -30_000_000, 30_000_000, false)
                                .number("y", "goto: world Y", -20_000, 20_000, false)
                                .number("z", "goto: world Z", -30_000_000, 30_000_000, false)
                                .number("standoff_m", "approach/follow/orbit: hull-to-hull distance in metres",
                                        AutopilotOrder.MIN_STANDOFF_METRES, AutopilotOrder.MAX_STANDOFF_METRES, false)
                                .number("aspect_deg", "follow/orbit: bearing off the target, positive to port",
                                        -180, 180, false)
                                .integer("contact_token", "approach/follow/orbit: the contact's token from this"
                                        + " station's own list; selects it for the Helm first", 1, Long.MAX_VALUE,
                                        false)
                                .build(),
                        c -> {
                            ConsoleActionTool.Plan order = submit(StationCommandKinds.NAV_SET_AUTOPILOT,
                                    CommandTarget.NONE, new CommandPayload.AutopilotPayload(order(c)));
                            OptionalLong token = optionalLong(c, "contact_token");
                            if (token.isEmpty()) {
                                return order;
                            }
                            String mode = c.arguments().string("mode").orElse("");
                            if (!List.of("approach", "follow", "orbit").contains(mode)) {
                                throw new IllegalArgumentException("'contact_token' goes with approach, follow or"
                                        + " orbit");
                            }
                            // The Helm's selection first, then the order that steers on it: two key presses at
                            // the Helm, one call for the model (ADR-0141 D6).
                            return new ConsoleActionTool.Plan.Sequence(List.of(
                                    (ConsoleActionTool.Plan.Submit) submit(StationCommandKinds.NAV_SET_TARGET,
                                            CommandTarget.NONE, new CommandPayload.NavTargetPayload(token)),
                                    (ConsoleActionTool.Plan.Submit) order));
                        }),
                // --- Tactical: weapons and shields ---
                tool("weapons_designate", "Aim by local contact token. Choose aim or a disclosed "
                        + "subsystem_index. Default is centre. Sensors determine lock.",
                        Set.of(CommandDomain.WEAPONS), ToolSchema.object()
                                .integer("contact_token", "the contact's token from this station's own list", 1,
                                        Long.MAX_VALUE, true)
                                .choice("aim", "aim or ship order", AIMS, false)
                                .integer("subsystem_index", "disclosed part index", 0,
                                        255, false).build(),
                        c -> {
                            Optional<String> aim = c.arguments().string("aim");
                            Optional<Integer> index = optionalInteger(c, "subsystem_index");
                            if (aim.isPresent() && index.isPresent()) {
                                throw new IllegalArgumentException("give 'aim' or 'subsystem_index', not both");
                            }
                            long token = longValue(c, "contact_token");
                            CommandPayload.TargetSelectionPayload payload = aim.isPresent()
                                    ? new CommandPayload.TargetSelectionPayload(token, aimOf(aim.get()))
                                    : new CommandPayload.TargetSelectionPayload(token,
                                            index.map(OptionalInt::of).orElse(OptionalInt.empty()));
                            return submit(StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE, payload);
                        }),
                tool("weapons_release_designation", "Release this station's fire-control designation.",
                        Set.of(CommandDomain.WEAPONS), ToolSchema.none(),
                        c -> submit(StationCommandKinds.TARGETING_RELEASE, CommandTarget.NONE,
                                new CommandPayload.TargetReleasePayload())),
                tool("weapons_fire", "Request fire at the designation or along boresight. Slot selectors "
                        + "require slot. Read recent_fire_results for outcomes.",
                        Set.of(CommandDomain.WEAPONS), ToolSchema.object()
                                .choice("selector", "what to fire", List.of("all_bearing", "phasers", "beams",
                                        "spinal", "torpedoes", "weapon_slot", "launcher_slot"), true)
                                .integer("slot", "for weapon_slot or launcher_slot: the console's slot number", 1,
                                        BankSelector.Mount.MAXIMUM_SLOT, false)
                                .choice("aim", "where to aim", List.of("designation", "boresight",
                                        "designation_or_boresight"), false).build(),
                        c -> submit(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, new CommandTarget.OnShip(c.ship()),
                                new CommandPayload.BankFirePayload(selector(c), aim(c)))),
                tool("point_defense_mode", "Set every point-defense mount to AUTO (engages incoming torpedoes) or"
                        + " OFF.", Set.of(CommandDomain.WEAPONS), ToolSchema.object()
                                .choice("mode", "the mode", List.of("auto", "off"), true).build(),
                        c -> submit(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL, new CommandTarget.OnShip(c.ship()),
                                new CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode.valueOf(
                                        string(c, "mode").toUpperCase(Locale.ROOT))))),
                tool("engage_all", "Engage via Helm and Tactical or disengage. Pursuit needs a "
                        + "designation. Manual control cancels automation. See combat_status.",
                        Set.of(CommandDomain.WEAPONS), ToolSchema.object()
                                .choice("action", "engage or disengage", List.of("engage", "disengage"), true)
                                .choice("rules", "what it may fight", List.of("weapons_free", "hostile", "pursuit"),
                                        false).build(),
                        c -> new ConsoleActionTool.Plan.Engage(string(c, "action").equals("engage"),
                                EngagementRules.valueOf(c.arguments().string("rules").orElse("weapons_free")
                                        .toUpperCase(Locale.ROOT)))),
                tool("shields_power", "Raise (on) or lower (off) the ship's shields.", Set.of(CommandDomain.SHIELDS),
                        ToolSchema.object().bool("on", "true to raise, false to lower", true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_ENABLED, CommandTarget.NONE,
                                new CommandPayload.ShieldEnabledPayload(c.arguments().bool("on").orElseThrow()))),
                tool("shield_boost", "Boost one shield face (overcharge it to 130%) or return it to nominal. A boost"
                        + " costs power and heat.", Set.of(CommandDomain.SHIELDS), ToolSchema.object()
                                .choice("face", "the shield face", REGIONS, true)
                                .bool("boost", "true to boost, false for nominal", true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_OVERCHARGE, new CommandTarget.OnRegion(region(c)),
                                new CommandPayload.ShieldOverchargePayload(c.arguments().bool("boost").orElseThrow()
                                        ? 1300 : 1000))),
                tool("shield_frequency", "Set one shield face's frequency in GHz (1.0 to 100.0). Matching an"
                        + " attacker's weapon frequency is how a crew fights shield-breaking fire.",
                        Set.of(CommandDomain.SHIELDS), ToolSchema.object()
                                .choice("face", "the shield face", REGIONS, true)
                                .number("ghz", "frequency in GHz", 1.0, 100.0, true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_FREQUENCY, new CommandTarget.OnRegion(region(c)),
                                new CommandPayload.ShieldFrequencyPayload((int) Math.round(number(c, "ghz") * 10)))),
                tool("shield_colour", "Set the colour the ship's shield bubble shows.", Set.of(CommandDomain.SHIELDS),
                        ToolSchema.object().choice("colour", "the colour", List.of("blue", "green", "amber",
                                "violet"), true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_COLOUR, CommandTarget.NONE,
                                new CommandPayload.ShieldColourPayload(ShieldColour.valueOf(string(c, "colour")
                                        .toUpperCase(Locale.ROOT))))),
                // --- Operations / Tactical: tractor beams ---
                tool("tractor_designate", "Designate a contact for this station's tractor beams by its token from"
                        + " this station's own list; a designated beam needs a guiding lock.",
                        Set.of(CommandDomain.TRACTOR), ToolSchema.object()
                                .integer("contact_token", "token from this station's list", 1,
                                        Long.MAX_VALUE, true).build(),
                        c -> submit(StationCommandKinds.TRACTOR_SELECT_TARGET, CommandTarget.NONE,
                                new CommandPayload.TargetSelectionPayload(longValue(c, "contact_token"),
                                        OptionalInt.empty()))),
                tool("tractor_release_designation", "Release this station's tractor designation.",
                        Set.of(CommandDomain.TRACTOR), ToolSchema.none(),
                        c -> submit(StationCommandKinds.TRACTOR_RELEASE_TARGET, CommandTarget.NONE,
                                new CommandPayload.TargetReleasePayload())),
                tool("tractor_mode", "Command one tractor emitter (T1 = 1): hold, pull (reel in to 12 m), push,"
                        + " release, tow (hold at the tow length) or dock (to a hangar bay). aim designated: this"
                        + " station's designation; boresight: the first hull on the emitter's axis. Release a held"
                        + " beam before retargeting it. tractor_status reports what the ship decided.",
                        Set.of(CommandDomain.TRACTOR), ToolSchema.object()
                                .integer("emitter", "emitter, T1 = 1", 1, 12, true)
                                .choice("mode", "the mode", List.of("hold", "pull", "push", "release", "tow",
                                        "dock"), true)
                                .choice("aim", "designated or boresight", List.of("designated", "boresight"), false)
                                .build(),
                        c -> {
                            TractorMode mode = TractorMode.valueOf(string(c, "mode").toUpperCase(Locale.ROOT));
                            TractorAim aim = c.arguments().string("aim")
                                    .map(value -> TractorAim.valueOf(value.toUpperCase(Locale.ROOT)))
                                    .orElse(mode == TractorMode.RELEASE ? TractorAim.BORESIGHT : TractorAim.DESIGNATED);
                            return emitter(c).<ConsoleActionTool.Plan>map(key -> submit(
                                    StationCommandKinds.TRACTOR_SET_MODE, new CommandTarget.OnComponent(key),
                                    new CommandPayload.TractorModePayload(mode, aim)))
                                    .orElseGet(() -> refuse("This ship has no tractor emitter T"
                                            + integer(c, "emitter") + "."));
                        }),
                tool("tractor_strength", "Set one tractor emitter's strength, 10 to 100 percent.",
                        Set.of(CommandDomain.TRACTOR), ToolSchema.object()
                                .integer("emitter", "emitter, T1 = 1", 1, 12, true)
                                .integer("percent", "strength percent", 10, 100, true).build(),
                        c -> emitter(c).<ConsoleActionTool.Plan>map(key -> submit(
                                StationCommandKinds.TRACTOR_SET_STRENGTH, new CommandTarget.OnComponent(key),
                                new CommandPayload.TractorStrengthPayload(integer(c, "percent") * 10, false)))
                                .orElseGet(() -> refuse("This ship has no tractor emitter T" + integer(c, "emitter")
                                        + "."))),
                tool("tractor_length", "Set one tractor emitter's tow length in metres (clamped to her standoff"
                        + " and the beam's range).", Set.of(CommandDomain.TRACTOR), ToolSchema.object()
                                .integer("emitter", "emitter, T1 = 1", 1, 12, true)
                                .number("metres", "tow length in metres", 1, 300, true).build(),
                        c -> emitter(c).<ConsoleActionTool.Plan>map(key -> submit(
                                StationCommandKinds.TRACTOR_SET_LENGTH, new CommandTarget.OnComponent(key),
                                new CommandPayload.TractorLengthPayload((int) Math.round(number(c, "metres") * 10),
                                        false)))
                                .orElseGet(() -> refuse("This ship has no tractor emitter T" + integer(c, "emitter")
                                        + "."))),
                tool("tractor_group", "Tractor beams as one group (Operations group keys). engage (mode): the"
                        + " designated hull; release: it; release_all: every hull. switch (switch, on, emitter or"
                        + " all). level. catch_add (contact_token, mode): own crew's ships, caught in reach."
                        + " catch_remove (slot).", Set.of(CommandDomain.TRACTOR),
                        ToolSchema.object()
                                .choice("action", "what", List.of("engage", "release", "release_all",
                                        "switch", "level", "catch_add", "catch_remove"), true)
                                .choice("mode", "mode", List.of("hold", "pull", "push", "tow", "dock"), false)
                                .choice("switch", "which", List.of("arm", "stay_armed", "auto_relatch", "power"),
                                        false)
                                .bool("on", "on", false)
                                .integer("emitter", "T1 = 1", 1, 12, false)
                                .choice("level", "level", List.of("manual", "auto_group", "auto_catch"), false)
                                .integer("contact_token", "token", 1, Long.MAX_VALUE, false)
                                .integer("slot", "list slot", 1, 8, false).build(),
                        ConsoleTools::tractorGroup),
                // --- Engineering: power ---
                tool("reactor_command", "Command one reactor (1, 2, ... in the Engineering console's order): scram"
                        + " (emergency shutdown), shutdown, restart, or flush_coolant.", Set.of(CommandDomain.POWER),
                        ToolSchema.object()
                                .integer("reactor", "the reactor's number, 1 first", 1, 64, true)
                                .choice("command", "what to do", List.of("scram", "shutdown", "restart",
                                        "flush_coolant"), true).build(),
                        c -> reactor(c).<ConsoleActionTool.Plan>map(key -> switch (string(c, "command")) {
                            case "scram" -> submit(StationCommandKinds.REACTOR_SCRAM,
                                    new CommandTarget.OnComponent(key),
                                    new CommandPayload.ReactorScramPayload());
                            case "shutdown" -> submit(StationCommandKinds.REACTOR_SHUTDOWN,
                                    new CommandTarget.OnComponent(key), new CommandPayload.ReactorShutdownPayload());
                            case "restart" -> submit(StationCommandKinds.REACTOR_RESTART,
                                    new CommandTarget.OnComponent(key), new CommandPayload.ReactorRestartPayload());
                            default -> submit(StationCommandKinds.REACTOR_FLUSH_COOLANT,
                                    new CommandTarget.OnComponent(key),
                                    new CommandPayload.ReactorFlushCoolantPayload());
                        }).orElseGet(() -> refuse("This ship has no reactor " + integer(c, "reactor") + "."))),
                tool("reactor_set_output", "Set one reactor's output target in watts, or auto to let it follow"
                        + " demand.", Set.of(CommandDomain.POWER), ToolSchema.object()
                                .integer("reactor", "the reactor's number, 1 first", 1, 64, true)
                                .integer("watts", "the target in watts (omit with auto)", 0, 100_000_000, false)
                                .bool("auto", "true to follow demand", false).build(),
                        c -> {
                            boolean auto = c.arguments().bool("auto").orElse(false);
                            Optional<Integer> watts = optionalInteger(c, "watts");
                            if (auto == watts.isPresent()) {
                                throw new IllegalArgumentException("give either 'watts' or 'auto': true");
                            }
                            return reactor(c).<ConsoleActionTool.Plan>map(key -> submit(
                                    StationCommandKinds.REACTOR_SET_TARGET, new CommandTarget.OnComponent(key),
                                    new CommandPayload.ReactorSetTargetPayload(auto ? -1 : watts.orElseThrow())))
                                    .orElseGet(() -> refuse("This ship has no reactor " + integer(c, "reactor") + "."));
                        }),
                tool("shield_allocation", "Set how much priority one shield face has for power when there is not"
                        + " enough for everything.", Set.of(CommandDomain.POWER), ToolSchema.object()
                                .choice("face", "the shield face", REGIONS, true)
                                .choice("priority", "its power priority", List.of("critical", "high", "normal", "low",
                                        "shed"), true).build(),
                        c -> submit(StationCommandKinds.SHIELD_SET_ALLOCATION, new CommandTarget.OnRegion(region(c)),
                                new CommandPayload.ShieldAllocationPayload(PowerPriority.valueOf(string(c, "priority")
                                        .toUpperCase(Locale.ROOT))))),
                // --- Science: sensors ---
                // Plan 3.1's MARK is a choice here, as focus is (ADR-0192 D8): Science's sensor keys are one tool.
                tool("sensor_mode", "Set array mode, focus analysis on a contact region (omit region for auto), or"
                        + " mark a disclosed part for Tactical (omit subsystem_index to clear).",
                        Set.of(CommandDomain.SENSORS), ToolSchema.object()
                                .integer("array", "1-based array", 1, 64, false)
                                .choice("mode", "array, analysis or mark",
                                        List.of("passive", "active", "focused", "focus", "mark"), true)
                                .integer("contact_token", "focus or mark: this station's own token", 1, Long.MAX_VALUE,
                                        false)
                                .integer("region", "bow 0/1, mid 2/3, stern 4/5 (lower/upper)", 0, 5, false)
                                .integer("subsystem_index", "mark only: disclosed part index", 0, 255, false).build(),
                        ConsoleTools::sensorMode),
                // --- Tactical: survey loan and fire-control arrays (ADR-0192) ---
                tool("scan_target", "Focus one survey array on your designation until release.",
                        Set.of(CommandDomain.WEAPONS), ToolSchema.object().build(),
                        c -> submit(StationCommandKinds.SENSOR_SCAN_TARGET, CommandTarget.NONE,
                                new CommandPayload.SensorModePayload(SensorMode.FOCUSED))),
                tool("fire_control_mode", "Set one or all Tactical arrays to quiet, active or narrow "
                        + "focused operation.", Set.of(CommandDomain.WEAPONS),
                        ToolSchema.object()
                                .choice("mode", "the mode", List.of("passive", "active", "focused"), true)
                                .integer("array", "1 first; omit for all", 1, 64, false)
                                .build(),
                        c -> {
                            List<Long> arrays = c.status().fireControlArrayComponentKeys(c.ship());
                            CommandPayload payload = new CommandPayload.SensorModePayload(SensorMode.valueOf(
                                    string(c, "mode").toUpperCase(Locale.ROOT)));
                            Optional<Integer> one = optionalInteger(c, "array");
                            if (arrays.isEmpty()) {
                                return refuse("This ship has no fire-control array.");
                            }
                            if (one.isPresent()) {
                                return one.get() > arrays.size()
                                        ? refuse("This ship has no fire-control array " + one.get() + ".")
                                        : submit(StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE,
                                                new CommandTarget.OnComponent(new ComponentKey(arrays.get(one.get()
                                                        - 1))), payload);
                            }
                            List<ConsoleActionTool.Plan.Submit> steps = arrays.stream()
                                    .map(key -> (ConsoleActionTool.Plan.Submit) submit(
                                            StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE,
                                            new CommandTarget.OnComponent(new ComponentKey(key)), payload))
                                    .toList();
                            return steps.size() == 1 ? steps.get(0) : new ConsoleActionTool.Plan.Sequence(steps);
                        }),
                // --- The main viewer ---
                tool("viewscreen_view", "Change what the bridge's main viewscreen shows.",
                        Set.of(CommandDomain.VIEWSCREEN), ToolSchema.object()
                                .choice("view", "the view", List.of("forward", "aft", "port", "starboard", "up",
                                        "down", "chase", "track_on", "track_off", "zoom_in", "zoom_out", "reset"), true)
                                .build(),
                        c -> submit(StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, CommandTarget.NONE,
                                new CommandPayload.ViewerRequestPayload(viewer(string(c, "view"))))),
                // --- The Captain's console claims ---
                tool("claim_console", "As the Captain, take (or hand back) one console's controls for the Captain's"
                        + " own seat, exactly as the chair's claim keys do. Only a Captain may claim, and never over"
                        + " a control another crew member already claimed. (From the Computer Station or a link, use"
                        + " computer_take_control instead.)", Set.of(CommandDomain.COMMAND),
                        ToolSchema.object()
                                .choice("console", "whose controls", List.of("helm", "tactical", "engineering",
                                        "science", "operations", "damage_control", "transporter", "defense",
                                        "automation"), true)
                                .bool("take", "true to take, false to hand back", true).build(),
                        c -> submit(StationCommandKinds.COMMAND_CLAIM_CONSOLE, CommandTarget.NONE,
                                new CommandPayload.ConsoleClaimPayload(console(string(c, "console")),
                                        c.arguments().bool("take").orElseThrow()))));
    }

    // -----------------------------------------------------------------

    static ComputerTool tool(String name, String description, Set<CommandDomain> domains, JsonValue.Obj schema,
            ConsoleActionTool.Planner planner) {
        return new ConsoleActionTool(new LumenToolDescriptor(name, description, LumenToolKind.ACTION, domains, true,
                schema), planner);
    }

    static ConsoleActionTool.Plan submit(dev.voidcraft.model.station.StationCommandKind kind,
            CommandTarget target, CommandPayload payload) {
        return new ConsoleActionTool.Plan.Submit(kind, target, payload);
    }

    /** A Helm maneuver key's command, as the key submits it, so it works from any seat holding FLIGHT. */
    private static ConsoleActionTool.Plan helmKey(int buttonId) {
        return submit(StationCommandKinds.HELM_SET_INTENT, CommandTarget.NONE,
                new CommandPayload.HelmIntentPayload(HelmManeuvers.forButton(buttonId).orElseThrow()));
    }

    static ConsoleActionTool.Plan refuse(String explanation) {
        return new ConsoleActionTool.Plan.Refuse(explanation);
    }

    private static AutopilotOrder order(ConsoleActionTool.Context c) {
        String mode = string(c, "mode");
        double standoff = c.arguments().number("standoff_m").map(BigDecimal::doubleValue)
                .orElse(AutopilotOrder.DEFAULT_STANDOFF_METRES);
        double aspect = c.arguments().number("aspect_deg").map(BigDecimal::doubleValue).orElse(0.0);
        return switch (mode) {
            case "off" -> AutopilotOrder.OFF;
            case "hold" -> AutopilotOrder.HOLD;
            case "cruise" -> AutopilotOrder.CRUISE;
            case "goto" -> {
                Optional<BigDecimal> x = c.arguments().number("x");
                Optional<BigDecimal> y = c.arguments().number("y");
                Optional<BigDecimal> z = c.arguments().number("z");
                if (x.isEmpty() || y.isEmpty() || z.isEmpty()) {
                    throw new IllegalArgumentException("goto needs 'x', 'y' and 'z'");
                }
                yield AutopilotOrder.goTo(new WorldPoint(x.get().doubleValue(), y.get().doubleValue(),
                        z.get().doubleValue()));
            }
            case "approach" -> AutopilotOrder.approach(standoff);
            case "follow" -> aspect == 0.0 ? AutopilotOrder.follow(standoff) : AutopilotOrder.follow(standoff, aspect);
            default -> AutopilotOrder.orbit(standoff, aspect);
        };
    }

    private static BankSelector selector(ConsoleActionTool.Context c) {
        String selector = string(c, "selector");
        Optional<Integer> slot = optionalInteger(c, "slot");
        return switch (selector) {
            case "all_bearing" -> new BankSelector.AllBearing();
            case "phasers" -> new BankSelector.Family(BankFamily.PHASER);
            case "beams" -> new BankSelector.Family(BankFamily.BEAM);
            case "spinal" -> new BankSelector.Family(BankFamily.SPINAL);
            case "torpedoes" -> new BankSelector.Family(BankFamily.LAUNCHER);
            case "weapon_slot" -> new BankSelector.Mount(FireMount.WEAPON, slot.orElseThrow(
                    () -> new IllegalArgumentException("weapon_slot needs 'slot'")));
            default -> new BankSelector.Mount(FireMount.LAUNCHER, slot.orElseThrow(
                    () -> new IllegalArgumentException("launcher_slot needs 'slot'")));
        };
    }

    private static AimMode aim(ConsoleActionTool.Context c) {
        Optional<String> aim = c.arguments().string("aim");
        if (aim.isPresent()) {
            return AimMode.valueOf(aim.get().toUpperCase(Locale.ROOT));
        }
        // The console's own defaults: a torpedo needs a designation; every other key fires at the designation when
        // there is one and along the boresight when not.
        return string(c, "selector").equals("torpedoes") ? AimMode.DESIGNATION : AimMode.DESIGNATION_OR_BORESIGHT;
    }

    static ShieldRegion region(ConsoleActionTool.Context c) {
        return ShieldRegion.valueOf(string(c, "face").toUpperCase(Locale.ROOT));
    }

    private static ConsoleActionTool.Plan tractorGroup(ConsoleActionTool.Context c) {
        CommandTarget ship = new CommandTarget.OnShip(c.ship());
        Optional<TractorMode> mode = c.arguments().string("mode")
                .map(value -> TractorMode.valueOf(value.toUpperCase(Locale.ROOT)));
        return switch (string(c, "action")) {
            case "engage" -> mode.<ConsoleActionTool.Plan>map(engage -> submit(StationCommandKinds.TRACTOR_GROUP,
                    ship, new CommandPayload.TractorModePayload(engage, TractorAim.DESIGNATED)))
                    .orElseGet(() -> refuse("engage needs a mode: hold, pull, push, tow or dock."));
            case "release" -> submit(StationCommandKinds.TRACTOR_GROUP, ship,
                    new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.DESIGNATED));
            case "release_all" -> submit(StationCommandKinds.TRACTOR_SET_MODE_ALL, ship,
                    new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.BORESIGHT));
            case "switch" -> {
                Optional<String> which = c.arguments().string("switch");
                Optional<Boolean> on = c.arguments().bool("on");
                if (which.isEmpty() || on.isEmpty()) {
                    yield refuse("switch needs which switch and on.");
                }
                CommandPayload payload = new CommandPayload.TractorSwitchPayload(
                        TractorEmitterSwitch.valueOf(which.get().toUpperCase(Locale.ROOT)), on.get());
                if (optionalInteger(c, "emitter").isEmpty()) {
                    yield submit(StationCommandKinds.TRACTOR_SET_SWITCH, ship, payload);
                }
                yield emitter(c).<ConsoleActionTool.Plan>map(key -> submit(StationCommandKinds.TRACTOR_SET_SWITCH,
                        new CommandTarget.OnComponent(key), payload))
                        .orElseGet(() -> refuse("This ship has no tractor emitter T" + integer(c, "emitter") + "."));
            }
            case "level" -> c.arguments().string("level").<ConsoleActionTool.Plan>map(level -> submit(
                    StationCommandKinds.TRACTOR_SET_AUTO_LEVEL, ship, new CommandPayload.TractorAutoLevelPayload(
                            TractorAutoLevel.valueOf(level.toUpperCase(Locale.ROOT)))))
                    .orElseGet(() -> refuse("level needs manual, auto_group or auto_catch."));
            case "catch_add" -> {
                if (mode.isEmpty() || optionalLong(c, "contact_token").isEmpty()) {
                    yield refuse("catch_add needs a contact_token and a mode.");
                }
                yield submit(StationCommandKinds.TRACTOR_AUTO_CATCH, ship,
                        new CommandPayload.TractorAutoCatchPayload(longValue(c, "contact_token"), 0, mode));
            }
            default -> optionalInteger(c, "slot").<ConsoleActionTool.Plan>map(slot -> submit(
                    StationCommandKinds.TRACTOR_AUTO_CATCH, ship,
                    new CommandPayload.TractorAutoCatchPayload(0L, slot, Optional.empty())))
                    .orElseGet(() -> refuse("catch_remove needs the list slot."));
        };
    }

    private static Optional<ComponentKey> emitter(ConsoleActionTool.Context c) {
        return c.status().tractorEmitterComponentKey(c.ship(), integer(c, "emitter")).map(ComponentKey::new);
    }

    private static Optional<ComponentKey> reactor(ConsoleActionTool.Context c) {
        List<Long> reactors = c.status().reactorComponentKeys(c.ship());
        int index = integer(c, "reactor");
        return index > reactors.size() ? Optional.empty() : Optional.of(new ComponentKey(reactors.get(index - 1)));
    }

    private static ViewerRequest viewer(String view) {
        return switch (view) {
            case "forward" -> ViewerRequest.SHOW_FWD;
            case "aft" -> ViewerRequest.SHOW_AFT;
            case "port" -> ViewerRequest.SHOW_PORT;
            case "starboard" -> ViewerRequest.SHOW_STBD;
            case "up" -> ViewerRequest.SHOW_UP;
            case "down" -> ViewerRequest.SHOW_DOWN;
            case "chase" -> ViewerRequest.SHOW_CHASE;
            default -> ViewerRequest.valueOf(view.toUpperCase(Locale.ROOT));
        };
    }

    private static final Map<String, StationRole> CONSOLES = Map.of(
            "helm", StationRoles.HELM,
            "tactical", StationRoles.TACTICAL,
            "engineering", StationRoles.ENGINEERING,
            "science", StationRoles.SCIENCE,
            "operations", StationRoles.OPERATIONS,
            "damage_control", StationRoles.DAMAGE_CONTROL,
            "transporter", StationRoles.TRANSPORTER,
            "defense", StationRoles.DEFENSE,
            "automation", StationRoles.AUTOMATION);

    private static StationRole console(String name) {
        return CONSOLES.get(name);
    }

    static String string(ConsoleActionTool.Context c, String key) {
        return c.arguments().string(key).orElseThrow(() -> new IllegalArgumentException("missing '" + key + "'"));
    }

    static int integer(ConsoleActionTool.Context c, String key) {
        return optionalInteger(c, key).orElseThrow(() -> new IllegalArgumentException("missing '" + key + "'"));
    }

    static Optional<Integer> optionalInteger(ConsoleActionTool.Context c, String key) {
        return c.arguments().number(key).map(BigDecimal::intValueExact);
    }

    static long longValue(ConsoleActionTool.Context c, String key) {
        return optionalLong(c, key).orElseThrow(() -> new IllegalArgumentException("missing '" + key + "'"));
    }

    static OptionalLong optionalLong(ConsoleActionTool.Context c, String key) {
        Optional<BigDecimal> value = c.arguments().number(key);
        return value.isPresent() ? OptionalLong.of(value.get().longValueExact()) : OptionalLong.empty();
    }

    static double number(ConsoleActionTool.Context c, String key) {
        return c.arguments().number(key).map(BigDecimal::doubleValue)
                .orElseThrow(() -> new IllegalArgumentException("missing '" + key + "'"));
    }
}
