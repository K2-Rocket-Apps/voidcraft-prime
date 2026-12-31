package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.bootstrap.devcommand.DevShipSpawnControl;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /voidcraftdev ship spawn <kind>}: builds a ship beside the player on clear ground, on its
 * own, whether or not a scenario is running.
 *
 * <p>Each spawn is a run of its own, numbered from {@link #RUN_BASE} so its plans, seats and scripted
 * crew never meet a scenario's or a hangar's. It is built by exactly the steps a scenario builds the
 * same ship with — the arena survey, the pad, {@link ScenarioBuild#ship}, and for the Endeavour the
 * setup engineer who caps her cores (#241) and stands down — so a spawned Endeavour is the sandbox's
 * Endeavour, airlock keeper included, and a spawned USS Tempest (Issue #337) is the sandbox's: her plan,
 * streamed build, settled topology, automatic doors and split buses, and her airlock keeper. Nothing here reads or
 * changes the scenario manager, its run, or any ship a scenario holds; a spawn only has to stay out of their way,
 * which the survey does, since it refuses a site with any ship in it.
 *
 * <p>A spawned ship keeps what its build took — the site's chunks, its pad, its shipyard force-load —
 * until {@code ship despawn} takes it away, the server stops, or the ship is gone (deleted with
 * Valkyrien Skies' own command, say), when the rest is given back. The server holds at most
 * {@link #MAX_SPAWNED}, and builds one at a time.
 */
public final class ShipSpawnService implements DevShipSpawnControl {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShipSpawnService.class);

    /**
     * Spawn runs are numbered from here: clear of scenario runs (from 1), hangar runs and their
     * shells ({@link HangarService#RUN_BASE} and twice it) and captures (three times it), whose plan
     * ids are all {@link ScenarioBuild#PLAN_ID} less their run number.
     */
    static final int RUN_BASE = 500_000;
    /** How many ended spawns {@link #standing} remembers. */
    static final int ENDED_KEPT = 64;

    /**
     * The scope a spawn's ships are named in: spawned ship {@code n}'s engine name is {@code voidcraft-spawn-n-...},
     * which is how a scenario whose spawn is in the way can name the {@code ship despawn n} that clears it.
     */
    static final String SCOPE = "spawn-";
    /** The most spawned ships a server holds, built or building. */
    static final int MAX_SPAWNED = 6;
    /** How often a spawned ship is checked for having been lost. */
    static final int SUPERVISE_PERIOD = 20;
    /** How long a built ship's hold step waits before renewing itself. */
    static final int HOLD_TICKS = 5_000;
    /**
     * Blocks from the player to each ring of candidate sites. The farthest clears the USS Cosco
     * abeam from anywhere aboard her, so a player on her bridge can still spawn a ship beside her.
     */
    static final int[] RINGS = {ArenaSurveyor.GAP, 96, 320};

    /** What {@code ship spawn} can build. */
    enum Kind {
        /** The sandbox's Endeavour: every console, her airlock minded, her cores capped. */
        ENDEAVOUR("endeavour", SandboxScenario.ENDEAVOUR, new ArenaPlan(-16, 16, -24, 36, 24)),
        /** Endeavour 2: the Endeavour with everything with a capital twin refitted to CAPITAL. */
        ENDEAVOUR_2("endeavour2", EndeavourTwoHull.SHIP_NAME, new ArenaPlan(-16, 16, -24, 36, 24)),
        /** Endeavour 3: all graded equipment replaced with STANDARD. */
        ENDEAVOUR_3("endeavour3", EndeavourThreeHull.SHIP_NAME, new ArenaPlan(-16, 16, -24, 36, 24)),
        /** Endeavour 4: every graded system refitted SUPERCAPITAL (ADR-0174). */
        ENDEAVOUR_4("endeavour4", EndeavourFourHull.SHIP_NAME, new ArenaPlan(-16, 16, -24, 36, 24)),
        /** Endeavour 5: every graded system refitted STRATEGIC (ADR-0174). */
        ENDEAVOUR_5("endeavour5", EndeavourFiveHull.SHIP_NAME, new ArenaPlan(-16, 16, -24, 36, 24)),
        RESOLUTION(ResolutionRefit.ONE),
        RESOLUTION_2(ResolutionRefit.TWO),
        RESOLUTION_3(ResolutionRefit.THREE),
        RESOLUTION_4(ResolutionRefit.FOUR),
        RESOLUTION_5(ResolutionRefit.FIVE),
        /** The sandbox's shielded target drone, with its one beam turret. */
        DRONE("drone", SandboxScenario.DRONE, new ArenaPlan(-10, 10, -8, 8, 16)),
        /** The USS Strake: ~10k-block STANDARD blade escort with phasers and a tractor. */
        STRAKE("strake", SandboxScenario.STRAKE, new ArenaPlan(-24, 24, -56, 56, 28)),
        /** The Halcyon-class runabout (ADR-0130): one Conn seat runs the whole ship. */
        HALCYON("halcyon", HalcyonHull.SHIP_NAME, HalcyonHull.ARENA),
        /** The USS Tempest (Issue #337): the capital sister ship, streamed in as the sandbox streams her. */
        TEMPEST("tempest", HullProfile.TEMPEST.shipKey(), CoscoSandbox.hullArena(HullProfile.TEMPEST)),
        /** The USS Cosco (Issue #279): the million-block flagship, streamed in as the Tempest is (#999's gallery). */
        COSCO("cosco", HullProfile.COSCO.shipKey(), CoscoSandbox.hullArena(HullProfile.COSCO)),
        /** The USS Bastion: the capital assault warship, streamed in a section at a time as the Tempest is. */
        BASTION("bastion", BastionHull.SHIP_NAME, SandboxScenario.BASTION_ARENA),
        /** The four-deck STANDARD multipurpose cruiser. */
        HORIZON("horizon", HorizonHull.SHIP_NAME, new ArenaPlan(-25, 25, -48, 45, 30)),
        /** The USS Thessaly: ADR-0174's original supercapital line-breaker. */
        THESSALY("thessaly", ThessalyHull.SHIP_NAME, SandboxScenario.THESSALY_ARENA),
        /** The USS Concordance: ADR-0174's original strategic flagship. */
        CONCORDANCE("concordance", ConcordanceHull.SHIP_NAME, SandboxScenario.CONCORDANCE_ARENA),
        AETERNUM("aeternum", AeternumFrame.NAME, SandboxScenario.AETERNUM_ARENA);

        final String id;
        final String shipName;
        final ArenaPlan arena;

        Kind(ResolutionRefit refit) {
            this(refit.option.id(), refit.option.name(), ResolutionRefit.ARENA);
        }

        Kind(String id, String shipName, ArenaPlan arena) {
            this.id = id;
            this.shipName = shipName;
            this.arena = arena;
        }

        static Optional<Kind> of(String id) {
            return Arrays.stream(values()).filter(kind -> kind.id.equals(id.toLowerCase(Locale.ROOT))).findFirst();
        }
    }

    private final ScenarioSystems systems;
    private final ScenarioStage stage;
    private final HangarService hangars;
    private final Map<Integer, Spawned> spawned = new LinkedHashMap<>();
    /** How the latest spawns that no longer stand ended, for {@link #standing}; the oldest are forgotten. */
    private final Map<Integer, String> ended = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, String> eldest) {
            return size() > ENDED_KEPT;
        }
    };
    private int nextRun = 1;
    private long ticks;
    private java.util.function.Supplier<Optional<String>> otherBattlefield = Optional::empty;

    /**
     * Names a battlefield something else holds (Issue #313's match), so no ship is spawned beside it.
     *
     * @param other what holds one, or empty when nothing does
     */
    public void exclusiveWith(java.util.function.Supplier<Optional<String>> other) {
        this.otherBattlefield = Objects.requireNonNull(other, "other");
    }

    /** @return the spawned ships, counted, while any stands or is building */
    public Optional<String> holding() {
        return spawned.isEmpty() ? Optional.empty() : Optional.of(spawned.size() + " spawned ship(s)");
    }

    /** Dispatches a P10 frame to spawned runs before the physics bridge can consume it. */
    public void beforeActuatorFrame(ActuatorFrame frame) {
        for (Spawned each : List.copyOf(spawned.values())) {
            each.run.observeActuatorFrame(frame);
        }
    }

    /**
     * @param systems the production systems
     * @param stage the world, whose ship creation and deletion a spawn uses
     */
    public ShipSpawnService(ScenarioSystems systems, ScenarioStage stage) {
        this(systems, stage, null);
    }

    public ShipSpawnService(ScenarioSystems systems, ScenarioStage stage, HangarService hangars) {
        this.hangars = hangars;
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
    }

    /** One spawned ship: its number, what it is, and the run that built it and holds what it took. */
    private static final class Spawned {
        final int number;
        final String shipName;
        final ScenarioRun run;
        /** Who asked, and is told how it goes. A copy's run does not carry them (see {@link #copy}). */
        final Optional<UUID> asker;
        /** What reads the source and builds the copy, for a copy; null for every other spawn. */
        final ShipCopy copy;

        Spawned(int number, String shipName, ScenarioRun run, Optional<UUID> asker, ShipCopy copy) {
            this.number = number;
            this.shipName = shipName;
            this.run = run;
            this.asker = asker;
            this.copy = copy;
        }

        Optional<ShipKey> ship() {
            List<ScenarioShip> ships = run.context().ships();
            return ships.isEmpty() ? Optional.empty() : Optional.of(ships.get(0).key());
        }

        boolean built() {
            return run.lifecycle() == ScenarioLifecycle.RUNNING;
        }
    }

    // ------------------------------------------------------------------ verbs

    @Override
    public List<String> kinds() {
        return Arrays.stream(Kind.values()).map(kind -> kind.id).toList();
    }

    @Override
    public List<String> spawn(String kindId, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player) {
        int number = start(kindId, dimension, origin, yawDegrees, player);
        return List.of(String.format(Locale.ROOT, "Spawning the %s as spawned ship %d: surveying for clear"
                + " ground beside you. The scenario, if one is running, is not touched.",
                spawned.get(number).shipName, number));
    }

    /**
     * {@link #spawn}, for a caller that waits on what it started (the far-ship gallery, Issue #999).
     *
     * @return the spawn's number, which {@link #standing} answers for
     * @throws DevCommandException when the server cannot take a spawn now, or the kind is unknown
     */
    public int start(String kindId, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player) {
        Objects.requireNonNull(kindId, "kind");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(player, "player");
        Kind kind = Kind.of(kindId).orElseThrow(() -> new DevCommandException("unknown ship '" + kindId
                + "'; spawn one of " + String.join(", ", kinds())));
        requireRoom();
        int number = nextRun++;
        ScenarioContext ctx = new ScenarioContext(RUN_BASE + number, SCOPE + number, systems, stage,
                new ScenarioStartRequest(dimension, origin, yawDegrees, player, OptionalInt.empty()));
        ScenarioRun run = new ScenarioRun(new Work("spawn-" + kind.id, () -> kind.arena,
                each -> steps(kind, number, each)), ctx, systems.now().tick());
        run.begin();
        spawned.put(number, new Spawned(number, kind.shipName, run, player, null));
        LOGGER.info("SPAWN {} {} requested at {} by {}", number, kind.id, origin, player.map(UUID::toString)
                .orElse("the console"));
        return number;
    }

    /**
     * What became of one spawn.
     *
     * @param number the spawn's number
     * @return empty while she is still being built; whether she stands once built; and once she has been taken away,
     *     failed or lost, what {@code ship spawned} said of it then. A number never spawned reads as never spawned.
     */
    public Optional<SpawnStanding> standing(int number) {
        Spawned each = spawned.get(number);
        if (each != null) {
            return each.built() ? Optional.of(new SpawnStanding(true, "")) : Optional.empty();
        }
        String why = ended.get(number);
        return Optional.of(new SpawnStanding(false, why == null ? "spawned ship " + number + " was never spawned"
                : why));
    }

    /**
     * How one spawn stands.
     *
     * @param stands whether she stands, built
     * @param why why not; empty when she stands
     */
    public record SpawnStanding(boolean stands, String why) { }

    /**
     * Refuses a spawn the server cannot take now: another battlefield holds it, it holds as many as it allows, or one
     * is still being built (a spawn builds one at a time).
     */
    private void requireRoom() {
        Optional<String> other = otherBattlefield.get();
        if (other.isPresent()) {
            throw new DevCommandException(other.orElseThrow() + " holds this server; no ship is spawned beside it");
        }
        if (spawned.size() >= MAX_SPAWNED) {
            throw new DevCommandException(spawned.size() + " spawned ships already stand, the most this server"
                    + " holds; /voidcraftdev ship despawn <number|all> takes one away");
        }
        Optional<Spawned> building = spawned.values().stream()
                .filter(each -> each.run.lifecycle() == ScenarioLifecycle.SETUP).findFirst();
        if (building.isPresent()) {
            throw new DevCommandException("spawned ship " + building.orElseThrow().number + " ("
                    + building.orElseThrow().shipName + ") is still being built; spawn the next when it is done");
        }
    }

    @Override
    public List<String> copy(ShipKey original, float yawDegrees, Optional<UUID> player) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(player, "player");
        requireRoom();
        for (Spawned each : spawned.values()) {
            if (each.ship().equals(Optional.of(original)) && !each.built()) {
                throw new DevCommandException("ship#" + original.value() + " is spawned ship " + each.number
                        + ", still being built; copy her when she is done");
            }
        }
        ShipCopySite site = ShipCopySite.of(systems, original);
        int number = nextRun++;
        ShipCopy copy = new ShipCopy(original, "Copy of ship#" + original.value(), site.rings());
        // The asker is told how it goes but is not the survey's exception: a spawn lies 24 blocks or more from whoever
        // asked, and a copy lies beside the ship she copies, so the player may be standing where she would be built
        // and the survey must see them there like any other entity.
        ScenarioContext ctx = new ScenarioContext(RUN_BASE + number, SCOPE + number, systems, stage,
                new ScenarioStartRequest(site.dimension(), site.origin(), yawDegrees, Optional.empty(),
                        OptionalInt.empty()));
        ctx.audience(line -> stage.announce(player, line));
        Standing standing = new Standing("the copy is yours; /voidcraftdev ship despawn " + number
                + " takes it away", "", "it");
        ScenarioRun run = new ScenarioRun(new Work("spawn-copy", copy::arena, each -> {
            List<ScenarioStep> steps = new ArrayList<>(copy.steps());
            addReport(steps, copy.shipName(), number, standing);
            return steps;
        }), ctx, systems.now().tick());
        run.begin();
        spawned.put(number, new Spawned(number, copy.shipName(), run, player, copy));
        LOGGER.info("SPAWN {} copy of ship#{} requested at {} by {}", number, original.value(), site.origin(),
                player.map(UUID::toString).orElse("the console"));
        return List.of(String.format(Locale.ROOT, "Copying ship#%d as spawned ship %d: reading her blocks a few"
                + " sections a tick, then building the copy on clear ground beside her. Nothing of hers changes.",
                original.value(), number));
    }

    @Override
    public List<String> spawned() {
        if (spawned.isEmpty()) {
            return List.of("no spawned ships; /voidcraftdev ship spawn <" + String.join("|", kinds()) + ">");
        }
        List<String> lines = new ArrayList<>();
        for (Spawned each : spawned.values()) {
            String state;
            if (each.built()) {
                state = "built";
            } else {
                state = each.run.lifecycle() + ", " + each.run.currentStep().map(ScenarioStep::description)
                        .orElse("finishing");
            }
            lines.add(String.format(Locale.ROOT, "%d  %s  %s  %s", each.number, each.shipName,
                    each.ship().map(key -> "ship#" + key.value()).orElse("no ship yet"), state));
        }
        return lines;
    }

    @Override
    public List<String> despawn(String which) {
        Objects.requireNonNull(which, "which");
        List<Spawned> chosen;
        if ("all".equalsIgnoreCase(which)) {
            chosen = List.copyOf(spawned.values());
            if (chosen.isEmpty()) {
                return List.of("no spawned ships to take away");
            }
        } else {
            int number;
            try {
                number = Integer.parseInt(which);
            } catch (NumberFormatException notANumber) {
                throw new DevCommandException("despawn takes a number /voidcraftdev ship spawned lists, or all");
            }
            Spawned one = spawned.get(number);
            if (one == null) {
                throw new DevCommandException("there is no spawned ship " + number
                        + "; /voidcraftdev ship spawned lists them");
            }
            chosen = List.of(one);
        }
        List<String> lines = new ArrayList<>();
        for (Spawned each : chosen) {
            lines.add(release(each, "despawned"));
        }
        return lines;
    }

    // ------------------------------------------------------------------ the tick

    /**
     * Advances every spawn's run by one tick, and every few ticks gives back what a lost ship held.
     *
     * @param drained the station commands answered this tick, which a setup engineer's presses wait on
     */
    public void tick(List<CommandAcknowledgement> drained) {
        Objects.requireNonNull(drained, "drained");
        ticks++;
        for (Spawned each : List.copyOf(spawned.values())) {
            ScenarioRun run = each.run;
            try {
                run.context().crew().observe(drained);
                run.tick(systems.now().tick());
            } catch (RuntimeException broken) {
                LOGGER.error("SPAWN {} threw outside a step", each.number, broken);
                run.broke(broken.getClass().getSimpleName() + ": " + broken.getMessage());
            }
            if (!run.lifecycle().advancing()) {
                String line = release(each, "failed: " + run.failure());
                stage.announce(each.asker, "[SPAWN] " + line);
            }
        }
        if (ticks % SUPERVISE_PERIOD == 0) {
            for (Spawned each : List.copyOf(spawned.values())) {
                Optional<ShipKey> ship = each.ship();
                if (each.built() && ship.isPresent() && gone(ship.orElseThrow())) {
                    String line = release(each, "lost: ship#" + ship.orElseThrow().value() + " is gone");
                    stage.announce(each.asker, "[SPAWN] " + line);
                }
            }
        }
    }

    /** Gives back everything every spawned ship holds, because the server is stopping. */
    public void shutdown() {
        for (Spawned each : List.copyOf(spawned.values())) {
            LOGGER.info("SPAWN shutdown: {}", release(each, "the server stopped"));
        }
    }

    /** @return how many spawned ships stand or are being built */
    int count() {
        return spawned.size();
    }

    /**
     * The ship a spawn built, once discovery has promoted it.
     *
     * @param number the spawn's number
     * @return the ship
     */
    Optional<ScenarioShip> ship(int number) {
        Spawned each = spawned.get(number);
        if (each == null || each.run.context().ships().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(each.run.context().ships().get(0));
    }

    /**
     * The scan of the ship a copy is made from.
     *
     * @param number the spawn's number
     * @return the scan, empty when there is no such spawn or it is not a copy
     */
    Optional<ShipScan> scan(int number) {
        Spawned each = spawned.get(number);
        return each == null || each.copy == null ? Optional.empty() : Optional.of(each.copy.scan());
    }

    /**
     * The labels of the steps a spawn is built by, in order.
     *
     * @param number the spawn's number
     * @return the labels, empty when there is no such spawn
     */
    List<String> labels(int number) {
        Spawned each = spawned.get(number);
        return each == null ? List.of() : each.run.labels();
    }

    /**
     * What the steps a spawn is built by say they do, in order.
     *
     * @param number the spawn's number
     * @return the descriptions, empty when there is no such spawn
     */
    List<String> descriptions(int number) {
        Spawned each = spawned.get(number);
        return each == null ? List.of() : each.run.descriptions();
    }

    /**
     * Whether a spawn has been built and handed over.
     *
     * @param number the spawn's number
     * @return true once built
     */
    boolean built(int number) {
        Spawned each = spawned.get(number);
        return each != null && each.built();
    }

    private String release(Spawned each, String why) {
        spawned.remove(each.number);
        ScenarioContext ctx = each.run.context();
        if (each.run.lifecycle().advancing()) {
            each.run.cancel(why);
        }
        int seats = ctx.crew().standDown(systems.now());
        List<String> failures = ctx.resources().releaseAll();
        String line = String.format(Locale.ROOT, "spawned ship %d (%s) %s; %s", each.number, each.shipName, why,
                failures.isEmpty() ? "everything its build held was given back"
                        : "cleanup left: " + String.join("; ", failures));
        if (seats > 0) {
            line += "; " + seats + " crew seats closed";
        }
        ended.put(each.number, line);
        LOGGER.info("SPAWN {}", line);
        return line;
    }

    /**
     * Whether a ship is gone for good: retired, or pruned from the directory after retiring. A ship
     * merely unloaded is not gone.
     */
    private boolean gone(ShipKey ship) {
        ShipResult<ShipLifecycleState> state = systems.directory().stateOf(ship);
        if (state.isAvailable()) {
            return state.orElseThrow() == ShipLifecycleState.RETIRED;
        }
        return state.fault().map(fault -> fault.code() == FaultCode.SHIP_UNKNOWN).orElse(false);
    }

    // ------------------------------------------------------------------ the builds

    /** What a kind's build says about the ship once it stands. */
    private record Standing(String hold, String extra, String pronoun) {
    }

    /**
     * A spawn's steps. The switch over {@link Kind} has no default: a kind added without a build is a
     * compile error here, not a drone built under another kind's name.
     */
    private List<ScenarioStep> steps(Kind kind, int number, ScenarioRun run) {
        List<ScenarioStep> steps = new ArrayList<>();
        Standing standing = switch (kind) {
            case ENDEAVOUR -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip endeavour = new CrewedShip(SandboxScenario.ENDEAVOUR);
                SandboxScenario.Keeper keeper = new SandboxScenario.Keeper();
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.endeavour(endeavour));
                steps.add(keeper.find(endeavour));
                yield new Standing("the Endeavour is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case ENDEAVOUR_2 -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(EndeavourTwoHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.endeavourTwoKeeper();
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.endeavourTwo(ship));
                steps.add(keeper.find(ship));
                yield new Standing("Endeavour 2 is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case ENDEAVOUR_3 -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(EndeavourThreeHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.endeavourThreeKeeper();
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.endeavourThree(ship));
                steps.add(keeper.find(ship));
                yield new Standing("Endeavour 3 is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case ENDEAVOUR_4 -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(EndeavourFourHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.refitKeeper(EndeavourFourHull.SHIP_NAME);
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.endeavourFour(ship));
                steps.add(keeper.find(ship));
                yield new Standing("Endeavour 4 is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case ENDEAVOUR_5 -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(EndeavourFiveHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.refitKeeper(EndeavourFiveHull.SHIP_NAME);
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.endeavourFive(ship));
                steps.add(keeper.find(ship));
                yield new Standing("Endeavour 5 is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 -> {
                ResolutionRefit refit = ResolutionRefit.byId(kind.id).orElseThrow();
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(kind.shipName);
                var keeper = refit.keeper();
                run.monitor(keeper::observe);
                steps.addAll(refit.build(ship, 0, 0, refit.blueprint(), refit.fitted(), true));
                steps.add(keeper.find(ship));
                yield new Standing(kind.shipName + " is yours; /voidcraftdev ship despawn " + number
                        + " takes her away", " Enter through the lower deck airlock.", "her");
            }
            case STRAKE -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip strake = new CrewedShip(SandboxScenario.STRAKE);
                SandboxScenario.Keeper keeper = new SandboxScenario.Keeper(SandboxScenario.STRAKE,
                        List.of(new SandboxScenario.AirlockSite("starboard airlock", StrakeHull.AIRLOCK_CONTROLLER,
                                SandboxScenario.Zone::strake)));
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.strake(strake));
                steps.add(keeper.find(strake));
                yield new Standing("the Strake is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her starboard airlock cycles as you walk up to it; every console is free.", "her");
            }
            case HORIZON -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip horizon = new CrewedShip(HorizonHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.horizonKeeper();
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.horizonBuild());
                steps.add(keeper.find(horizon));
                yield new Standing("the Horizon is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Board through her starboard airlock; every console is free.", "her");
            }
            case DRONE -> {
                steps.add(ScenarioBuild.survey(RINGS));
                steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "drone-pad", r -> {
                    BlockCell at = r.context().requireSite().cell(0, 1, 0);
                    return BlockRegion.between(new BlockCell(at.x() - 8, at.y() - 1, at.z() - 6),
                            new BlockCell(at.x() + 8, at.y() - 1, at.z() + 6));
                }));
                steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, SandboxScenario.DRONE,
                        r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(),
                        (r, ship) -> EndeavourHull.targetDrone(),
                        ScenarioBuild.fitted(List.of(StationRoles.TACTICAL), PowerTypes.GENERATOR, 2,
                                ShieldEmitterTypes.EMITTER, 1, WeaponTypes.BEAM_MOUNT, 1)));
                yield new Standing("the drone stands; /voidcraftdev ship despawn " + number + " takes it away", "",
                        "it");
            }
            case HALCYON -> {
                steps.add(ScenarioBuild.survey(RINGS));
                SandboxScenario.Keeper keeper = new SandboxScenario.Keeper(HalcyonHull.SHIP_NAME,
                        List.of(new SandboxScenario.AirlockSite("port airlock", HalcyonHull.AIRLOCK_CONTROLLER,
                                SandboxScenario.Zone::halcyon)));
                run.monitor(keeper::observe);
                CrewedShip halcyon = new CrewedShip(HalcyonHull.SHIP_NAME);
                steps.addAll(HalcyonHull.build(halcyon, "", 0, 0));
                steps.add(keeper.find(halcyon));
                yield new Standing("the Halcyon is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her port airlock cycles as you walk up to it; her Conn seat runs every system.", "her");
            }
            case BASTION -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip bastion = new CrewedShip(BastionHull.SHIP_NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.bastionKeeper();
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.bastion(bastion));
                steps.add(ScenarioBuild.keepGroundLoaded());
                steps.add(keeper.find(bastion));
                yield new Standing("the Bastion is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her D4 airlocks cycle as you walk up to them; every console is free.", "her");
            }
            case THESSALY, CONCORDANCE -> {
                steps.add(ScenarioBuild.survey(RINGS));
                String shipName = kind == Kind.THESSALY ? ThessalyHull.SHIP_NAME : ConcordanceHull.SHIP_NAME;
                CrewedShip ship = new CrewedShip(shipName);
                SandboxScenario.Keeper keeper = SandboxScenario.originalKeeper(shipName);
                run.monitor(keeper::observe);
                steps.addAll(kind == Kind.THESSALY ? SandboxScenario.thessaly(ship)
                        : SandboxScenario.concordance(ship));
                steps.add(ScenarioBuild.keepGroundLoaded());
                steps.add(keeper.find(ship));
                yield new Standing(shipName + " is yours; /voidcraftdev ship despawn " + number + " takes her away",
                        " Her airlocks cycle as you walk up to them; every console is free.", "her");
            }
            case AETERNUM -> {
                steps.add(ScenarioBuild.survey(RINGS));
                CrewedShip ship = new CrewedShip(AeternumFrame.NAME);
                SandboxScenario.Keeper keeper = SandboxScenario.originalKeeper(ship.name());
                run.monitor(keeper::observe);
                steps.addAll(SandboxScenario.aeternum(ship, hangars));
                steps.add(ScenarioBuild.keepGroundLoaded());
                steps.add(keeper.find(ship));
                yield new Standing(ship.name() + " is yours; /voidcraftdev ship despawn " + number
                        + " takes her away", " Three bridges, four electrical buses and two shuttle bays.", "her");
            }
            case TEMPEST, COSCO -> {
                HullProfile profile = kind == Kind.COSCO ? HullProfile.COSCO : HullProfile.TEMPEST;
                CrewedShip tempest = new CrewedShip(profile.shipKey());
                CoscoHull[] hull = new CoscoHull[1];
                SandboxScenario.Keeper[] keeper = new SandboxScenario.Keeper[1];
                // Both are held on their drydock clamps until the first thrust is published for them: a spawned Cosco
                // let go freely beside other ships left her drydock upwards (Issue #999's gallery, 2026-12-28).
                steps.addAll(CoscoSandbox.build(run, profile, tempest, hull, keeper, ScenarioBuild.survey(RINGS),
                        true));
                steps.add(ScenarioBuild.keepGroundLoaded());
                steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "airlock-keeper", "find her airlock controllers",
                        r -> keeper[0].locate(r, tempest)));
                yield new Standing("the " + profile.shipKey() + " is yours; /voidcraftdev ship despawn " + number
                        + " takes her away", " Her airlocks cycle as you walk up to them; her consoles are free and her"
                        + " interior doors are on automatic.", "her");
            }
        };
        addReport(steps, kind.shipName, number, standing);
        return steps;
    }

    /** What every spawn ends with: the report, and the step that holds her for as long as she stands. */
    private static void addReport(List<ScenarioStep> steps, String shipName, int number, Standing standing) {
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "spawned", "report the spawn", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip ship = ctx.ship(shipName);
            int components = ctx.systems().registry().recordsOf(ship.key()).size();
            r.outcome(shipName + " spawned: ship#" + ship.key().value() + ", " + components + " components");
            r.beat(String.format(Locale.ROOT, "%s spawned as ship#%d at %s: %d components discovered.%s"
                            + " /voidcraftdev ship despawn %d takes %s away.", shipName, ship.key().value(),
                    ctx.requireSite().cell(0, 1, 0), components, standing.extra(), number, standing.pronoun()));
        }));
        // Hers until despawned: one step that renews itself before its timeout, so the airlock keeper
        // keeps minding her lock for as long as she stands.
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "stands", standing.hold(), HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("stands") : StepOutcome.CONTINUE,
                held -> standing.hold()));
    }

    /**
     * A spawn's steps, run as a scenario run is, reporting as SPAWN.
     *
     * @param id what it spawns, such as {@code halcyon} or {@code copy}
     * @param room the room it needs, asked for each time the survey looks, since a copy cannot know it until it has
     *     measured the ship it copies
     * @param script the steps
     */
    private record Work(String id, java.util.function.Supplier<ArenaPlan> room,
            java.util.function.Function<ScenarioRun, List<ScenarioStep>> script) implements ScenarioDefinition {

        @Override
        public String title() {
            return "SPAWN";
        }

        @Override
        public String summary() {
            return "a ship spawned beside the player";
        }

        @Override
        public ArenaPlan arena() {
            return room.get();
        }

        @Override
        public boolean guardsArena() {
            return false;
        }

        @Override
        public boolean keepsBattlefield() {
            return false;
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            return script.apply(run);
        }
    }
}
