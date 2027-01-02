package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.SmokeCheckLine;
import dev.voidcraft.application.devcommand.SmokeReport;
import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implements {@link DevCommandGateway} by delegating to the pure logic classes in this package,
 * translating their {@link DevCommandException} into the {@link DevCommandGatewayException} that
 * is allowed to cross into {@code voidcraft-adapter-fabric}.
 *
 * <p>Built once per server start with the live {@link DevCommandContext} and installed into
 * {@code dev.voidcraft.adapter.fabric.devcommand.DevCommandBridge} — this class is the only bridge
 * between the composition root's full system access and the transport module's narrow contract.
 */
public final class DevCommandGatewayImpl implements DevCommandGateway {

    private final DevCommandContext ctx;
    private final DevScenarioControl scenarios;
    private final DevHangarControl hangars;
    private final DevShipSpawnControl spawns;
    private final SimulationClock clock;
    /** The ship each operator will copy next: theirs, for as long as the server runs. */
    private final Map<ActorKey, ShipKey> selections = new ConcurrentHashMap<>();

    /**
     * @param ctx the live systems
     * @param scenarios the scenario manager, which lives outside this package
     * @param clock the server run's simulation clock, which {@code timescale} reads and changes
     */
    public DevCommandGatewayImpl(DevCommandContext ctx, DevScenarioControl scenarios, SimulationClock clock) {
        this(ctx, scenarios, DevHangarControl.NONE, clock);
    }

    /**
     * @param ctx the live systems
     * @param scenarios the scenario manager, which lives outside this package
     * @param hangars the hangar service (ADR-0076), which lives outside this package
     * @param clock the server run's simulation clock, which {@code timescale} reads and changes
     */
    public DevCommandGatewayImpl(DevCommandContext ctx, DevScenarioControl scenarios, DevHangarControl hangars,
            SimulationClock clock) {
        this(ctx, scenarios, hangars, DevShipSpawnControl.NONE, clock);
    }

    /**
     * @param ctx the live systems
     * @param scenarios the scenario manager, which lives outside this package
     * @param hangars the hangar service (ADR-0076), which lives outside this package
     * @param spawns the ship spawn service, which lives outside this package
     * @param clock the server run's simulation clock, which {@code timescale} reads and changes
     */
    public DevCommandGatewayImpl(DevCommandContext ctx, DevScenarioControl scenarios, DevHangarControl hangars,
            DevShipSpawnControl spawns, SimulationClock clock) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
        this.scenarios = Objects.requireNonNull(scenarios, "scenarios");
        this.hangars = Objects.requireNonNull(hangars, "hangars");
        this.spawns = Objects.requireNonNull(spawns, "spawns");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private dev.voidcraft.bootstrap.collision.CollisionRange collisionRange;
    private java.util.function.Supplier<dev.voidcraft.bootstrap.planet.PlanetRuntime> planets = () -> null;

    public void attachPlanet(java.util.function.Supplier<dev.voidcraft.bootstrap.planet.PlanetRuntime> runtime) {
        planets = Objects.requireNonNull(runtime, "runtime");
    }

    @Override
    public List<String> planet(String request) {
        dev.voidcraft.bootstrap.planet.PlanetRuntime runtime = planets.get();
        if (runtime == null) { throw new DevCommandGatewayException("planet transfers are not composed"); }
        String[] words = request.trim().split("\\s+");
        if (words.length >= 3 && words[0].equalsIgnoreCase("request")) {
            return List.of(planetRequest(words));
        }
        return runtime.execute(request);
    }

    /**
     * {@code planet request <ship> enter-orbit [<face> <u> <v>] | leave-orbit | cancel [body=<earth|luna|mars>]}, for
     * Earth unless a body is named (ADR-0176): Issue #41's
     * production request, submitted through the ship's own Helm station from a server seat (ADR-0170 D1), so the
     * station pipeline, the handler and the planet runtime decide it exactly as they decide a seated pilot's press.
     */
    private String planetRequest(String[] all) {
        dev.voidcraft.model.celestial.CelestialKey body = dev.voidcraft.bootstrap.planet.PlanetRuntime.bodyNamed(all);
        String[] words = dev.voidcraft.bootstrap.planet.PlanetRuntime.withoutBody(all);
        dev.voidcraft.model.ship.ShipKey key = new dev.voidcraft.model.ship.ShipKey(Long.parseLong(words[1]));
        ShipHandle ship = ctx.shipDirectory().resolve(key).value().orElseThrow(
                () -> new DevCommandGatewayException("no active ship " + key.value()));
        String word = words[2].toLowerCase(java.util.Locale.ROOT);
        dev.voidcraft.model.planet.PlanetTransition.Intent intent = switch (word) {
            case "enter-orbit", "enter" -> dev.voidcraft.model.planet.PlanetTransition.Intent.ENTER_ORBIT;
            case "leave-orbit", "leave" -> dev.voidcraft.model.planet.PlanetTransition.Intent.LEAVE_ORBIT;
            case "cancel" -> dev.voidcraft.model.planet.PlanetTransition.Intent.CANCEL;
            default -> throw new DevCommandGatewayException("expected enter-orbit, leave-orbit or cancel");
        };
        Optional<dev.voidcraft.model.planet.PlanetTransition.Target> target = Optional.empty();
        if (words.length >= 6) {
            target = Optional.of(new dev.voidcraft.model.planet.PlanetTransition.Target(
                    dev.voidcraft.model.planet.CubeFace.valueOf(words[3].toUpperCase(java.util.Locale.ROOT)),
                    Double.parseDouble(words[4]), Double.parseDouble(words[5])));
        }
        var payload = new dev.voidcraft.model.station.CommandPayload.PlanetTransitionPayload(intent, body, target);
        return translating(() -> ctx.stationCommands().planetTransition(ctx, ship, new ActorKey(1L), payload));
    }

    private java.util.function.Supplier<dev.voidcraft.bootstrap.warp.WarpRuntime> warps = () -> null;

    /** What {@code warp <ship> slipstream} takes. */
    static final String SLIPSTREAM_FORM = "expected: /voidcraftdev warp <ship> slipstream <handle>"
            + " <behind|above|below>, a handle from /voidcraftdev warp <ship> scan, or /voidcraftdev warp <ship>"
            + " slipstream cancel";

    /**
     * ADR-0187: the words of {@code warp <ship> slipstream ...}, read into the Helm's own order. No side is behind.
     *
     * @param words the request's words: the ship, {@code slipstream}, then a handle and a side, or {@code cancel}
     * @return the order
     * @throws DevCommandGatewayException with the form, when they are not one
     */
    static CommandPayload slipstreamOf(String[] words) {
        if (words.length == 3 && words[2].equalsIgnoreCase("cancel")) {
            return new CommandPayload.SlipstreamCancelPayload();
        }
        int handle;
        try {
            handle = words.length < 3 ? 0 : Integer.parseInt(words[2]);
        } catch (NumberFormatException notANumber) {
            handle = 0;
        }
        String side = words.length > 3 ? words[3].toLowerCase(java.util.Locale.ROOT) : "behind";
        int number = switch (side) {
            case "behind" -> CommandPayload.SlipstreamPayload.BEHIND;
            case "above" -> CommandPayload.SlipstreamPayload.ABOVE;
            case "below" -> CommandPayload.SlipstreamPayload.BELOW;
            default -> -1;
        };
        if (handle < 1 || number < 0 || words.length > 4) {
            throw new DevCommandGatewayException(SLIPSTREAM_FORM);
        }
        return new CommandPayload.SlipstreamPayload(handle, number);
    }

    /** Issue #43: {@code warp}. */
    public void attachWarp(java.util.function.Supplier<dev.voidcraft.bootstrap.warp.WarpRuntime> runtime) {
        warps = Objects.requireNonNull(runtime, "runtime");
    }

    @Override
    public List<String> warp(String request) {
        String[] words = request.trim().isEmpty() ? new String[0] : request.trim().split("\\s+");
        boolean status = words.length == 0 || words[0].equals("status");
        // An order that names no ship, or none it can read, is answered with the easy form first (the owner,
        // 2026-12-29); "warp 7" alone is the short form's (WarpShortForm) and never reaches here from the command.
        long id = -1;
        if (!status && words.length >= 2 && words[0].matches("\\d+")) {
            try {
                id = Long.parseLong(words[0]);
            } catch (NumberFormatException tooLong) {
                id = -1;
            }
        }
        if (!status && id < 0) {
            throw new DevCommandGatewayException(dev.voidcraft.application.devcommand.WarpShortForm.usage("warp"));
        }
        String word = status ? "" : words[1].toLowerCase(java.util.Locale.ROOT);
        if (!status && !word.equals("inspect") && !word.equals("hazard") && !word.equals("turbulence")
                && !word.equals("factor") && !word.equals("scan") && !word.equals("intercept")
                && !word.equals("slipstream") && !word.equals("trip")) {
            intentOf(word);
        }
        dev.voidcraft.bootstrap.warp.WarpRuntime runtime = warps.get();
        if (runtime == null) {
            throw new DevCommandGatewayException("warp is not composed");
        }
        if (status) {
            return runtime.status();
        }
        dev.voidcraft.model.ship.ShipKey key = new dev.voidcraft.model.ship.ShipKey(id);
        ShipHandle ship = ctx.shipDirectory().resolve(key).value().orElseThrow(
                () -> new DevCommandGatewayException("no active ship " + key.value()));
        if (word.equals("inspect")) {
            return dev.voidcraft.bootstrap.warp.WarpInspection.lines(runtime, key);
        }
        if (word.equals("scan")) {
            // ADR-0186: what her warp scanner read in its latest pass.
            return dev.voidcraft.bootstrap.warp.WarpInspection.scanLines(runtime, key);
        }
        if (word.equals("intercept")) {
            // ADR-0186: INTERCEPT the field her scanner shows under this handle, as the Helm presses it.
            int handle;
            try {
                handle = words.length < 3 ? 0 : Integer.parseInt(words[2]);
            } catch (NumberFormatException notANumber) {
                handle = 0;
            }
            if (handle < 1) {
                throw new DevCommandGatewayException("expected: /voidcraftdev warp <ship> intercept <handle>, a"
                        + " handle from /voidcraftdev warp <ship> scan");
            }
            var payload = new dev.voidcraft.model.station.CommandPayload.InterceptPayload(handle);
            return List.of(translating(() -> ctx.stationCommands().warp(ctx, ship, new ActorKey(1L),
                    dev.voidcraft.model.station.StationCommandKinds.NAV_INTERCEPT, payload)));
        }
        if (word.equals("slipstream")) {
            // ADR-0187: SLIPSTREAM the field or wake her scanner shows under this handle, or call it off, as the
            // Helm presses it.
            CommandPayload payload = slipstreamOf(words);
            return List.of(translating(() -> ctx.stationCommands().warp(ctx, ship, new ActorKey(1L),
                    dev.voidcraft.model.station.StationCommandKinds.NAV_SLIPSTREAM, payload)));
        }
        if (word.equals("trip")) {
            // ADR-0194: her charge and transit shortened for looking only, not saved.
            int percent;
            try {
                percent = words.length == 3 ? Integer.parseInt(words[2]) : -1;
            } catch (NumberFormatException notANumber) {
                percent = -1;
            }
            try {
                return List.of(runtime.shortenTrip(key, percent));
            } catch (IllegalArgumentException outOfRange) {
                throw new DevCommandGatewayException("expected: /voidcraftdev warp <ship> trip <1-100>, the share"
                        + " of her real charge and transit she is flown, for looking only");
            }
        }
        if (word.equals("turbulence")) {
            return List.of(runtime.turbulenceNow(key, words.length > 2 ? Integer.parseInt(words[2])
                    : dev.voidcraft.bootstrap.warp.WarpRuntime.OPERATOR_TURBULENCE));
        }
        if (word.equals("hazard")) {
            if (words.length < 3) {
                throw new DevCommandGatewayException("expected: warp <ship> hazard"
                        + " turbulence|drag|interdiction|disclose [magnitude]");
            }
            dev.voidcraft.domain.warp.WarpHazards.Kind kind = dev.voidcraft.domain.warp.WarpHazards.Kind.valueOf(
                    words[2].toUpperCase(java.util.Locale.ROOT));
            int magnitude = words.length > 3 ? Integer.parseInt(words[3]) : switch (kind) {
                case TURBULENCE -> 250_000;
                case DRAG -> 40;
                case INTERDICTION, DISCLOSE -> 0;
            };
            return List.of(runtime.fireHazardNow(key, kind, magnitude));
        }
        if (word.equals("factor")) {
            // ADR-0185: her warp factor, as the Helm sets it.
            int factor;
            try {
                factor = words.length < 3 ? -1 : Integer.parseInt(words[2]);
            } catch (NumberFormatException notANumber) {
                factor = -1;
            }
            if (factor < dev.voidcraft.model.warp.WarpFactors.MIN
                    || factor > dev.voidcraft.model.warp.WarpFactors.MAX) {
                throw new DevCommandGatewayException("expected: /voidcraftdev warp factor <1-9> aboard her, or"
                        + " /voidcraftdev warp <ship> factor <1-9>");
            }
            var payload = new dev.voidcraft.model.station.CommandPayload.WarpFactorPayload(factor);
            return List.of(translating(() -> ctx.stationCommands().warp(ctx, ship, new ActorKey(1L),
                    dev.voidcraft.model.station.StationCommandKinds.WARP_HELM, payload)));
        }
        dev.voidcraft.model.warp.Warp.Intent intent = intentOf(word);
        // ADR-0171 Amendment 5: the emergency override is the Captain's when the ship has a Captain's console, else the
        // Helm's (which the runtime accepts only while nobody sits in the Captain's chair). A server seat is no one
        // sitting there.
        if (intent == dev.voidcraft.model.warp.Warp.Intent.EMERGENCY) {
            boolean captain = ctx.stations().stationsOf(key).stream().anyMatch(station -> station.role().equals(
                    dev.voidcraft.model.station.StationRoles.CAPTAIN));
            var emergency = captain ? dev.voidcraft.model.station.StationCommandKinds.WARP_COMMAND
                    : dev.voidcraft.model.station.StationCommandKinds.WARP_HELM;
            return List.of(translating(() -> ctx.stationCommands().warp(ctx, ship, new ActorKey(1L), emergency,
                    new dev.voidcraft.model.station.CommandPayload.WarpPayload(intent))));
        }
        // Confirm is Engineering's when the ship has an Engineering console, else the Helm's (a one-seat ship).
        boolean engineering = intent == dev.voidcraft.model.warp.Warp.Intent.CONFIRM
                && ctx.stations().stationsOf(key).stream().anyMatch(station -> station.role().equals(
                        dev.voidcraft.model.station.StationRoles.ENGINEERING));
        var kind = engineering ? dev.voidcraft.model.station.StationCommandKinds.WARP_ENGINEERING
                : dev.voidcraft.model.station.StationCommandKinds.WARP_HELM;
        var payload = new dev.voidcraft.model.station.CommandPayload.WarpPayload(intent);
        return List.of(translating(() -> ctx.stationCommands().warp(ctx, ship, new ActorKey(1L), kind, payload)));
    }

    private java.util.function.Supplier<dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime> surveys = () -> null;

    /** ADR-0184: {@code inspect survey}. */
    public void attachSurvey(java.util.function.Supplier<dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime> runtime) {
        surveys = Objects.requireNonNull(runtime, "runtime");
    }

    private List<String> inspectSurvey(dev.voidcraft.model.ship.ShipKey ship) {
        dev.voidcraft.bootstrap.survey.SpaceSurveyRuntime runtime = surveys.get();
        if (runtime == null) {
            throw new DevCommandException("scanning in space is not composed on this server");
        }
        List<String> lines = new java.util.ArrayList<>();
        dev.voidcraft.bootstrap.survey.SensorsConfig config = runtime.config();
        lines.add("sensors: space " + (config.spaceSensing() ? "on" : "off") + ", anomalies "
                + (config.anomalyDetection() ? "on" : "off") + ", cross-system " + (config.crossSystem() ? "on" : "off")
                + " (" + config.origin() + ")");
        runtime.service().ifPresentOrElse(service -> lines.addAll(service.report(ship, 24).lines()),
                () -> lines.addAll(dev.voidcraft.domain.survey.SurveyReport.of(runtime.log().entries(ship),
                        Optional.empty(), dev.voidcraft.domain.navigation.InstrumentReach.NONE, 0, 24,
                        dev.voidcraft.domain.survey.SurveyReport.Ahead.of(runtime.log().warpSurvey(ship),
                                runtime.log().finds(ship), 24)).lines()));
        return lines;
    }

    private static dev.voidcraft.model.warp.Warp.Intent intentOf(String word) {
        return switch (word) {
            case "arm" -> dev.voidcraft.model.warp.Warp.Intent.ARM;
            case "confirm" -> dev.voidcraft.model.warp.Warp.Intent.CONFIRM;
            case "engage" -> dev.voidcraft.model.warp.Warp.Intent.ENGAGE;
            case "abort" -> dev.voidcraft.model.warp.Warp.Intent.ABORT;
            case "resume" -> dev.voidcraft.model.warp.Warp.Intent.RESUME;
            case "return" -> dev.voidcraft.model.warp.Warp.Intent.RETURN;
            case "emergency" -> dev.voidcraft.model.warp.Warp.Intent.EMERGENCY;
            case "normal" -> dev.voidcraft.model.warp.Warp.Intent.NORMAL;
            case "transwarp" -> dev.voidcraft.model.warp.Warp.Intent.TRANSWARP;
            case "riptide" -> dev.voidcraft.model.warp.Warp.Intent.RIPTIDE;
            default -> throw new DevCommandGatewayException(
                    dev.voidcraft.application.devcommand.WarpShortForm.usage("warp"));
        };
    }

    /**
     * A warp order a scenario gives its own ship. It goes through her stations like {@link #warp}; while the player has
     * the console it needs, the drive itself is asked, so having the Helm open does not keep her from going.
     *
     * @param request {@code <ship> <order>}
     * @return the answer
     */
    public List<String> scenarioWarp(String request) {
        List<String> answer = warp(request);
        String held = "refused, " + dev.voidcraft.model.station.StationFaultCode.NO_CONTROL_LEASE;
        if (answer.isEmpty() || !answer.get(0).startsWith(held)) {
            return answer;
        }
        String[] words = request.trim().split("\\s+");
        ShipHandle ship = ctx.shipDirectory().resolve(new ShipKey(Long.parseLong(words[0]))).value().orElseThrow(
                () -> new DevCommandGatewayException("no active ship " + words[0]));
        if (words[1].equalsIgnoreCase("slipstream")) {
            // ADR-0187: the chase is the Helm's; with her Helm held, the drive is asked as the Helm.
            CommandPayload chase = slipstreamOf(words);
            dev.voidcraft.model.warp.Warp.Refusal decided = chase instanceof CommandPayload.SlipstreamPayload order
                    ? warps.get().slipstream(ship, order.handle(),
                            dev.voidcraft.domain.station.SlipstreamCommandHandler.sideOf(order),
                            dev.voidcraft.domain.warp.WarpMachine.Actor.HELM, ctx.tick())
                    : warps.get().cancelSlipstream(ship, dev.voidcraft.domain.warp.WarpMachine.Actor.HELM, ctx.tick());
            return List.of("her console is in use; asked the drive itself to " + String.join(" ",
                    java.util.Arrays.copyOfRange(words, 1, words.length)) + ": " + decided);
        }
        dev.voidcraft.model.warp.Warp.Intent intent = intentOf(words[1].toLowerCase(java.util.Locale.ROOT));
        var actor = intent == dev.voidcraft.model.warp.Warp.Intent.CONFIRM
                ? dev.voidcraft.domain.warp.WarpMachine.Actor.ENGINEERING
                : dev.voidcraft.domain.warp.WarpMachine.Actor.HELM;
        return List.of("her console is in use; asked the drive itself to " + words[1] + ": "
                + warps.get().command(ship, intent, actor, ctx.tick()));
    }

    private java.util.function.Supplier<dev.voidcraft.bootstrap.navigation.NavigationRuntime> navigations = () -> null;

    /** Issue #42: {@code nav}. */
    public void attachNavigation(java.util.function.Supplier<dev.voidcraft.bootstrap.navigation.NavigationRuntime>
            runtime) {
        navigations = Objects.requireNonNull(runtime, "runtime");
    }

    @Override
    public List<String> nav(String request) {
        dev.voidcraft.bootstrap.navigation.NavigationRuntime runtime = navigations.get();
        if (runtime == null) {
            throw new DevCommandGatewayException("navigation is not composed");
        }
        return runtime.command(request.trim().isEmpty() ? new String[0] : request.trim().split("\\s+"));
    }

    private dev.voidcraft.bootstrap.shipmove.DevSpaceRelocation spaceRelocation;

    /** Issue #745: {@code ship space}. */
    public void attachSpaceRelocation(dev.voidcraft.bootstrap.shipmove.DevSpaceRelocation relocation) {
        spaceRelocation = Objects.requireNonNull(relocation, "relocation");
    }

    @Override
    public List<String> shipSpace(ShipHandle ship, Optional<WorldPoint> anchor) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(anchor, "anchor");
        if (spaceRelocation == null) { throw new DevCommandGatewayException("ship relocation is not composed"); }
        try { return spaceRelocation.send(ship.ship(), anchor); }
        catch (IllegalStateException refused) { throw new DevCommandGatewayException(refused.getMessage()); }
    }

    @Override
    public List<String> shipOverworld(ShipHandle ship, Optional<WorldPoint> anchor) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(anchor, "anchor");
        if (spaceRelocation == null) { throw new DevCommandGatewayException("ship relocation is not composed"); }
        try { return spaceRelocation.bringBack(ship.ship(), anchor); }
        catch (IllegalStateException refused) { throw new DevCommandGatewayException(refused.getMessage()); }
    }

    @Override
    public List<String> shipJump(ShipHandle ship, WorldPoint anchor) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(anchor, "anchor");
        if (spaceRelocation == null) { throw new DevCommandGatewayException("ship relocation is not composed"); }
        try { return spaceRelocation.jump(ship.ship(), anchor); }
        catch (IllegalStateException refused) { throw new DevCommandGatewayException(refused.getMessage()); }
    }

    @Override
    public String shieldShow(
            Optional<ShipHandle> ship, List<dev.voidcraft.application.devcommand.ShieldShow.Step> steps,
            java.util.OptionalDouble energy, dev.voidcraft.application.devcommand.ShieldShow.Caller caller) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(caller, "caller");
        ShipHandle target = ship.isPresent() ? ship.get() : nearestHull(caller);
        return shieldShows().start(target, steps, energy, caller);
    }

    @Override
    public String shieldShowStop(Optional<ShipHandle> ship) {
        return shieldShows().stop(Objects.requireNonNull(ship, "ship"));
    }

    private dev.voidcraft.bootstrap.shield.ShieldShowRunner shieldShows() {
        if (spaceRelocation == null) {
            throw new DevCommandGatewayException("shield show is not composed");
        }
        return dev.voidcraft.bootstrap.shield.ShieldShowRunner.of(
                spaceRelocation.server(), spaceRelocation.ships(), ctx.shields());
    }

    /** The ship in the caller's dimension whose hull is nearest her, measured to her blocks rather than her centre. */
    private ShipHandle nearestHull(dev.voidcraft.application.devcommand.ShieldShow.Caller caller) {
        WorldPoint at = caller.position();
        ShipHandle nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (ShipHandle candidate : ctx.shipDirectory().activeShips()) {
            var frame = ctx.shipState().frameOf(candidate);
            var hull = ctx.shipBlocks().extentOf(candidate);
            if (!frame.isAvailable() || !hull.isAvailable()
                    || !frame.orElseThrow().dimension().equals(caller.dimension())) {
                continue;
            }
            double distance;
            try {
                distance = dev.voidcraft.application.devcommand.ShieldShow.distanceToHull(
                        hull.orElseThrow(), frame.orElseThrow().toModel(at));
            } catch (IllegalArgumentException notFinite) {
                continue;
            }
            if (distance < best) {
                best = distance;
                nearest = candidate;
            }
        }
        if (nearest == null) {
            throw new DevCommandGatewayException("no ship with a hull near you in " + caller.dimension()
                    + "; name one: shield show <weapon> <energy> <ship>");
        }
        return nearest;
    }

    @Override
    public List<String> shipSpaceStatus() {
        if (spaceRelocation == null) { throw new DevCommandGatewayException("ship relocation is not composed"); }
        return spaceRelocation.status();
    }

    private dev.voidcraft.bootstrap.collision.CollisionConfigHolder collisionConfig;

    public void attachCollisionConfig(dev.voidcraft.bootstrap.collision.CollisionConfigHolder holder) {
        collisionConfig = Objects.requireNonNull(holder, "holder");
    }

    @Override
    public List<String> collisionConfig(boolean reload) {
        if (collisionConfig == null) {
            throw new DevCommandGatewayException("collision configuration is not composed");
        }
        if (reload) {
            collisionConfig.reload();
            collisionConfig.logBootLine();
        }
        return collisionConfig.current().describe();
    }

    private java.util.function.Supplier<dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime> contactEpisodes =
            () -> null;

    public void attachContactEpisodes(
            java.util.function.Supplier<dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime> episodes) {
        contactEpisodes = Objects.requireNonNull(episodes, "episodes");
    }

    @Override
    public List<String> collisionEpisodes(boolean trace) {
        dev.voidcraft.bootstrap.collision.ContactEpisodeRuntime episodes = contactEpisodes.get();
        if (episodes == null) {
            throw new DevCommandGatewayException("contact episodes are not composed (their store did not open)");
        }
        return trace ? episodes.trace() : episodes.describe();
    }

    @Override
    public List<String> inspectCollision(ShipKey ship, Optional<String> episode) {
        var episodes = contactEpisodes.get();
        if (episodes == null) {
            throw new DevCommandGatewayException("contact episodes are not composed (their store did not open)");
        }
        return episodes.inspect(ship, episode, collisionConfig == null
                ? dev.voidcraft.model.collision.CollisionConfig.OFF : collisionConfig.config());
    }

    @Override
    public List<String> collisionStats(boolean reset) {
        var episodes = contactEpisodes.get();
        if (episodes == null) {
            throw new DevCommandGatewayException("contact episodes are not composed (their store did not open)");
        }
        return episodes.stats(reset);
    }

    public void attachCollision(dev.voidcraft.bootstrap.collision.CollisionRange range) {
        collisionRange = range;
    }

    @Override
    public List<String> collide(String request, DimensionKey dimension) {
        if (collisionRange == null) { throw new DevCommandGatewayException("collision range is not composed"); }
        try { return collisionRange.execute(request, dimension); }
        catch (IllegalArgumentException | IllegalStateException refused) {
            throw new DevCommandGatewayException(refused.getMessage());
        }
    }

    @Override
    public List<String> shipSpawnKinds() {
        return spawns.kinds();
    }

    @Override
    public List<String> shipSpawn(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player) {
        return translating(() -> spawns.spawn(kind, dimension, origin, yawDegrees, player));
    }

    @Override
    public String shipSelect(ActorKey actor, ShipHandle ship) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        selections.put(actor, ship.ship());
        return "selected " + describe(ship) + "; /voidcraftdev ship copy builds a copy beside her";
    }

    @Override
    public List<String> shipSelection(ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        ShipKey selected = selections.get(actor);
        if (selected == null) {
            return List.of("no ship selected; /voidcraftdev ship select <here|id>");
        }
        var resolved = ctx.shipDirectory().resolve(selected);
        return List.of(resolved.isAvailable()
                ? "selected " + describe(resolved.orElseThrow())
                : "selected ship#" + selected.value() + " is not usable now: " + resolved.fault().orElseThrow().code()
                        + "; select another with /voidcraftdev ship select <here|id>");
    }

    @Override
    public List<String> shipCopy(ActorKey actor, Optional<ShipHandle> ship, float yawDegrees, Optional<UUID> player) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        return translating(() -> {
            ShipKey source = ship.map(ShipHandle::ship).orElseGet(() -> {
                ShipKey selected = selections.get(actor);
                if (selected == null) {
                    throw new DevCommandException("no ship selected; /voidcraftdev ship select <here|id> first, or"
                            + " name one: /voidcraftdev ship copy <here|id>");
                }
                return selected;
            });
            // Resolved again, not trusted from the selection: the ship may have been unloaded or deleted since.
            DevShips.resolve(ctx, source.value());
            return spawns.copy(source, yawDegrees, player);
        });
    }

    /** A ship as an operator is told of her: key, size and how many components discovery has authored. */
    private String describe(ShipHandle ship) {
        var extent = ctx.shipBlocks().extentOf(ship);
        String size = extent.isAvailable()
                ? (extent.orElseThrow().max().x() - extent.orElseThrow().min().x() + 1) + " x "
                        + (extent.orElseThrow().max().y() - extent.orElseThrow().min().y() + 1) + " x "
                        + (extent.orElseThrow().max().z() - extent.orElseThrow().min().z() + 1) + " cells"
                : "extent unreadable now (" + extent.fault().orElseThrow().code() + ")";
        return "ship#" + ship.ship().value() + " (" + size + ", " + ctx.registry().recordsOf(ship.ship()).size()
                + " components)";
    }

    @Override
    public List<String> shipSpawned() {
        return translating(spawns::spawned);
    }

    @Override
    public List<String> shipDespawn(String which) {
        return translating(() -> spawns.despawn(which));
    }

    @Override
    public List<String> hangarStatus() {
        return translating(hangars::status);
    }

    @Override
    public List<String> hangarAct(int bay, String action, Optional<UUID> player) {
        return translating(() -> hangars.act(bay, action, player));
    }

    @Override
    public List<String> timescale() {
        return DevTimescale.query(clock);
    }

    @Override
    public List<String> setTimescale(String scale) {
        return translating(() -> DevTimescale.set(clock, scale));
    }

    @Override
    public List<String> resetTimescale() {
        return DevTimescale.reset(clock);
    }

    @Override
    public List<String> scenarioList() {
        return translating(scenarios::list);
    }

    @Override
    public List<String> scenarioNames() {
        return scenarios.names();
    }

    @Override
    public List<String> scenarioTractorFilms() {
        return translating(scenarios::tractorFilms);
    }

    @Override
    public List<String> scenarioStart(String id, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player, java.util.OptionalInt size, Optional<String> ship) {
        return translating(() -> scenarios.start(id, dimension, origin, yawDegrees, player, size, ship));
    }

    @Override
    public List<dev.voidcraft.application.devcommand.ScenarioShipOption> scenarioShips(String id) {
        return scenarios.ships(id);
    }

    @Override
    public List<String> scenarioStart(String id, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player, java.util.OptionalInt size, Optional<String> ship,
            java.util.Map<String, String> cast) {
        return translating(() -> scenarios.start(id, dimension, origin, yawDegrees, player, size, ship, cast));
    }

    @Override
    public List<dev.voidcraft.application.devcommand.ScenarioRoleOption> scenarioRoles(String id) {
        return scenarios.roles(id);
    }

    @Override
    public Optional<String> scenarioStartRefusal(String id) {
        return scenarios.startRefusal(id);
    }

    @Override
    public List<String> scenarioStop() {
        return translating(scenarios::stop);
    }

    @Override
    public List<String> scenarioStatus() {
        return translating(scenarios::status);
    }

    @Override
    public List<String> scenarioStartStaged(String id) {
        return translating(() -> scenarios.startStaged(id));
    }

    @Override
    public List<String> scenarioStatus(String id) {
        return translating(() -> scenarios.status(id));
    }

    @Override
    public List<String> scenarioBoard(String id, UUID player, int number) {
        return translating(() -> scenarios.board(id, player, number));
    }

    @Override
    public List<String> scenarioStop(String id) {
        return translating(() -> scenarios.stop(id));
    }

    @Override
    public ShipHandle resolveShip(String token, DimensionKey dimension, WorldPoint point) {
        return translating(() -> {
            if ("here".equals(token)) {
                return DevShips.resolveAt(ctx, dimension, point);
            }
            long value;
            try {
                value = Long.parseLong(token);
            } catch (NumberFormatException invalid) {
                throw new DevCommandException("ship must be 'here' or a positive ship id, got '" + token + "'");
            }
            return DevShips.resolve(ctx, value);
        });
    }

    @Override
    public String shipList() {
        List<ShipHandle> active = ctx.shipDirectory().activeShips().stream().toList();
        if (active.isEmpty()) {
            return "no active ships";
        }
        StringBuilder out = new StringBuilder("active ships:");
        for (ShipHandle handle : active) {
            out.append(' ').append(handle);
        }
        return out.toString();
    }

    @Override
    public String spawnShipFixture(DimensionKey dimension, WorldPoint origin, float yawDegrees) {
        return translating(() -> DevShips.spawnFixtureShip(ctx, dimension, origin, yawDegrees));
    }

    @Override
    public String spawnShipFixtureAt(DimensionKey dimension, int centreX, int centreY, int centreZ) {
        return translating(() -> DevShips.spawnFixtureShipAt(ctx, dimension, centreX, centreY, centreZ));
    }

    @Override
    public String fixtureInstall(ShipKey ship) {
        return translating(() -> DevFixtureRig.install(ctx, ship));
    }

    @Override
    public String fixtureCascade(ShipHandle ship) {
        return translating(() -> DevCascadeRig.build(ctx, ship));
    }

    @Override
    public String fixtureRemove(ShipKey ship) {
        return translating(() -> DevFixtureRig.remove(ctx, ship));
    }

    @Override
    public String fixtureReset(ShipKey ship) {
        return translating(() -> {
            if (ctx.fixtures().isInstalled(ship)) {
                DevFixtureRig.remove(ctx, ship);
            }
            return DevFixtureRig.install(ctx, ship);
        });
    }

    @Override
    public List<String> inspectComponentsOfType(ShipHandle ship, String typeId) {
        return translating(() -> DevInspections.componentsOfType(ctx, ship.ship(), typeId));
    }

    @Override
    public List<String> inspect(String kind, ShipHandle ship) {
        return translating(() -> switch (kind) {
            case "ship" -> DevInspections.ship(ctx, ship);
            case "component" -> DevInspections.component(ctx, ship.ship());
            case "atmosphere" -> DevInspections.atmosphere(ctx, ship.ship());
            case "airlock" -> DevInspections.airlock(ctx, ship.ship());
            case "hazard" -> DevInspections.hazard(ctx, ship.ship());
            case "condition" -> DevInspections.condition(ctx, ship.ship());
            case "status" -> DevInspections.combatStatus(ctx, ship.ship());
            case "power" -> DevInspections.power(ctx, ship.ship());
            case "reactor" -> DevInspections.reactor(ctx, ship.ship());
            case "shield" -> DevInspections.shield(ctx, ship.ship());
            case "environment" -> java.util.List.of(ctx.environmentReport(ship.ship()));
            case "propulsion" -> DevInspections.propulsion(ctx, ship.ship());
            case "helm" -> DevInspections.helm(ctx, ship.ship());
            case "flight" -> DevInspections.flight(ctx, ship);
            case "station" -> DevInspections.station(ctx, ship.ship());
            case "lock" -> DevInspections.lock(ctx, ship.ship());
            case "tractor" -> DevInspections.tractor(ctx, ship.ship());
            case "sensors" -> ctx.inspectSensors(ship.ship());
            case "scan" -> ctx.targeting().scan(ship.ship());
            case "targetset" -> ctx.targeting().targetSet(ship.ship());
            case "combat" -> ctx.engagements()
                    .orElseThrow(() -> new DevCommandException("ENGAGE ALL is not composed on this server"))
                    .inspect(ship.ship(), ctx.tick());
            case "crew" -> DevCrew.inspect(crewOf(), ship.ship(), ctx.tick());
            case "automation" -> DevAutomation.inspect(ctx, ship.ship());
            case "defense" -> DevDefense.inspect(ctx, ship.ship());
            case "surface" -> DevSurface.inspect(ctx, ship.ship());
            case "transporter" -> DevTransporter.inspect(ctx, ship.ship());
            case "survey" -> inspectSurvey(ship.ship());
            default -> throw new DevCommandException("unknown inspection kind '" + kind + "'");
        });
    }

    @Override
    public String combatStatusReset(ShipHandle ship) {
        return translating(() -> {
            var combat = combatStatusOf();
            String before = combat.status(ship.ship()).name();
            combat.reset(ship.ship(), ctx.tick().tick());
            return "combat status of " + ship.ship() + " reset (was " + before
                    + "); her structure is counted again on the next derivation";
        });
    }

    private dev.voidcraft.domain.combat.ShipCombatStatusSystem combatStatusOf() {
        return ctx.combatStatus().orElseThrow(
                () -> new DevCommandException("the combat status is not composed on this server"));
    }

    @Override
    public String crew(ShipHandle ship, String request) {
        return translating(() -> DevCrew.run(crewOf(), ship.ship(), request, ctx.tick()));
    }

    private dev.voidcraft.domain.crew.CrewSystem crewOf() {
        return ctx.crew().orElseThrow(
                () -> new DevCommandException("the crew framework is not composed on this server"));
    }

    @Override
    public ShipLintReport lint(ShipHandle ship, Optional<String> fixtureClass) {
        return translating(() -> ShipLint.run(ctx, ship, fixtureClass));
    }

    @Override
    public String helmManeuver(ShipHandle ship, ActorKey actor, String maneuver) {
        return translating(() -> DevMutations.helmManeuver(ctx, ship, actor, maneuver));
    }

    @Override
    public String helmThrottle(ShipHandle ship, ActorKey actor, int percent) {
        return translating(() -> DevMutations.helmThrottle(ctx, ship, actor, percent));
    }

    @Override
    public String helmVertical(ShipHandle ship, ActorKey actor, String mode) {
        return translating(() -> DevMutations.helmVertical(ctx, ship, actor, mode));
    }

    @Override
    public String helmPower(ShipHandle ship, ActorKey actor, String family, int pips) {
        return translating(() -> DevMutations.helmPower(ctx, ship, actor, family, pips));
    }

    @Override
    public String helmAutopilot(ShipHandle ship, ActorKey actor, String mode, Optional<WorldPoint> waypoint) {
        return translating(() -> DevMutations.helmAutopilot(ctx, ship, actor, mode, waypoint));
    }

    @Override
    public String fire(ShipHandle ship, ActorKey actor, ComponentKey mount, Optional<ShipHandle> target) {
        return translating(() -> ctx.stationCommands().fire(ctx, ship, actor, mount, target));
    }

    @Override
    public String barrage(ShipHandle ship, ActorKey actor, ComponentKey mount, Optional<ShipHandle> target) {
        return translating(() -> ctx.stationCommands().barrage(ctx, ship, actor, mount, target));
    }

    @Override
    public String aim(ShipHandle ship, ComponentKey mount, ShipHandle target) {
        return translating(() -> ctx.stationCommands().aim(ctx, ship, mount, target));
    }

    @Override
    public String tractorMode(ShipHandle ship, ActorKey actor, ComponentKey emitter, String mode, String aim) {
        return translating(() -> {
            dev.voidcraft.model.tractor.TractorMode parsedMode;
            dev.voidcraft.model.tractor.TractorAim parsedAim;
            try {
                parsedMode = dev.voidcraft.model.tractor.TractorMode.valueOf(mode.toUpperCase(java.util.Locale.ROOT));
                parsedAim = dev.voidcraft.model.tractor.TractorAim.valueOf(aim.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new DevCommandException("unknown tractor mode '" + mode + "' or aim '" + aim
                        + "'; expected hold, pull, push, release, tow or dock, and boresight or designated");
            }
            return ctx.stationCommands().tractorMode(ctx, ship, actor, emitter, parsedMode, parsedAim);
        });
    }

    @Override
    public String automation(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        return translating(() -> DevAutomation.run(ctx, ship.ship(), actor, verb, arguments));
    }

    @Override
    public String defense(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        return translating(() -> DevDefense.run(ctx, ship, verb, arguments));
    }

    @Override
    public String surface(ShipHandle ship, String verb, String arguments) {
        return translating(() -> DevSurface.run(ctx, ship, verb, arguments));
    }

    @Override
    public String transporter(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        return translating(() -> DevTransporter.run(ctx, ship, verb, arguments));
    }

    @Override
    public String engage(ShipHandle ship, ActorKey actor, String mode, String rules) {
        return translating(() -> {
            boolean on;
            switch (mode.toLowerCase(java.util.Locale.ROOT)) {
                case "on" -> on = true;
                case "off" -> on = false;
                default -> throw new DevCommandException("expected on or off, got '" + mode + "'");
            }
            String named = rules.toLowerCase(java.util.Locale.ROOT);
            // ADR-0106: pursue-<ship id> chases and destroys that one ship.
            java.util.Optional<dev.voidcraft.model.ship.ShipKey> pursue = java.util.Optional.empty();
            if (named.startsWith("pursue-")) {
                try {
                    pursue = java.util.Optional.of(new dev.voidcraft.model.ship.ShipKey(
                            Long.parseLong(named.substring("pursue-".length()))));
                } catch (IllegalArgumentException malformed) {
                    throw new DevCommandException("expected pursue-<ship id>, got '" + rules + "'");
                }
            }
            dev.voidcraft.model.automation.EngagementRules parsed = pursue.isPresent()
                    ? dev.voidcraft.model.automation.EngagementRules.PURSUIT
                    : switch (named) {
                        case "hostile" -> dev.voidcraft.model.automation.EngagementRules.HOSTILE;
                        case "all" -> dev.voidcraft.model.automation.EngagementRules.WEAPONS_FREE;
                        default -> throw new DevCommandException(
                                "expected hostile, all or pursue-<ship id>, got '" + rules + "'");
                    };
            dev.voidcraft.application.automation.EngageAllAutomation automation = ctx.engagements()
                    .orElseThrow(() -> new DevCommandException("ENGAGE ALL is not composed on this server"));
            if (!automation.order(ship, on, parsed, actor, ctx.tick(), pursue)) {
                throw new DevCommandException("refused, RATE_LIMITED: too many ENGAGE ALL orders are waiting");
            }
            String what = on ? "ON under " + parsed + " rules"
                    + pursue.map(target -> ", pursuing ship#" + target.value()).orElse("") : "OFF";
            return "ENGAGE ALL " + what + " ordered for ship#" + ship.ship().value()
                    + "; it acts on the next tick. Read it with /voidcraftdev inspect combat " + ship.ship().value();
        });
    }

    @Override
    public String tractorStrength(ShipHandle ship, ActorKey actor, ComponentKey emitter, int permille) {
        return translating(() -> ctx.stationCommands().tractorStrength(ctx, ship, actor, emitter, permille));
    }

    @Override
    public String tractorLength(ShipHandle ship, ActorKey actor, ComponentKey emitter, double metres) {
        return translating(() -> ctx.stationCommands().tractorLength(ctx, ship, actor, emitter, metres));
    }

    @Override
    public String door(ShipHandle ship, ActorKey actor, ComponentKey door, String command) {
        return translating(() -> {
            DoorControlCommand parsed;
            try {
                parsed = DoorControlCommand.valueOf(command.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new DevCommandException("unknown door command '" + command
                        + "'; expected open, close, or automatic");
            }
            return ctx.stationCommands().door(ctx, ship, actor, door, parsed);
        });
    }

    @Override
    public String airlockCycle(ShipHandle ship, ComponentKey controller, String side) {
        return translating(() -> DevMutations.airlockCycle(ctx, ship, controller, side));
    }

    @Override
    public String airlockOverride(ShipHandle ship, ComponentKey door) {
        return translating(() -> DevMutations.airlockOverride(ctx, ship, door));
    }

    @Override
    public String setBreaker(ShipHandle ship, ActorKey actor, ComponentKey breaker, boolean closed) {
        return translating(() -> DevMutations.setBreaker(ctx, ship, actor, breaker, closed));
    }

    @Override
    public String setPriority(ShipHandle ship, ActorKey actor, ComponentKey consumer, PowerPriority priority) {
        return translating(() -> DevMutations.setPriority(ctx, ship, actor, consumer, priority));
    }

    @Override
    public String reactorAction(String action, ShipHandle ship, ActorKey actor, ComponentKey reactor) {
        return translating(() -> switch (action) {
            case "scram" -> DevMutations.scram(ctx, ship, actor, reactor);
            case "shutdown" -> DevMutations.shutdown(ctx, ship, actor, reactor);
            case "restart" -> DevMutations.restart(ctx, ship, actor, reactor);
            case "flushcoolant" -> DevMutations.flushCoolant(ctx, ship, actor, reactor);
            default -> throw new DevCommandException("unknown reactor action '" + action + "'");
        });
    }

    @Override
    public String reactorSetTarget(ShipHandle ship, ActorKey actor, ComponentKey reactor, int watts) {
        return translating(() -> DevMutations.setTarget(ctx, ship, actor, reactor, watts));
    }

    @Override
    public String reactorInjectCoolingDamage(ShipHandle ship, ComponentKey reactor, int permille) {
        return translating(() -> DevMutations.injectCoolingDamage(ctx, ship, reactor, permille));
    }

    @Override
    public String damageHit(ShipHandle ship, WorldPoint impact, int energy) {
        return translating(() -> DevMutations.damageHit(ctx, ship, impact, energy));
    }

    @Override
    public String propulsionSetPowerFraction(ShipKey ship, ComponentKey actuator, double fraction) {
        return translating(() -> DevMutations.setActuatorPowerFraction(ctx, ship, actuator, fraction));
    }

    @Override
    public String shieldHit(
            ShipHandle ship,
            WorldPoint impact,
            OptionalInt incomingEnergy,
            OptionalInt attackerFrequencyDeciGhz) {
        return translating(() -> DevMutations.shieldHit(
                ctx,
                ship,
                impact,
                incomingEnergy.orElse(DevMutations.DEFAULT_IMPACT_ENERGY),
                attackerFrequencyDeciGhz.orElseGet(
                        () -> DevMutations.defaultAttackerFrequency(ctx, ship))));
    }

    @Override
    public SmokeReport smokeRun(ShipHandle ship, ActorKey actor) {
        return translating(() -> {
            List<DevSmokeTest.SmokeCheck> checks = DevSmokeTest.run(ctx, ship, actor);
            List<SmokeCheckLine> lines = new ArrayList<>(checks.size());
            int passed = 0;
            for (DevSmokeTest.SmokeCheck check : checks) {
                lines.add(new SmokeCheckLine(check.passed(), check.toString()));
                if (check.passed()) {
                    passed++;
                }
            }
            return new SmokeReport(lines, passed);
        });
    }

    private interface ThrowingSupplier<T> {
        T get();
    }

    private static <T> T translating(ThrowingSupplier<T> action) {
        try {
            return action.get();
        } catch (DevCommandException refused) {
            throw new DevCommandGatewayException(refused.getMessage());
        }
    }
}
