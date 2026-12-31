package dev.voidcraft.bootstrap.navigation;

import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationCharts;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.domain.navigation.RoutePlanner;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.navigation.FileNavigationStore;
import dev.voidcraft.persistence.navigation.NavigationSaveCodec;
import dev.voidcraft.replication.navigation.NavMapProjector;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #42's navigation on a running server (ADR-0169): the charts from the jar and the operator's file, the catalog
 * built over the live celestial registry, every ship's charts and confirmed route saved in
 * {@code <world>/voidcraft/navigation/navigation.dat}, the survey pass, and the Helm map's projection.
 *
 * <p>It is composed before space starts, so the Helm's {@code nav.set_route} handler can be registered with every
 * other, and {@link #attach attached} once space has booted; until then the catalog is empty and every route
 * request is answered {@code UNKNOWN_DESTINATION}. Nothing here may take the server down: a charts file that will not
 * read is logged and the jar's charts stand, a save that will not read is set aside or kept as the store says.
 *
 * <p>Every second ({@link #PASS_TICKS}), on the server thread: the catalog is rebuilt when the registry's revision
 * moved (a content reload, a quarantine), each active ship is surveyed from the server's own position for her, and
 * every plan is checked; every ten seconds a changed state is handed to the store's writer thread.
 */
public final class NavigationRuntime {

    /** The jar's charts. */
    public static final String JAR_CHARTS = "/data/voidcraft/navigation/charts.json";
    /** The operator's charts, beside {@code space-content.json}. */
    public static final String OPERATOR_CHARTS = "navigation-charts.json";
    /** How often the survey pass runs. */
    public static final int PASS_TICKS = 20;
    /** How often a changed state is saved. */
    public static final int SAVE_TICKS = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/navigation");

    private final Path voidcraftDirectory;
    private final NavigationService service;
    private final NavMapProjector projector;
    private final FileNavigationStore store;
    private final DelegatingSpace space;
    private volatile java.util.function.Function<CelestialKey, Optional<dev.voidcraft.model.celestial.BodyLook>>
            lookSource = key -> Optional.empty();
    private volatile Supplier<Optional<CelestialRegistry>> registry = Optional::empty;
    private volatile java.util.function.Function<ShipKey, dev.voidcraft.domain.navigation.InstrumentReach> reaches =
            ship -> dev.voidcraft.domain.navigation.InstrumentReach.NONE;
    private long registryRevision = -1L;
    private long savedVersion = -1L;
    private boolean restored;

    /**
     * @param voidcraftDirectory {@code <world>/voidcraft}
     * @param locator where the server holds each ship
     * @param celestialTick the celestial clock
     */
    public NavigationRuntime(Path voidcraftDirectory, NavigationService.ShipLocator locator,
            LongSupplier celestialTick) {
        this.voidcraftDirectory = Objects.requireNonNull(voidcraftDirectory, "voidcraftDirectory");
        this.space = new DelegatingSpace();
        this.service = new NavigationService(space, RouteCostModel.standard(), locator, celestialTick);
        this.projector = new NavMapProjector(service, key -> lookSource.apply(key));
        this.store = new FileNavigationStore(voidcraftDirectory.resolve("navigation"));
    }

    /** @return the navigation the Helm handler and the map read */
    public NavigationService service() {
        return service;
    }

    /** @return where bodies are, once space is attached */
    public NavigationSpace space() {
        return space;
    }

    /**
     * Space has booted: build the catalog over its registry, restore the save, and check every plan against it.
     *
     * @param registrySource the registry, read on the server thread
     * @param spaceSource where bodies are
     * @param looks each body's admitted look, for how the map draws it
     */
    public void attach(Supplier<Optional<CelestialRegistry>> registrySource,
            Supplier<Optional<NavigationSpace>> spaceSource,
            java.util.function.Function<CelestialKey, Optional<dev.voidcraft.model.celestial.BodyLook>> looks) {
        this.lookSource = Objects.requireNonNull(looks, "looks");
        this.registry = Objects.requireNonNull(registrySource, "registrySource");
        space.source = Objects.requireNonNull(spaceSource, "spaceSource");
        if (restored) {
            rebuild(readCharts());
            return;
        }
        restored = true;
        // The save first: its revision seeds the first build, so a revision never goes back across a restart.
        FileNavigationStore.Load load = store.load();
        load.saved().ifPresent(saved -> service.seedRevision(saved.catalogRevision(), saved.catalogFingerprint()));
        rebuild(readCharts());
        restore(load);
    }

    private void restore(FileNavigationStore.Load load) {
        switch (load.outcome()) {
            case LOADED -> {
                NavigationSaveCodec.Saved saved = load.saved().orElseThrow();
                service.knowledge().restore(saved.charts());
                service.plans().restore(saved.plans());
                int stale = service.plans().revalidate(service.catalog(), service.knowledge());
                LOGGER.info("Voidcraft navigation restored {} chart entries and {} confirmed routes ({} now stale)",
                        saved.charts().size(), saved.plans().size(), stale);
            }
            case ABSENT -> LOGGER.info("Voidcraft navigation: {}", load.detail());
            default -> LOGGER.error("Voidcraft navigation: {}", load.detail());
        }
        savedVersion = version();
    }

    private long version() {
        return service.knowledge().version() * 31 + service.plans().version() * 7 + service.catalog().revision();
    }

    /**
     * A ship retired: her charts and route go with her, which keeps the books to ships that exist.
     *
     * @param ship the ship
     */
    public void retired(ShipKey ship) {
        service.forget(ship);
    }

    private void rebuild(NavigationCharts charts) {
        Optional<CelestialRegistry> live = registry.get();
        if (live.isEmpty()) {
            return;
        }
        long before = service.catalog().revision();
        NavigationCatalog catalog = service.rebuild(charts, live.get());
        registryRevision = live.get().revision();
        if (catalog.revision() != before) {
            LOGGER.info("Voidcraft navigation catalog revision {}: {} destinations, {} lanes, {} refused",
                    catalog.revision(), catalog.size(), catalog.lanes().size(), catalog.refusals().size());
            for (NavigationCatalog.Refusal refusal : catalog.refusals().subList(0,
                    Math.min(16, catalog.refusals().size()))) {
                LOGGER.warn("Voidcraft navigation refused {}: {}", refusal.key(), refusal.reason());
            }
        }
    }

    /** The jar's charts with the operator's laid over them; a file that will not read is reported and skipped. */
    NavigationCharts readCharts() {
        NavigationCharts charts = NavigationCharts.EMPTY;
        try (InputStream in = NavigationRuntime.class.getResourceAsStream(JAR_CHARTS)) {
            if (in == null) {
                LOGGER.error("Voidcraft navigation: the jar has no {}", JAR_CHARTS);
            } else {
                charts = NavigationChartsParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                        "jar charts");
            }
        } catch (IOException unreadable) {
            LOGGER.error("Voidcraft navigation: the jar's charts could not be read", unreadable);
        }
        Path operator = voidcraftDirectory.resolve(OPERATOR_CHARTS);
        if (Files.isRegularFile(operator)) {
            try {
                charts = charts.overlaidWith(NavigationChartsParser.parse(Files.readString(operator,
                        StandardCharsets.UTF_8), OPERATOR_CHARTS));
            } catch (IOException | RuntimeException unreadable) {
                LOGGER.error("Voidcraft navigation: {} could not be read; the jar's charts stand", OPERATOR_CHARTS,
                        unreadable);
            }
        }
        for (String refusal : charts.refusals()) {
            LOGGER.warn("Voidcraft navigation charts: {}", refusal);
        }
        return charts;
    }

    /**
     * Where each ship's working survey instruments carry her charts (ADR-0184 D5); without it, the plain survey alone.
     *
     * @param byShip a ship's reach; never null for a ship
     */
    public void useInstrumentReach(
            java.util.function.Function<ShipKey, dev.voidcraft.domain.navigation.InstrumentReach> byShip) {
        this.reaches = java.util.Objects.requireNonNull(byShip, "byShip");
    }

    /**
     * One server tick.
     *
     * @param serverTick the server's tick count
     * @param activeShips the ships the Ship API holds active now
     */
    public void tick(long serverTick, java.util.Collection<ShipKey> activeShips) {
        if (serverTick % PASS_TICKS != 0) {
            return;
        }
        try {
            Optional<CelestialRegistry> live = registry.get();
            if (live.isPresent() && live.get().revision() != registryRevision) {
                rebuild(service.charts());
            }
            for (ShipKey ship : activeShips) {
                service.survey(ship, reaches.apply(ship));
            }
            service.plans().revalidate(service.catalog(), service.knowledge());
            if (serverTick % SAVE_TICKS == 0) {
                saveIfChanged();
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft navigation pass failed; it runs again next second", failure);
        }
    }

    private void saveIfChanged() {
        long now = version();
        if (now == savedVersion || !restored) {
            return;
        }
        byte[] bytes;
        try {
            bytes = NavigationSaveCodec.encode(new NavigationSaveCodec.Saved(service.catalog().revision(),
                    service.catalog().fingerprint(), service.knowledge().snapshot(), service.plans().snapshot()));
        } catch (IllegalArgumentException tooLarge) {
            LOGGER.error("Voidcraft navigation not saved; the previous navigation.dat stands: {}",
                    tooLarge.getMessage());
            savedVersion = now;
            return;
        }
        store.save(bytes);
        savedVersion = now;
    }

    /**
     * Gives the star map her crew's sensor picture (Issue #43).
     *
     * @param source the ships each ship's crew hold, with disclosed positions only
     */
    public void useContacts(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            java.util.List<dev.voidcraft.replication.navigation.NavMapProjector.Sensed>> source) {
        projector.useContacts(source);
    }

    /**
     * Gives the star map where each ship's people fell out of her warp bubble (Issue #43).
     *
     * @param source each ship's overboard records, newest last
     */
    public void useOverboard(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            java.util.List<dev.voidcraft.replication.navigation.NavMapProjector.Overboard>> source) {
        projector.useOverboard(source);
    }

    /**
     * Gives the star map its warp layer: what each ship's own warp scanner reads (ADR-0186).
     *
     * @param source each ship's traces, as her crew may already be shown them
     */
    public void useWarpTraces(java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
            java.util.List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace>> source) {
        projector.useWarpTraces(source);
    }

    /**
     * @param ship whose charts
     * @param request what the seat asked for
     * @return the seat's view
     */
    public NavMapView map(ShipKey ship, NavMapRequest request) {
        return projector.project(ship, request);
    }

    /** Saves what changed and stops the writer. */
    public void stop() {
        saveIfChanged();
        store.close();
    }

    // ------------------------------------------------------------------ developer command (ADR-0169 D9)

    /**
     * {@code /voidcraftdev nav ...}: read and drive navigation for one ship, through the same service the Helm uses.
     *
     * @param words the arguments after {@code nav}
     * @return the reply lines
     */
    public List<String> command(String[] words) {
        if (words.length == 0) {
            return usage();
        }
        try {
            return switch (words[0]) {
                case "status" -> status();
                case "reload" -> reload();
                case "route" -> route(words);
                case "plan" -> plan(words);
                case "chart" -> chart(words);
                case "where" -> where(words);
                default -> usage();
            };
        } catch (IllegalArgumentException bad) {
            return List.of("refused: " + bad.getMessage());
        }
    }

    private static List<String> usage() {
        return List.of("nav status | reload | where <ship> | route <ship> <destination> [fastest|safest]",
                "nav plan <ship> [confirm <destination> [fastest|safest] | clear | check]",
                "nav chart <ship> <destination|lane> <charted|surveyed>");
    }

    private List<String> status() {
        NavigationCatalog catalog = service.catalog();
        List<String> lines = new ArrayList<>();
        lines.add("catalog revision " + catalog.revision() + ": " + catalog.size() + " destinations, "
                + catalog.lanes().size() + " lanes, " + catalog.systems().size() + " systems, "
                + catalog.refusals().size() + " refused");
        lines.add("charts: " + service.knowledge().knowers() + " ships, " + service.knowledge().entries()
                + " entries (cap " + dev.voidcraft.domain.navigation.NavigationKnowledge.MAX_ENTRIES + "), "
                + service.knowledge().refused() + " refused at a cap");
        lines.add("confirmed routes: " + service.plans().size() + "; save: "
                + (store.savesRefused() ? "REFUSED this run (see the log)" : "on")
                + store.lastFailure().map(failure -> ", last write failed: " + failure.getMessage()).orElse(""));
        int shown = Math.min(8, catalog.refusals().size());
        for (NavigationCatalog.Refusal refusal : catalog.refusals().subList(0, shown)) {
            lines.add("  refused " + refusal.key() + ": " + refusal.reason());
        }
        return lines;
    }

    private List<String> reload() {
        rebuild(readCharts());
        return List.of("charts reloaded: catalog revision " + service.catalog().revision() + ", "
                + service.catalog().refusals().size() + " refused; " + service.charts().refusals().size()
                + " file refusals (see the server log)");
    }

    private List<String> where(String[] words) {
        ShipKey ship = ship(words, 1);
        Optional<RouteOrigin> origin = service.originOf(ship);
        return List.of("ship " + ship.value() + ": " + origin.map(Object::toString).orElse("in no system and no "
                + "surface world (or not loaded)"));
    }

    private List<String> route(String[] words) {
        ShipKey ship = ship(words, 1);
        CelestialKey destination = key(words, 2);
        List<String> lines = new ArrayList<>();
        for (RoutePreference preference : preferences(words, 3)) {
            RoutePlanner.Result result = service.plan(ship, destination, preference);
            lines.add(preference + ": " + result.fault().map(fault -> "no route, " + fault)
                    .orElseGet(() -> summary(result.plan().orElseThrow())) + " (" + result.expansions()
                    + " expanded)");
            result.plan().ifPresent(plan -> plan.legs().forEach(leg -> lines.add("  " + leg(leg))));
        }
        return lines;
    }

    private List<String> plan(String[] words) {
        ShipKey ship = ship(words, 1);
        if (words.length > 2 && words[2].equals("clear")) {
            return List.of(service.plans().clear(ship) ? "cleared" : "she had no route");
        }
        if (words.length > 2 && words[2].equals("confirm")) {
            CelestialKey destination = key(words, 3);
            RoutePreference preference = preferences(words, 4).get(0);
            RoutePlanner.Result result = service.plan(ship, destination, preference);
            if (result.plan().isEmpty()) {
                return List.of("refused: " + result.fault().orElseThrow());
            }
            service.plans().confirm(result.plan().get(), service.tick(), service.knowledge().revision(ship));
            return List.of("confirmed (developer, no station lease): " + summary(result.plan().get()));
        }
        Optional<RoutePlanBook.Confirmed> confirmed = service.plans().of(ship);
        if (confirmed.isEmpty()) {
            return List.of("ship " + ship.value() + " has no confirmed route");
        }
        List<String> lines = new ArrayList<>();
        lines.add(confirmed.get().status() + (confirmed.get().reason() == dev.voidcraft.model.navigation.StaleReason
                .NONE ? "" : " (" + confirmed.get().reason() + ")") + ": " + summary(confirmed.get().plan())
                + " check=" + service.plans().check(ship, confirmed.get().plan().digest()));
        confirmed.get().plan().legs().forEach(leg -> lines.add("  " + leg(leg)));
        return lines;
    }

    private List<String> chart(String[] words) {
        ShipKey ship = ship(words, 1);
        CelestialKey key = key(words, 2);
        if (words.length < 4) {
            throw new IllegalArgumentException("chart needs a level");
        }
        ChartLevel level = ChartLevel.valueOf(words[3].toUpperCase(Locale.ROOT));
        boolean known = service.catalog().destination(key).isPresent() || service.catalog().lane(key).isPresent();
        if (!known) {
            throw new IllegalArgumentException(key + " is not in the catalog");
        }
        boolean raised = service.knowledge().raise(ship, key, level);
        service.plans().revalidate(service.catalog(), service.knowledge());
        return List.of(raised ? "ship " + ship.value() + " now has " + key + " " + level
                : "nothing changed (she already knew that much, or a cap refused it)");
    }

    private static String summary(dev.voidcraft.model.navigation.RoutePlan plan) {
        return plan.legs().size() + " legs, " + plan.estimatedSeconds() + " s, warp="
                + (plan.warpRequired() ? "REQUIRED" : "no") + ", known=" + plan.knownFeatures() + ", suspected="
                + plan.suspectedFeatures() + ", unsurveyed=" + plan.unsurveyedLegs() + ", catalog="
                + plan.catalogRevision() + ", digest=" + Long.toHexString(plan.digest());
    }

    private static String leg(RouteLeg leg) {
        return leg.mode() + " -> " + leg.to() + " " + Math.round(leg.distanceMetres()) + " m ("
                + leg.frame() + "), " + leg.estimatedSeconds() + " s" + leg.lane().map(lane -> " via " + lane)
                .orElse("") + ", " + leg.knowledge() + ", features=" + leg.features().size()
                + leg.estimatedEnergyJoules().stream().mapToObj(j -> ", energy " + Math.round(j) + " J")
                        .findFirst().orElse("");
    }

    private static ShipKey ship(String[] words, int index) {
        if (words.length <= index) {
            throw new IllegalArgumentException("a ship id is needed");
        }
        return new ShipKey(Long.parseLong(words[index]));
    }

    private static CelestialKey key(String[] words, int index) {
        if (words.length <= index) {
            throw new IllegalArgumentException("a destination key is needed");
        }
        String text = words[index];
        int colon = text.indexOf(':');
        return colon < 0 ? new CelestialKey("voidcraft", text) : new CelestialKey(text.substring(0, colon),
                text.substring(colon + 1));
    }

    private static List<RoutePreference> preferences(String[] words, int index) {
        if (words.length <= index) {
            return List.of(RoutePreference.values());
        }
        return List.of(RoutePreference.valueOf(words[index].toUpperCase(Locale.ROOT)));
    }

    /** Reads whichever registry space has booted; empty until then. */
    private static final class DelegatingSpace implements NavigationSpace {
        private volatile Supplier<Optional<NavigationSpace>> source = Optional::empty;

        @Override
        public Optional<WorldPoint> worldPositionOf(CelestialKey body, long tick) {
            return source.get().flatMap(space -> space.worldPositionOf(body, tick));
        }

        @Override
        public Optional<CelestialPoint> registryPositionOf(CelestialKey body, long tick) {
            return source.get().flatMap(space -> space.registryPositionOf(body, tick));
        }

        @Override
        public Optional<SystemDescriptor> system(CelestialKey system) {
            return source.get().flatMap(space -> space.system(system));
        }
    }

    /** @return a destination by key, for tests */
    Optional<Destination> destination(CelestialKey key) {
        return service.catalog().destination(key);
    }
}
