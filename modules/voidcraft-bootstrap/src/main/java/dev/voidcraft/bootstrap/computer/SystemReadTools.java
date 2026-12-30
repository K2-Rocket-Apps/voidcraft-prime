package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.computer.ComputerViews;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The ship computer's read tools for the systems added after the first catalog (ADR-0136 D5): the warp drive, the
 * star map, planet transitions, hull defense, repair drones, the Automation Console and the ship's doors, airlocks
 * and breakers. Each answers from the view the matching console or crew record already shows the crew: the warp
 * panel's progress, the Helm's own charts, the progress record the crew is sent, the Defense console's report, the
 * Drones tab's report and the Automation Console's view. None names her ship key or another ship's.
 */
final class SystemReadTools {

    /** The most rows of one list an answer carries. */
    private static final int LIMIT = 24;

    private final Function<ShipKey, Optional<Warp.Progress>> warp;
    private Function<ShipKey, Optional<dev.voidcraft.contract.warp.WarpScanProjection>> scanner =
            ship -> Optional.empty();
    private Function<ShipKey, Optional<dev.voidcraft.contract.warp.WarpChaseProjection>> chase =
            ship -> Optional.empty();
    private final Function<ShipKey, Optional<PlanetTransition.Progress>> planet;
    private final Function<ShipKey, dev.voidcraft.model.power.EmergencyPowerStatus> emergency;

    /**
     * @param warp each ship's warp progress, as her crew is told it
     * @param planet each ship's latest planet transition progress, as her crew was told it
     */
    SystemReadTools(Function<ShipKey, Optional<Warp.Progress>> warp,
            Function<ShipKey, Optional<PlanetTransition.Progress>> planet) {
        this(warp, planet, ship -> dev.voidcraft.model.power.EmergencyPowerStatus.OFF);
    }

    SystemReadTools(Function<ShipKey, Optional<Warp.Progress>> warp,
            Function<ShipKey, Optional<PlanetTransition.Progress>> planet,
            Function<ShipKey, dev.voidcraft.model.power.EmergencyPowerStatus> emergency) {
        this.emergency = Objects.requireNonNull(emergency, "emergency");
        this.warp = Objects.requireNonNull(warp, "warp");
        this.planet = Objects.requireNonNull(planet, "planet");
    }

    /**
     * ADR-0186: each ship's warp scanner picture, as her crew are sent it.
     *
     * @param scanner the pictures
     * @return this
     */
    SystemReadTools withScanner(Function<ShipKey, Optional<dev.voidcraft.contract.warp.WarpScanProjection>> scanner) {
        this.scanner = Objects.requireNonNull(scanner, "scanner");
        return this;
    }

    /**
     * ADR-0187 C9: each ship's Helm chase page, as her crew are sent it.
     *
     * @param chase the pages
     * @return this
     */
    SystemReadTools withChase(Function<ShipKey, Optional<dev.voidcraft.contract.warp.WarpChaseProjection>> chase) {
        this.chase = Objects.requireNonNull(chase, "chase");
        return this;
    }

    List<ComputerTool> all() {
        return List.of(
                tool("ship_system_status", "Read one system as its console shows it. warp: state, leg, charge,"
                        + " heat, progress, ETA, confirmation, refusal, checklist. scanner: warp fields by handle,"
                        + " wakes, INTERCEPT. chase: ships in warp to slipstream, the catch, the chase. planet: the"
                        + " latest orbit transition and any interception flown (status, distance to the capture"
                        + " line, speeds, ETA, acceleration). defense: polarization, sections, emitters, cloaks,"
                        + " breach fields, stealth, inhibitors. drones: each drone by number, bays, behaviour."
                        + " automation: switches, systems, rules, journal. fixtures: doors, airlocks and breakers by"
                        + " number. environment: sunlight and radiation outside, hull heat, shield block, shelter.",
                        Set.of(), true, ToolSchema.object().choice("system", "which", SYSTEMS, true).build(),
                        this::status),
                tool("emergency_power_status", "Read the Engineering emergency controller: mode, recovery phase,"
                        + " operations, automatic ties, manual overrides, starved equipment and network count."
                        + " This is read-only and cannot operate breakers.", Set.of(CommandDomain.POWER), true,
                        ToolSchema.none(), (caller, args) -> emergencyStatus(caller)),
                tool("navigation_map", "Read the star map from the ship's own charts: where she is, the places under"
                        + " a focus (key, tier, charted level), a selected place's fastest and safest routes, and her"
                        + " confirmed route.", Set.of(CommandDomain.NAVIGATION), true, ToolSchema.object()
                                .string("focus", "a place key to look inside; omit for where she is", 140, false)
                                .string("select", "a place key to see routes to", 140, false)
                                .integer("page", "page of places, 0 first", 0, 64, false).build(),
                        SystemReadTools::navigation));
    }

    private static final List<String> SYSTEMS = List.of("warp", "planet", "defense", "drones", "automation",
            "fixtures", "environment", "scanner", "chase");

    private LumenToolResult status(LumenCaller caller, JsonValue.Obj args) {
        ShipKey ship = ship(caller);
        String system = args.string("system").orElseThrow();
        Optional<JsonValue.Obj> body = switch (system) {
            case "warp" -> warp.apply(ship).map(SystemReadTools::warpBody);
            case "scanner" -> scanner.apply(ship).map(SystemReadTools::scannerBody);
            case "chase" -> chase.apply(ship).filter(page -> !page.equals(
                    dev.voidcraft.contract.warp.WarpChaseProjection.NONE)).map(SystemReadTools::chaseBody);
            case "planet" -> planet.apply(ship).map(SystemReadTools::planetBody);
            case "defense" -> BridgeStationBridge.defenseViews().flatMap(views -> views.apply(ship))
                    .map(SystemReadTools::defense);
            case "drones" -> DroneConsoleNetwork.report(ship).map(SystemReadTools::drones);
            case "environment" -> BridgeStationBridge.environmentViews().flatMap(views -> views.apply(ship))
                    .map(SystemReadTools::environment);
            case "automation" -> BridgeStationBridge.automationViews().map(views -> automation(views.apply(ship)));
            default -> Optional.of(fixtures(ComputerViews.fixtures(ship)));
        };
        return LumenToolResult.ok(body.orElseGet(() -> JsonValue.object().put("explanation", switch (system) {
            case "warp" -> "This ship has no warp drive running.";
            case "scanner" -> "This ship's warp scanner has not been read: she has none, or she is not in space.";
            case "chase" -> "Her warp scanner reads no ship in warp, and there is no chase.";
            case "planet" -> "No planet transition has been asked for this ship since the server started.";
            case "defense" -> "This ship has no hull defense fitted.";
            case "drones" -> "This ship has no repair drones.";
            case "environment" -> "The environmental engine has not sampled this ship, or is switched off.";
            default -> "The ship's automation is not running.";
        }).build()));
    }

    private static JsonValue.Obj environment(EnvironmentReadout r) {
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("sunlight", hundredths(r.solarMultiples()))
                .put("externalRadiationNanoGrayPerSecond", Math.round(r.externalNanoGrayPerSecond()))
                .put("crewRadiationNanoGrayPerSecond", Math.round(r.crewNanoGrayPerSecond()))
                .put("crewDoseNanoGray", r.doseNanoGray())
                .put("hullCelsius", Math.round(r.hullCelsius()))
                .put("interiorCelsius", Math.round(r.interiorCelsius()))
                .put("hottestRoomCelsius", Math.round(r.hottestCelsius()))
                .put("heatShieldPercent", r.thermalBlockPermille() / 10)
                .put("radiationShieldPercent", r.radiationBlockPermille() / 10)
                .put("heat", words(r.hullBand()))
                .put("radiation", words(r.radiationBand()));
        r.flare().ifPresent(flare -> body.put("solarFlare", JsonValue.object()
                .put("stage", words(flare.stage()))
                .put("seconds", flare.ticksRemaining() / 20)
                .build()));
        if (r.shadowPermille() > 0) {
            body.put("planetShadowPercent", r.shadowPermille() / 10);
        }
        r.shelter().ifPresent(shelter -> body.put("shelter", JsonValue.object()
                .put("name", shelter.label())
                .put("coveragePercent", shelter.coveragePermille() / 10)
                .put("unshelteredSunlight", hundredths(shelter.unshelteredSolar()))
                .build()));
        return body.build();
    }

    private static double hundredths(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private LumenToolResult emergencyStatus(LumenCaller caller) {
        var status = emergency.apply(ship(caller));
        return LumenToolResult.ok(JsonValue.object().put("mode", words(status.mode()))
                .put("phase", words(status.phase())).put("operations", status.operations())
                .put("autoClosed", status.autoClosed()).put("manualOverrides", status.manualOverrides())
                .put("starvedEquipment", status.starved()).put("networks", status.networks())
                .put("candidates", status.candidates()).build());
    }

    /** ADR-0186: exactly what the crew's picture holds, never more. */
    private static JsonValue.Obj chaseBody(dev.voidcraft.contract.warp.WarpChaseProjection page) {
        List<JsonValue> ships = new ArrayList<>();
        for (dev.voidcraft.contract.warp.WarpChaseProjection.Row row : page.rows()) {
            JsonValue.ObjBuilder each = JsonValue.object().put("handle", row.handle()).put("what", row.label());
            row.kind().ifPresent(kind -> each.put("drive", words(kind)));
            if (row.factor() != 0) {
                each.put("warpFactor", row.factor());
            }
            if (!row.toName().isEmpty()) {
                each.put("to", row.toName());
            }
            if (!row.fromName().isEmpty()) {
                each.put("from", row.fromName());
            }
            if (row.progressPermille() > 0) {
                each.put("progressPercent", row.progressPermille() / 10);
            }
            if (row.etaTicks() >= 0) {
                each.put("etaSeconds", row.etaTicks() / 20);
            }
            if (row.wakeAgeTicks() > 0) {
                each.put("wakeAgeSeconds", row.wakeAgeTicks() / 20);
            }
            row.chance().ifPresent(chance -> {
                each.put("catchable", chance.possible());
                if (chance.possible()) {
                    each.put("catchSeconds", chance.ticks() / 20).put("catchPercent", chance.permille() / 10);
                } else {
                    each.put("why", chance.why().text()).put("fix", chance.why().fix());
                }
                if (chance.yours() != 0) {
                    each.put("yourChaseFactor", chance.yours());
                }
                if (chance.hers() != 0) {
                    each.put("herChaseFactor", chance.hers());
                }
            });
            ships.add(each.build());
        }
        JsonValue.ObjBuilder body = JsonValue.object().put("chase", words(page.join()))
                .put("ships", JsonValue.array(ships)).put("bubbleHolds", page.cap());
        if (page.chased() != -1) {
            body.put("chased", page.chased()).put("side", words(page.side())).put("shipsInHerBubble", page.mates());
        }
        return body.build();
    }

    private static JsonValue.Obj scannerBody(dev.voidcraft.contract.warp.WarpScanProjection picture) {
        List<JsonValue> fields = new ArrayList<>();
        for (dev.voidcraft.contract.warp.WarpScanProjection.Row row : picture.rows()) {
            JsonValue.ObjBuilder field = JsonValue.object().put("handle", row.handle())
                    .put("bearingDegrees", row.bearingDegrees()).put("elevationDegrees", row.elevationDegrees())
                    .put("rangeMetres", row.rangeMetres()).put("spinningUp", row.spinningUp());
            row.band().ifPresent(band -> field.put("state", words(band)).put("chargePercent",
                    row.chargePermille() / 10));
            row.coilClass().ifPresent(grade -> field.put("coilClass", words(grade)).put("coils", row.coils()));
            if (row.setFactor() != 0) {
                // The master plan's section 7: how fast her warp can go, as the scanner screen shows it.
                field.put("warpFactor", row.setFactor()).put("topWarpFactor", row.topFactor());
            }
            if (!row.toName().isEmpty()) {
                field.put("from", row.fromName()).put("to", row.toName());
            }
            row.kind().ifPresent(kind -> field.put("drive", words(kind)));
            if (row.etaTicks() != dev.voidcraft.model.warp.WarpFieldReading.UNKNOWN) {
                field.put("etaSeconds", row.etaTicks() / 20);
            }
            fields.add(field.build());
        }
        List<JsonValue> wakes = new ArrayList<>();
        for (dev.voidcraft.contract.warp.WarpScanProjection.WakeRow wake : picture.wakes()) {
            wakes.add(JsonValue.object().put("handle", wake.handle()).put("end", words(wake.end()))
                    .put("system", wake.otherName()).put("bearingDegrees", wake.bearingDegrees())
                    .put("rangeMetres", wake.rangeMetres()).put("ageSeconds", wake.ageTicks() / 20)
                    .put("drive", words(wake.kind())).build());
        }
        JsonValue.ObjBuilder body = JsonValue.object().put("status", words(picture.status()))
                .put("class", picture.grade().map(SystemReadTools::words).orElse("none"))
                .put("fields", JsonValue.array(fields)).put("wakes", JsonValue.array(wakes));
        picture.intercept().ifPresent(answer -> body.put("intercept", JsonValue.object()
                .put("handle", answer.handle()).put("refusal", words(answer.refusal()))
                .put("to", answer.toName()).put("youArriveSeconds", answer.yourArrivalTicks() / 20)
                .put("sheArrivesSeconds", answer.herArrivalTicks() / 20)
                .put("marginSeconds", Math.floorDiv(answer.marginTicks(), 20))
                .put("herTimeExact", answer.exact())
                // With stops on the way her time is only the soonest she could arrive: no lead is sure.
                .put("stopsOnTheWay", answer.stops())
                // Too fast for a bubble, she must be slowed first, which nothing times: no lead is sure either.
                .put("slowFirst", answer.slowFirst()).put("leadSure", answer.leadSure()).build()));
        return body.build();
    }

    private static JsonValue.Obj warpBody(Warp.Progress p) {
        List<JsonValue> checks = new ArrayList<>();
        for (Warp.Check check : p.checks()) {
            checks.add(JsonValue.object().put("check", words(check.check())).put("passes", check.passes()).build());
        }
        return JsonValue.object().put("state", words(p.state())).put("from", p.fromName()).put("to", p.toName())
                .put("chargePercent", p.chargePermille() / 10).put("coilHeatPercent", p.coilHeatPermille() / 10)
                .put("progressPercent", p.progressPermille() / 10).put("etaSeconds", p.etaTicks() / 20)
                .put("engineeringConfirmed", p.confirmed()).put("refusal", words(p.refusal()))
                .put("dropCause", words(p.dropCause())).put("checklist", JsonValue.array(checks))
                .put("emergency", emergency(p)).build();
    }

    /**
     * ADR-0171 Amendment 5: what the emergency override is doing or would do, in the words the warp panel shows:
     * whether it is authorised, her coils and how many work, whether anything physical still stops her and what, and
     * which safety procedures it overrides.
     */
    private static JsonValue.Obj emergency(Warp.Progress p) {
        List<JsonValue> overridden = new ArrayList<>();
        for (Warp.Refusal refusal : p.overridden()) {
            overridden.add(JsonValue.of(refusal.text()));
        }
        JsonValue.ObjBuilder body = JsonValue.object().put("authorised", p.emergency())
                .put("coils", p.coils()).put("workingCoils", p.functionalCoils())
                .put("physicallyPossible", p.emergencyPossible())
                .put("overrides", JsonValue.array(overridden));
        if (!p.emergencyPossible()) {
            body.put("blockedBy", p.emergencyBlock().text());
            if (!p.emergencyBlock().fix().isEmpty()) {
                body.put("fix", p.emergencyBlock().fix());
            }
        }
        return body.build();
    }

    private static JsonValue.Obj planetBody(PlanetTransition.Progress p) {
        JsonValue.ObjBuilder body = JsonValue.object().put("body", p.body().toString()).put("asked", words(p.intent()))
                .put("phase", words(p.phase())).put("refusal", words(p.refusal()))
                .put("queuePosition", p.queuePosition()).put("done", p.done()).put("total", p.total())
                .put("region", words(p.region())).put("detail", p.detail());
        // ADR-0181: an orbit entry being flown reads as the Helm shows it.
        p.approach().ifPresent(a -> body.put("approach", JsonValue.object()
                .put("status", words(a.status()))
                .put("distanceToCaptureLineMetres", Math.round(a.distanceMetres()))
                .put("closingMetresPerSecond", Math.round(a.closingMetresPerSecond()))
                .put("relativeSpeedMetresPerSecond", Math.round(a.relativeSpeedMetresPerSecond()))
                .put("etaSeconds", a.eta().map(Math::round).orElse(-1L))
                .put("accelerationCentimetresPerSecondSquared",
                        Math.round(a.accelerationMetresPerSecondSquared() * 100)).build()));
        return body.build();
    }

    private static String words(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static LumenToolResult navigation(LumenCaller caller, JsonValue.Obj args) {
        var maps = BridgeStationBridge.navMaps();
        if (maps.isEmpty()) {
            return LumenToolResult.ok(JsonValue.object()
                    .put("explanation", "The ship's navigation is not running right now.").build());
        }
        Optional<CelestialKey> focus;
        Optional<CelestialKey> select;
        try {
            focus = args.string("focus").map(SystemReadTools::key);
            select = args.string("select").map(SystemReadTools::key);
        } catch (IllegalArgumentException malformed) {
            return LumenToolResult.of(dev.voidcraft.model.computer.LumenToolStatus.INVALID_ARGUMENTS,
                    malformed.getMessage());
        }
        int page = args.number("page").map(BigDecimal::intValue).orElse(0);
        NavMapView view = maps.orElseThrow().apply(ship(caller),
                new NavMapRequest(focus.or(() -> select), select, page));
        JsonValue.ObjBuilder body = JsonValue.object()
                .put("focus", place(view.focus()))
                .put("breadcrumb", JsonValue.array(view.breadcrumb().stream().map(SystemReadTools::place)
                        .map(JsonValue.class::cast).toList()))
                .put("page", view.page()).put("pages", view.pages());
        view.shipPlace().ifPresent(here -> body.put("shipIsAt", place(here)));
        List<JsonValue> children = new ArrayList<>();
        for (NavMapView.MapNode node : view.children()) {
            children.add(JsonValue.object().put("place", place(node.place()))
                    .put("browsable", node.browsable())
                    .put("knownFeatures", node.knownFeatures())
                    .put("suspectedFeatures", node.suspectedFeatures())
                    .put("security", node.security().map(SystemReadTools::words).orElse("unknown")).build());
        }
        body.put("places", bounded(children));
        view.selection().ifPresent(selection -> body.put("selected", JsonValue.object()
                .put("place", place(selection.place()))
                .put("routable", selection.routable())
                .put("security", selection.security().map(SystemReadTools::words).orElse("unknown"))
                .put("faction", selection.faction().orElse("unknown"))
                .put("routes", JsonValue.array(selection.options().stream().map(SystemReadTools::option)
                        .map(JsonValue.class::cast).toList())).build()));
        view.confirmed().ifPresent(confirmed -> body.put("confirmedRoute", JsonValue.object()
                .put("destination", place(confirmed.destination()))
                .put("preference", confirmed.preference().name().toLowerCase(Locale.ROOT))
                .put("status", confirmed.status().name())
                .put("staleReason", confirmed.reason().name())
                .put("seconds", confirmed.seconds())
                .put("legs", JsonValue.array(confirmed.legs().stream().map(SystemReadTools::leg)
                        .map(JsonValue.class::cast).toList())).build()));
        return LumenToolResult.ok(body.build());
    }

    private static JsonValue.Obj place(NavMapView.Place place) {
        return JsonValue.object().put("key", place.key().toString()).put("name", place.name())
                .put("tier", place.tier().name()).put("charted", place.level().name()).build();
    }

    private static JsonValue.Obj option(NavMapView.RouteOption option) {
        JsonValue.ObjBuilder row = JsonValue.object()
                .put("preference", option.preference().name().toLowerCase(Locale.ROOT));
        if (option.fault().isPresent()) {
            return row.put("noRoute", option.fault().orElseThrow().name()).build();
        }
        return row.put("seconds", option.seconds()).put("warpRequired", option.warpRequired())
                .put("legs", JsonValue.array(option.legs().stream().map(SystemReadTools::leg)
                        .map(JsonValue.class::cast).toList())).build();
    }

    private static JsonValue.Obj leg(NavMapView.Leg leg) {
        return JsonValue.object().put("to", leg.to().name()).put("mode", leg.mode().name())
                .put("distanceMetres", Math.round(leg.distanceMetres())).put("seconds", leg.seconds())
                .put("warp", leg.warpRequired()).build();
    }

    private static JsonValue.Obj defense(HullFieldReport r) {
        JsonValue.ObjBuilder sections = JsonValue.object();
        r.sections().forEach((face, section) -> sections.put(words(face), JsonValue.object()
                .put("state", words(section.state())).put("charge", section.charge())
                .put("capacity", section.capacity()).put("covered", section.coveredCells())
                .put("exterior", section.exteriorCells()).build()));
        List<JsonValue> emitters = new ArrayList<>();
        for (HullFieldReport.Emitter e : r.emitters()) {
            emitters.add(JsonValue.object().put("grade", words(e.grade())).put("online", e.online())
                    .put("tripped", e.tripped()).put("heat", e.heat()).put("servedWatts", e.servedWatts())
                    .put("demandWatts", e.demandWatts()).build());
        }
        List<JsonValue> devices = new ArrayList<>();
        for (HullFieldReport.Device d : r.devices()) {
            devices.add(JsonValue.object().put("grade", words(d.grade())).put("online", d.online())
                    .put("tripped", d.tripped()).put("heat", d.heat()).build());
        }
        List<JsonValue> fields = new ArrayList<>();
        for (HullFieldReport.Field f : r.fields()) {
            fields.add(JsonValue.object().put("phase", words(f.phase())).put("cells", f.cells())
                    .put("integrity", f.integrity()).put("maxIntegrity", f.maxIntegrity())
                    .put("lastFault", f.lastFault()).build());
        }
        List<JsonValue> inhibitors = new ArrayList<>();
        for (HullFieldReport.Inhibitor i : r.inhibitors()) {
            inhibitors.add(JsonValue.object().put("mode", words(i.mode())).put("working", i.working())
                    .put("rooms", i.rooms()).build());
        }
        HullFieldReport.Stealth st = r.stealth();
        return JsonValue.object().put("polarized", r.polarized()).put("powerLevel", r.powerLevel())
                .put("demandWatts", r.demandWatts()).put("servedWatts", r.servedWatts())
                .put("stealth", JsonValue.object().put("mode", words(st.mode())).put("phase", words(st.phase()))
                        .put("progressPercent", st.progressPermille() / 10).put("loadPercent", st.loadPermille() / 10)
                        .put("stabilityPercent", st.stabilityPermille() / 10)
                        .put("weaponsLocked", st.weaponsLocked()).put("lastFault", st.lastFault()).build())
                .put("sections", sections.build()).put("emitters", bounded(emitters))
                .put("cloakDevices", bounded(devices))
                .put("breachFields", bounded(fields)).put("inhibitors", bounded(inhibitors))
                .putStrings("warnings", r.warnings().stream().limit(LIMIT).toList()).build();
    }

    private static JsonValue.Obj drones(DroneConsoleReport report) {
        List<JsonValue> units = new ArrayList<>();
        for (DroneConsoleReport.Unit unit : report.units()) {
            var drone = unit.drone();
            units.add(JsonValue.object()
                    .put("number", drone.id().slot())
                    .put("designation", drone.designation())
                    .put("state", words(drone.state()))
                    .put("health", drone.health())
                    .put("batteryPercent", drone.batteryPercent())
                    .put("returnMarginSeconds", unit.returnMarginSeconds())
                    .put("paused", drone.paused())
                    .put("hasTask", drone.task().isPresent())
                    .put("fault", unit.fault().or(drone::fault).map(SystemReadTools::words).orElse("none"))
                    .build());
        }
        List<JsonValue> bays = new ArrayList<>();
        for (DroneConsoleReport.Bay bay : report.bays()) {
            bays.add(JsonValue.object().put("powered", bay.powered())
                    .put("fabricating", bay.fabrication().map(SystemReadTools::words).orElse("nothing"))
                    .put("fault", bay.fault().map(SystemReadTools::words).orElse("none")).build());
        }
        return JsonValue.object()
                .put("lockedByFleetBattle", report.locked())
                .put("automaticDispatch", report.behavior().auto())
                .put("policy", words(report.behavior().policy()))
                .put("drones", bounded(units))
                .put("bays", bounded(bays))
                .put("openTasks", report.totalTasks()).build();
    }

    private static JsonValue.Obj automation(AutomationConsoleView view) {
        List<JsonValue> switches = new ArrayList<>();
        for (AutomationConsoleView.SwitchRow row : view.switches()) {
            switches.add(JsonValue.object().put("automation", words(row.which())).put("on", row.on()).build());
        }
        List<JsonValue> systems = new ArrayList<>();
        for (AutomationConsoleView.SystemRow row : view.systems()) {
            systems.add(JsonValue.object().put("name", row.name()).put("state", row.state())
                    .put("detail", row.detail()).build());
        }
        List<JsonValue> rules = new ArrayList<>();
        for (AutomationConsoleView.RuleRow row : view.rules()) {
            rules.add(JsonValue.object().put("name", row.rule().name()).put("enabled", row.rule().enabled())
                    .put("state", words(row.state())).put("reason", row.reason())
                    .put("firings", row.firings()).build());
        }
        List<String> journal = view.journal();
        return JsonValue.object()
                .put("suspendedByFleetBattle", view.suspended())
                .put("switches", JsonValue.array(switches))
                .put("systems", bounded(systems))
                .put("rules", bounded(rules))
                .putStrings("journal", journal.subList(Math.max(0, journal.size() - 8), journal.size())).build();
    }

    private static JsonValue.Arr bounded(List<JsonValue> rows) {
        return JsonValue.array(rows.size() > LIMIT ? rows.subList(0, LIMIT) : rows);
    }

    private static JsonValue.Obj fixtures(List<ComputerViews.Fixture> fixtures) {
        JsonValue.ObjBuilder body = JsonValue.object();
        for (AutomationActionKind kind : List.of(AutomationActionKind.DOOR, AutomationActionKind.AIRLOCK,
                AutomationActionKind.BREAKER)) {
            List<JsonValue> rows = new ArrayList<>();
            int number = 1;
            for (ComputerViews.Fixture fixture : fixtures) {
                if (fixture.kind() == kind) {
                    rows.add(JsonValue.object().put("number", number++)
                            .put("at", AutomationAction.cellWords(fixture.cell())).build());
                }
            }
            body.put(kind.name().toLowerCase(Locale.ROOT) + "s", JsonValue.array(rows));
        }
        return body.build();
    }

    private static CelestialKey key(String text) {
        String trimmed = text.trim().toLowerCase(Locale.ROOT);
        int colon = trimmed.indexOf(':');
        if (colon <= 0 || colon == trimmed.length() - 1) {
            throw new IllegalArgumentException("a key is namespace:path, such as voidcraft:sol/earth");
        }
        return new CelestialKey(trimmed.substring(0, colon), trimmed.substring(colon + 1));
    }

    private static ShipKey ship(LumenCaller caller) {
        return caller.ship().orElseThrow();
    }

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
}
