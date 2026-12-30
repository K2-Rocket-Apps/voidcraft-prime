package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What one run acts through: the production systems, the stage, its crews, the ships it built and
 * everything it has taken from the world.
 */
public final class ScenarioContext {

    private final int runNumber;
    private final String scope;
    private final ScenarioSystems systems;
    private final ScenarioStage stage;
    private ScenarioStartRequest request;
    private final ScenarioResources resources = new ScenarioResources();
    private final ScriptedCrew crew;
    private final Map<String, ScenarioShip> ships = new LinkedHashMap<>();
    private ArenaSite site;
    private final List<BlockRegion> ground = new ArrayList<>();
    private List<ScenarioStage.ForcedChunks> arenaChunks = List.of();
    private boolean observed;
    private final int size;
    private java.util.function.Consumer<String> audience;

    ScenarioContext(int runNumber, String scope, ScenarioSystems systems, ScenarioStage stage,
            ScenarioStartRequest request) {
        this(runNumber, scope, systems, stage, request, 0);
    }

    public ScenarioContext(int runNumber, String scope, ScenarioSystems systems, ScenarioStage stage,
            ScenarioStartRequest request, int size) {
        this.size = size;
        this.runNumber = runNumber;
        this.scope = Objects.requireNonNull(scope, "scope");
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
        this.request = Objects.requireNonNull(request, "request");
        this.crew = new ScriptedCrew(systems, runNumber);
        this.audience = line -> stage.announce(request.player(), line);
    }

    /**
     * Tells the run's audience something: by default whoever started it, through the stage. A match (Issue #313)
     * tells every participant instead ({@link #audience}).
     *
     * @param line what to say
     */
    public void announce(String line) {
        audience.accept(Objects.requireNonNull(line, "line"));
    }

    /**
     * Shows whoever started the run some words on the picture as well (chasestage): the words they were told in chat,
     * for a view where chat cannot be read. A match's participants are not sent captions.
     *
     * @param caption the words
     */
    public void caption(dev.voidcraft.contract.scenario.ScenarioCaption caption) {
        stage.caption(request.player(), Objects.requireNonNull(caption, "caption"));
    }

    /**
     * Replaces who {@link #announce} tells.
     *
     * @param audience what each announcement is handed to
     */
    public void audience(java.util.function.Consumer<String> audience) {
        this.audience = Objects.requireNonNull(audience, "audience");
    }

    /** @return this server's run counter at the time the run started */
    public int runNumber() {
        return runNumber;
    }

    /** @return the name every claim and resource of this run is filed under */
    public String scope() {
        return scope;
    }

    public ScenarioSystems systems() {
        return systems;
    }

    public ScenarioStage stage() {
        return stage;
    }

    public ScenarioStartRequest request() {
        return request;
    }

    /**
     * Replaces where and from whom the run was asked, before its survey: a copy measures the ship she copies once the
     * ship has been read, which for a capital hull is long after the command was typed and may be a long way from
     * where the ship was.
     *
     * @param refreshed the request the survey should judge
     */
    void rebase(ScenarioStartRequest refreshed) {
        this.request = Objects.requireNonNull(refreshed, "refreshed");
    }

    /** @return the size this run was started with ({@link ScenarioDefinition#size}), or 0 for none */
    public int size() {
        return size;
    }

    /** @return the dimension the run is staged in */
    public DimensionKey dimension() {
        return request.dimension();
    }

    public ScenarioResources resources() {
        return resources;
    }

    public ScriptedCrew crew() {
        return crew;
    }

    /** @return the current server tick */
    public TickStamp now() {
        return systems.now();
    }

    /**
     * Records a ship the run built.
     *
     * @param ship the ship
     */
    public void addShip(ScenarioShip ship) {
        if (ships.putIfAbsent(ship.name(), ship) != null) {
            throw new IllegalStateException("a run already has a ship named " + ship.name());
        }
        // ADR-0141 D4: the ship's computer says which ship she is by the name her run built her under. It is a display
        // name only, kept for the server run: the engine's slug, which other systems find ships by, is never written.
        namer.accept(ship.key(), ship.name());
    }

    private static volatile java.util.function.BiConsumer<dev.voidcraft.model.ship.ShipKey, String> namer =
            (key, name) -> { };

    /**
     * Where a run's ship names go, once a server start: the ship computer says them (ADR-0141 D4).
     *
     * @param naming called with each ship a run builds and the name it builds her under
     */
    public static void useShipNamer(java.util.function.BiConsumer<dev.voidcraft.model.ship.ShipKey, String> naming) {
        namer = java.util.Objects.requireNonNull(naming, "naming");
    }

    /**
     * A ship by its scenario name.
     *
     * @param name the name
     * @return the ship
     * @throws ScenarioException when the run has not built it
     */
    public ScenarioShip ship(String name) {
        ScenarioShip ship = ships.get(name);
        if (ship == null) {
            throw new ScenarioException("the run has not built " + name + " yet");
        }
        return ship;
    }

    /** @return every ship the run built, in build order */
    public List<ScenarioShip> ships() {
        return List.copyOf(ships.values());
    }

    /** @return where the arena went, once surveyed */
    public Optional<ArenaSite> site() {
        return Optional.ofNullable(site);
    }

    /**
     * The surveyed arena.
     *
     * @return the site
     * @throws ScenarioException before the survey
     */
    public ArenaSite requireSite() {
        if (site == null) {
            throw new ScenarioException("the arena has not been surveyed");
        }
        return site;
    }

    /**
     * Records world blocks the run laid for a ship to stand on: a pad or a drydock pylon. They are what
     * {@link ScenarioBuild#keepGroundLoaded} keeps loaded once the arena is built.
     *
     * @param region the blocks
     */
    public void laidGround(BlockRegion region) {
        ground.add(Objects.requireNonNull(region, "region"));
    }

    /** @return every region the run laid for a ship to stand on, in the order laid */
    public List<BlockRegion> ground() {
        return List.copyOf(ground);
    }

    /** @return the chunks the run holds forced for its arena: the surveyed arena, or once narrowed its ground */
    public List<ScenarioStage.ForcedChunks> arenaChunks() {
        return arenaChunks;
    }

    void arenaChunks(List<ScenarioStage.ForcedChunks> held) {
        this.arenaChunks = List.copyOf(held);
    }

    /** @return whether the observer's camera has been captured for restoring */
    boolean observed() {
        return observed;
    }

    void observed(boolean captured) {
        this.observed = captured;
    }

    void site(ArenaSite surveyed) {
        this.site = Objects.requireNonNull(surveyed, "surveyed");
    }
}
