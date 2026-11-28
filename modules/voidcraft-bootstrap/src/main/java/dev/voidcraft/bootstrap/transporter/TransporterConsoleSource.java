package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.application.transporter.TransportProjectionAudience;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transporter.TransportDestinationShips;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportSiteCatalog;
import dev.voidcraft.domain.transporter.TransporterInstallations;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.transporter.LandingMarkerReason;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * The server's side of a Transporter Operations console (ADR-0152 Amendment 3). A console operates the installation
 * whose core is nearest to it within that core's binding radius (ties to the lower key), as a pad binds; one with no
 * core in reach shows {@link TransporterConsoleView#UNBOUND} and its keys do nothing.
 */
public final class TransporterConsoleSource implements TransporterConsoles.Source {

    private final ShipDirectory directory;
    private final TransportOperations operations;
    private volatile ProjectorTables tables;
    private final TransportPassengerPort passengers;
    private final Projection projection;
    private volatile dev.voidcraft.domain.transporter.PersonnelSensing sensing;
    private volatile Appearance appearance;

    /**
     * What the console needs to show a hostile target's exterior (ADR-0154 D3): her shells, how well the operator's
     * ship knows her, and whether one of the ship's fire-control seats holds a lock on her.
     *
     * @param shells the appearance shells, built on demand
     * @param deepest the tier a ship knows another at
     * @param fireLocked whether a fire-control seat of the first ship holds a lock on the second
     */
    public record Appearance(dev.voidcraft.domain.sensor.silhouette.AppearanceShellService shells,
            java.util.function.BiFunction<ShipKey, ShipKey, dev.voidcraft.model.sensor.ScanTier> deepest,
            java.util.function.BiPredicate<ShipKey, ShipKey> fireLocked) {

        public Appearance {
            Objects.requireNonNull(shells, "shells");
            Objects.requireNonNull(deepest, "deepest");
            Objects.requireNonNull(fireLocked, "fireLocked");
        }
    }

    /**
     * Gives the console a hostile target's appearance shell and attitude (ADR-0154 D3, decision D-04).
     *
     * @param given the shells, the tier and the fire-control lock
     */
    public void useAppearance(Appearance given) {
        this.appearance = Objects.requireNonNull(given, "given");
    }
    private volatile java.util.function.Supplier<dev.voidcraft.domain.transporter.CommunicatorRegistry> crew =
            () -> null;
    private volatile dev.voidcraft.domain.transporter.TransportRecallService recalls;
    private volatile dev.voidcraft.domain.transporter.TransportWindowRequests windowRequests;
    private volatile dev.voidcraft.domain.transporter.TransportWindowLedger windowLedger;
    private volatile dev.voidcraft.domain.transporter.CaptainAuthorizations authorizations;
    private volatile dev.voidcraft.domain.transporter.BrigFields brigs;
    private volatile java.util.function.Supplier<dev.voidcraft.model.transporter.TransporterRules> rules;
    private volatile java.util.function.BooleanSupplier matchLive = () -> false;

    /**
     * What the console's projection needs (ADR-0152 Amendment 6).
     *
     * @param state the ships' frames
     * @param engineIds each ship's client-facing id
     * @param aboard the ship a player is aboard
     * @param audience who is entitled to the operator's picture
     * @param sites where transports may land besides pads (Amendment 7)
     * @param names a player's name, for the CREW SIGNALS tab: crew of the console's own ship
     */
    public record Projection(ShipStatePort state, Function<ShipKey, Optional<Long>> engineIds,
            Function<UUID, Optional<ShipKey>> aboard, TransportProjectionAudience audience,
            TransportSiteCatalog sites, Function<UUID, Optional<String>> names) {

        /**
         * @param state the ships' frames
         * @param engineIds each ship's client-facing id
         * @param aboard the ship a player is aboard
         * @param audience who is entitled to the operator's picture
         * @param sites where transports may land besides pads
         */
        public Projection(ShipStatePort state, Function<ShipKey, Optional<Long>> engineIds,
                Function<UUID, Optional<ShipKey>> aboard, TransportProjectionAudience audience,
                TransportSiteCatalog sites) {
            this(state, engineIds, aboard, audience, sites, player -> Optional.empty());
        }

        public Projection {
            Objects.requireNonNull(names, "names");
            Objects.requireNonNull(sites, "sites");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(engineIds, "engineIds");
            Objects.requireNonNull(aboard, "aboard");
            Objects.requireNonNull(audience, "audience");
        }
    }

    /**
     * @param directory the live ships
     * @param operations the transport operations
     * @param passengers where the server holds each player
     * @param projection what the console's projection needs
     */
    public TransporterConsoleSource(ShipDirectory directory, TransportOperations operations,
            TransportPassengerPort passengers, Projection projection) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.passengers = Objects.requireNonNull(passengers, "passengers");
        this.projection = Objects.requireNonNull(projection, "projection");
    }

    /**
     * What each installation's console was last shown in its SHIPS, STATIONS and BEACONS rows, by core. A row key names
     * a row of the list the operator saw, so it is resolved here and not against a list rebuilt at the press, which
     * could have reordered or grown since (a contact closing, a beacon placed) and so chosen another ship or beamed up
     * someone else. What a row names is then checked again against what is offered now.
     */
    private final Map<ComponentKey, Shown> shown = new HashMap<>();

    private record Shown(List<ShipKey> ships, List<dev.voidcraft.model.celestial.CelestialKey> stations,
            List<UUID> beacons) {

        static final Shown NONE = new Shown(List.of(), List.of(), List.of());
    }

    private void remember(ComponentKey core, java.util.function.UnaryOperator<Shown> change) {
        shown.put(core, change.apply(shown.getOrDefault(core, Shown.NONE)));
        if (shown.size() > MAX_REMEMBERED) {
            // Cores no longer installed on an active ship (broken, or her ship gone) are forgotten.
            java.util.Set<ComponentKey> installed = new java.util.HashSet<>();
            for (ShipHandle other : directory.activeShips()) {
                operations.installations().installationsOf(other.ship())
                        .forEach(view -> installed.add(view.installation().core().key()));
            }
            shown.keySet().retainAll(installed);
        }
    }

    private static final int MAX_REMEMBERED = 64;

    /** What the core's console was last shown, when it has been shown anything. */
    private Optional<Shown> shownTo(ComponentKey core) {
        return Optional.ofNullable(shown.get(core));
    }

    /** Every contact a ship's crew's sensors hold (Amendment 24); nothing until the composition root gives it. */
    private Function<ShipKey, List<TransportDestinationShips.Sensed>> picture = ship -> List.of();

    /**
     * Gives the console what its ship's crew's sensors hold, which is all it offers as destination ships (ADR-0152
     * Amendment 24): the transporter sees what Tactical sees.
     *
     * @param held each ship's crew picture
     */
    public void usePicture(Function<ShipKey, List<TransportDestinationShips.Sensed>> held) {
        this.picture = Objects.requireNonNull(held, "held");
    }

    /**
     * Gives the console its personnel sensing and its CREW SIGNALS (ADR-0155, plan section 9.4).
     *
     * @param sensing the scans, tracks and pattern locks
     * @param crew the communicator pairings, null until read
     * @param recalls the recall service, for whether an emergency holds; null when there is none
     */
    public void useSensing(dev.voidcraft.domain.transporter.PersonnelSensing sensing,
            java.util.function.Supplier<dev.voidcraft.domain.transporter.CommunicatorRegistry> crew,
            dev.voidcraft.domain.transporter.TransportRecallService recalls) {
        this.sensing = Objects.requireNonNull(sensing, "sensing");
        this.crew = Objects.requireNonNull(crew, "crew");
        this.recalls = recalls;
    }

    /**
     * Gives the console involuntary transport's state for its panel (ADR-0156 D5).
     *
     * @param authorizations the Captain's authorizations
     * @param brigs the brig receivers' cages
     * @param rules the server's rules
     * @param matchLive whether a match is LIVE now
     */
    public void useInvoluntary(dev.voidcraft.domain.transporter.CaptainAuthorizations authorizations,
            dev.voidcraft.domain.transporter.BrigFields brigs,
            java.util.function.Supplier<dev.voidcraft.model.transporter.TransporterRules> rules,
            java.util.function.BooleanSupplier matchLive) {
        this.authorizations = Objects.requireNonNull(authorizations, "authorizations");
        this.brigs = Objects.requireNonNull(brigs, "brigs");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.matchLive = Objects.requireNonNull(matchLive, "matchLive");
    }

    @Override
    public Optional<TransporterProjectionView> projection(ShipKey ship, BlockCell console,
            TransporterCameraReport camera, long tick) {
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        Optional<Long> own = projection.engineIds().apply(ship);
        if (bound.isEmpty() || own.isEmpty()) {
            return Optional.empty();
        }
        TransportOperations.OperationView operation = operations.viewOf(ship,
                bound.orElseThrow().installation().core().key(), tick).orElseThrow();
        Optional<Long> target = operation.destinationShip()
                .filter(other -> !other.equals(ship) && !operations.hostile(ship, other))
                .flatMap(projection.engineIds());
        // Plan section 5.7: a served projector table draws it in the console's place; unserved, the console does.
        Optional<TransporterProjectionView.Table> table = Optional.ofNullable(tables)
                .flatMap(held -> held.tableOf(ship, console))
                .filter(record -> operations.installations().projectorServed(ship, record.key()))
                .map(record -> new TransporterProjectionView.Table(record.placement().cell().x(),
                        record.placement().cell().y(), record.placement().cell().z(),
                        record.grade().atLeast(dev.voidcraft.model.component.ComponentGrade.CAPITAL)));
        // Plan section 5.6: a refusal or cancel nothing has followed lights the aperture ring red.
        boolean fault = operation.lastFault().isPresent() && operation.operation().isEmpty();
        return Optional.of(new TransporterProjectionView(own.orElseThrow(), console.x(), console.y(), console.z(),
                target.orElse(own.orElseThrow()), target.isPresent(), camera, operation.stage(), table, fault));
    }

    /**
     * Gives the consoles their projector tables (plan section 5.7).
     *
     * @param bound which table draws which console's hologram
     */
    public void useTables(ProjectorTables bound) {
        this.tables = Objects.requireNonNull(bound, "bound");
    }

    @Override
    public Optional<TransporterConsoles.Installation> installation(ShipKey ship) {
        List<TransporterSystem.InstallationView> views = new ArrayList<>(operations.installations()
                .installationsOf(ship));
        views.sort(Comparator.comparingLong(view -> view.installation().core().key().value()));
        if (views.isEmpty()) {
            return Optional.empty();
        }
        TransporterInstallations.Installation first = views.get(0).installation();
        return Optional.of(new TransporterConsoles.Installation(first.core().key().value(), sortedPads(first).stream()
                .filter(TransporterInstallations::inService).map(pad -> pad.key().value()).toList()));
    }

    /** The server tick, for the ship computer's reads (Amendment 25); 0 until the composition root gives it. */
    private java.util.function.LongSupplier clock = () -> 0L;

    /** @param now the server tick now */
    public void useClock(java.util.function.LongSupplier now) {
        this.clock = Objects.requireNonNull(now, "now");
    }

    /** The first installation's core cell: a console there is bound to it, which is what the computer works through. */
    private Optional<BlockCell> anchor(ShipKey ship) {
        return operations.installations().installationsOf(ship).stream()
                .min(Comparator.comparingLong(view -> view.installation().core().key().value()))
                .map(view -> view.installation().core().placement().cell());
    }

    @Override
    public Optional<TransporterConsoleView> computerView(ShipKey ship) {
        return anchor(ship).map(cell -> view(ship, cell, clock.getAsLong()));
    }

    @Override
    public Optional<TransporterConsoles.Press> computerPress(ShipKey ship, int button) {
        return anchor(ship).flatMap(cell -> press(ship, cell, button));
    }

    @Override
    public Optional<TransporterConsoles.ConsolePlace> consoleWorld(ShipKey ship, BlockCell console) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = projection.state().frameOf(handle.orElseThrow());
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame live = frame.orElseThrow();
        return Optional.of(new TransporterConsoles.ConsolePlace(live.dimension(),
                live.toWorld(new ModelPoint(console.x() + 0.5, console.y() + 0.5, console.z() + 0.5))));
    }

    @Override
    public TransporterProjectionView forObserver(ShipKey ship, UUID observer, UUID operator,
            TransporterProjectionView full) {
        TransportProjectionAudience.Role role = projection.audience().roleOf(observer, Optional.of(operator), ship,
                projection.aboard().apply(observer));
        return TransportProjectionAudience.viewFor(role, full, full.consoleShip());
    }

    @Override
    public TransporterConsoleView view(ShipKey ship, BlockCell console, long tick) {
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (bound.isEmpty() || !handle.isAvailable()) {
            return TransporterConsoleView.UNBOUND;
        }
        TransporterSystem.InstallationView installation = bound.orElseThrow();
        TransporterInstallations.Installation parts = installation.installation();
        ComponentKey core = parts.core().key();
        TransportOperations.OperationView operation = operations.viewOf(ship, core, tick).orElseThrow();
        List<ComponentRecord> pads = sortedPads(parts);
        List<TransporterConsoleView.Pad> listed = new ArrayList<>();
        int source = -1;
        int destination = -1;
        for (ComponentRecord pad : pads.subList(0, Math.min(pads.size(), TransporterConsoleView.MAX_PADS))) {
            BlockCell cell = pad.placement().cell();
            listed.add(new TransporterConsoleView.Pad(pad.key().value(), cell.x(), cell.y(), cell.z(),
                    TransporterInstallations.inService(pad),
                    passengers.standingOn(handle.orElseThrow(), cell).size(),
                    parts.emitterOver().containsKey(pad.key())));
            if (operation.sourcePad().filter(pad.key()::equals).isPresent()) {
                source = listed.size() - 1;
            }
            if (operation.destinationPad().filter(pad.key()::equals).isPresent()) {
                destination = listed.size() - 1;
            }
        }
        long target = operation.destinationShip().map(ShipKey::value).orElse(0L);
        int targetPad = -1;
        int targetPads = 0;
        if (target != 0 && !operations.hostile(ship, new ShipKey(target))) {
            // A hostile ship's pads are her interior: neither their number nor which is chosen is shown.
            List<ComponentRecord> remote = operations.installations().padsOf(new ShipKey(target));
            targetPads = remote.size();
            for (int i = 0; i < remote.size(); i++) {
                if (operation.destinationPad().filter(remote.get(i).key()::equals).isPresent()) {
                    targetPad = i;
                }
            }
            destination = -1;
        }
        int capacitor = operation.requiredEnergy() <= 0 ? 0
                : (int) Math.min(1000L, 1000L * operation.capacitor() / operation.requiredEnergy());
        int heat = (int) Math.min(1000L, 1000L * installation.heat() / parts.tuning().heatCapacity());
        Markers markers = markers(handle.orElseThrow(), core, operation, tick);
        return new TransporterConsoleView(true, core.value(), parts.core().grade(),
                installation.state() == TransporterSystem.InstallationState.IDLE, operation.standby(),
                operation.stage(), operation.sequenceTick(), capacitor, heat, installation.alarm(),
                (int) Math.min(Integer.MAX_VALUE, operation.cooldownTicks()),
                (int) Math.min(Integer.MAX_VALUE, operation.selfCountdownTicks()),
                (int) Math.round(1000 * operation.lockQuality()), source, destination, listed, operation.lastFault(),
                operation.transports(), target, targetPad, targetPads,
                (int) Math.min(Integer.MAX_VALUE, Math.round(operation.distance())), hologramShip(ship, operation),
                markers.rooms(), markers.markers(), markers.selected(), scanOf(ship, core, tick),
                tracksOf(ship, core, tick), crewOf(handle.orElseThrow(), parts, tick),
                involuntaryOf(handle.orElseThrow(), parts, tick), inhibitorsOf(ship),
                operations.vacuumAcknowledged(ship, core), pathOf(handle.orElseThrow(), core, operation, tick),
                attitudeOf(ship, operation), new TransporterConsoleView.Deployment(operation.deployment(),
                        operations.deploymentOffer(handle.orElseThrow(), core, operation.sourcePad()
                                .or(() -> pads.stream().filter(TransporterInstallations::inService)
                                        .map(ComponentRecord::key).findFirst()))),
                stationsOf(handle.orElseThrow(), core, operation), beaconsOf(handle.orElseThrow(), core, operation),
                shipsOf(handle.orElseThrow(), installation, operation));
    }

    /** The SHIPS tab (Amendment 24): what the crew's sensors hold, by bearing and distance, never by key. */
    private List<TransporterConsoleView.ShipRow> shipsOf(ShipHandle handle, TransporterSystem.InstallationView
            installation, TransportOperations.OperationView operation) {
        ShipResult<ShipFrame> frame = operations.ports().state().frameOf(handle);
        boolean elsewhere = operation.station().isPresent() || operation.beacon().isPresent()
                || operation.deployment();
        ShipKey chosen = operation.destinationShip().orElse(handle.ship());
        List<TransporterConsoleView.ShipRow> rows = new ArrayList<>();
        List<TransportDestinationShips.Candidate> candidates = destinations(handle.ship(), installation);
        List<ShipKey> keys = candidates.stream().map(TransportDestinationShips.Candidate::ship).toList();
        remember(installation.installation().core().key(), was -> new Shown(keys, was.stations(), was.beacons()));
        for (TransportDestinationShips.Candidate candidate : candidates) {
            int bearing = -1;
            int span = 0;
            int metres = -1;
            if (candidate.estimate().isPresent() && frame.isAvailable()) {
                dev.voidcraft.model.space.WorldPoint from = frame.orElseThrow().worldAnchor();
                dev.voidcraft.model.space.WorldPoint at = candidate.estimate().orElseThrow();
                // Clockwise from north: north is -Z in the world, east is +X.
                double degrees = Math.toDegrees(Math.atan2(at.x() - from.x(), -(at.z() - from.z())));
                bearing = (int) Math.floorMod(Math.round(degrees), 360L);
                metres = (int) Math.min(Integer.MAX_VALUE, Math.round(at.distanceTo(from)));
            } else if (candidate.bearing().isPresent()) {
                // Only a sector is disclosed (the contact's tier): its middle and its width, as Tactical draws it.
                dev.voidcraft.model.sensor.DisclosedValue.Bucket sector = candidate.bearing().orElseThrow();
                span = (int) Math.round(360.0 / sector.bucketCount());
                bearing = (int) Math.floorMod(Math.round((sector.index() + 0.5) * 360.0 / sector.bucketCount()),
                        360L);
            }
            int band = candidate.range().map(dev.voidcraft.model.sensor.DisclosedValue.Bucket::index).orElse(-1);
            int bands = candidate.range().map(dev.voidcraft.model.sensor.DisclosedValue.Bucket::bucketCount)
                    .orElse(0);
            TransporterConsoleView.Relation relation = candidate.own() ? TransporterConsoleView.Relation.OWN
                    : candidate.hostile() ? TransporterConsoleView.Relation.HOSTILE
                            : TransporterConsoleView.Relation.FRIENDLY;
            rows.add(new TransporterConsoleView.ShipRow(bearing, span, metres, band, bands, relation,
                    !elsewhere && chosen.equals(candidate.ship()), candidate.unavailable()));
        }
        return rows;
    }

    /** The BEACONS tab (ADR-0152 Amendment 23): the beacons offered within reach, nearest first. */
    private List<TransporterConsoleView.BeaconRow> beaconsOf(ShipHandle handle, ComponentKey core,
            TransportOperations.OperationView operation) {
        List<TransporterConsoleView.BeaconRow> rows = new ArrayList<>();
        List<TransportOperations.BeaconInReach> inReach = operations.beaconsInReach(handle, core);
        List<UUID> ids = inReach.stream().map(found -> found.beacon().id()).toList();
        remember(core, was -> new Shown(was.ships(), was.stations(), ids));
        for (TransportOperations.BeaconInReach found : inReach) {
            dev.voidcraft.domain.transporter.TransportBeacons.Beacon beacon = found.beacon();
            // Never a ship's key on the wire (Amendments 24 and 25): another ship's beacon is named only as one.
            String label = beacon.ship().map(ship -> ship.equals(handle.ship()) ? "THIS SHIP" : "ANOTHER SHIP")
                    .orElse("WORLD");
            int occupied = 0;
            if (beacon.ship().filter(handle.ship()::equals).isPresent()) {
                occupied = passengers.standingOn(handle, beacon.cell()).size();
            }
            rows.add(new TransporterConsoleView.BeaconRow(label,
                    (int) Math.min(Integer.MAX_VALUE, Math.round(found.distance())), beacon.state(),
                    dev.voidcraft.model.transporter.BeaconRatings.permille(beacon.milli()),
                    operation.beacon().filter(beacon.id()::equals).isPresent(), occupied));
        }
        return rows;
    }

    /** BEACONS: beam to beacon row {@code n}, or beam up whoever stands on it. */
    private Optional<TransporterConsoles.Press> beaconKey(ShipHandle handle, TransporterInstallations.Installation
            parts, TransportOperations.OperationView operation, int button) {
        long core = parts.core().key().value();
        Optional<ComponentKey> source = operation.sourcePad().or(() -> sortedPads(parts).stream()
                .filter(TransporterInstallations::inService).map(ComponentRecord::key).findFirst());
        boolean extract = button >= TransporterConsoles.BUTTON_BEACON_EXTRACT_BASE;
        int index = button - (extract ? TransporterConsoles.BUTTON_BEACON_EXTRACT_BASE
                : TransporterConsoles.BUTTON_BEACON_BASE);
        List<TransportOperations.BeaconInReach> reach = operations.beaconsInReach(handle, parts.core().key());
        List<UUID> rows = shownTo(parts.core().key()).map(Shown::beacons)
                .orElseGet(() -> reach.stream().map(found -> found.beacon().id()).toList());
        if (source.isEmpty() || index < 0 || index >= rows.size()) {
            return Optional.empty();
        }
        // The beacon of the row the operator saw, and only while it is still in reach.
        UUID id = rows.get(index);
        if (reach.stream().noneMatch(found -> found.beacon().id().equals(id))) {
            return Optional.empty();
        }
        return Optional.of(new TransporterConsoles.Press(extract ? StationCommandKinds.TRANSPORTER_EXTRACT_BEACON
                : StationCommandKinds.TRANSPORTER_SELECT_BEACON, new CommandPayload.TransporterBeaconPayload(core,
                        source.orElseThrow().value(), id.getMostSignificantBits(), id.getLeastSignificantBits())));
    }

    /**
     * The STATIONS tab (ADR-0152 Amendment 22): every station and derelict within the installation's reach, and the
     * chosen one's landing sites once it is built and catalogued, each with how it is offered.
     */
    private TransporterConsoleView.Stations stationsOf(ShipHandle handle, ComponentKey core,
            TransportOperations.OperationView operation) {
        List<dev.voidcraft.domain.transporter.TransportStations.Station> reach = operations.stationsInReach(handle,
                core);
        ShipResult<ShipFrame> frame = projection.state().frameOf(handle);
        List<dev.voidcraft.model.celestial.CelestialKey> keys = reach.isEmpty() || !frame.isAvailable() ? List.of()
                : reach.subList(0, Math.min(reach.size(), TransporterConsoleView.MAX_STATIONS)).stream()
                        .map(dev.voidcraft.domain.transporter.TransportStations.Station::key).toList();
        remember(core, was -> new Shown(was.ships(), keys, was.beacons()));
        if (keys.isEmpty()) {
            return TransporterConsoleView.Stations.NONE;
        }
        List<TransporterConsoleView.StationRow> rows = new ArrayList<>();
        Optional<dev.voidcraft.domain.transporter.TransportStations.Station> chosen = Optional.empty();
        for (dev.voidcraft.domain.transporter.TransportStations.Station station : reach.subList(0,
                Math.min(reach.size(), TransporterConsoleView.MAX_STATIONS))) {
            boolean picked = operation.station().filter(station.key()::equals).isPresent();
            if (picked) {
                chosen = Optional.of(station);
            }
            String name = station.name().length() > TransporterConsoleView.MAX_ROOM_CHARS
                    ? station.name().substring(0, TransporterConsoleView.MAX_ROOM_CHARS) : station.name();
            rows.add(new TransporterConsoleView.StationRow(name,
                    (int) Math.min(Integer.MAX_VALUE, Math.round(frame.orElseThrow().worldAnchor()
                            .distanceTo(station.centre()))), operations.stationReady(station), picked));
        }
        List<TransporterConsoleView.StationSite> sites = new ArrayList<>();
        if (chosen.isPresent() && operations.stationReady(chosen.orElseThrow())) {
            dev.voidcraft.domain.transporter.TransportStations.Station station = chosen.orElseThrow();
            for (dev.voidcraft.domain.transporter.StationSiteCatalog.Site site : operations.stationSites()
                    .catalogOf(station.key()).map(dev.voidcraft.domain.transporter.StationSiteCatalog.Catalog::sites)
                    .orElse(List.of())) {
                if (sites.size() >= TransporterConsoleView.MAX_STATION_SITES) {
                    break;
                }
                TransportOperations.SiteVerdict verdict = operations.evaluateStationSite(handle, core, station,
                        site.floor());
                sites.add(new TransporterConsoleView.StationSite(site.id(),
                        (int) Math.round(site.floor().x() + 0.5 - station.centre().x()),
                        (int) Math.round(site.floor().y() + 1.0 - station.centre().y()),
                        (int) Math.round(site.floor().z() + 0.5 - station.centre().z()), verdict.colour(),
                        LandingMarkerReason.bits(verdict.reasons())));
            }
        }
        return new TransporterConsoleView.Stations(rows, sites, operation.stationSite());
    }

    /** STATIONS: choose station row {@code n}, or the chosen station's site {@code n}. */
    private Optional<TransporterConsoles.Press> stationKey(ShipHandle handle, TransporterInstallations.Installation
            parts, TransportOperations.OperationView operation, int button) {
        long core = parts.core().key().value();
        Optional<ComponentKey> source = operation.sourcePad().or(() -> sortedPads(parts).stream()
                .filter(TransporterInstallations::inService).map(ComponentRecord::key).findFirst());
        if (source.isEmpty()) {
            return Optional.empty();
        }
        List<dev.voidcraft.domain.transporter.TransportStations.Station> reach = operations.stationsInReach(handle,
                parts.core().key());
        if (button >= TransporterConsoles.BUTTON_STATION_BASE && button <= TransporterConsoles.BUTTON_STATION_LAST) {
            int index = button - TransporterConsoles.BUTTON_STATION_BASE;
            List<dev.voidcraft.model.celestial.CelestialKey> rows = shownTo(parts.core().key()).map(Shown::stations)
                    .orElseGet(() -> reach.stream().map(dev.voidcraft.domain.transporter.TransportStations.Station::key)
                            .toList());
            if (index >= rows.size()) {
                return Optional.empty();
            }
            // The station of the row the operator saw, and only while it is still in reach.
            dev.voidcraft.model.celestial.CelestialKey key = rows.get(index);
            if (reach.stream().noneMatch(station -> station.key().equals(key))) {
                return Optional.empty();
            }
            return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_STATION,
                    new CommandPayload.TransporterStationPayload(core, source.orElseThrow().value(), key.namespace(),
                            key.path(), -1)));
        }
        int index = button - TransporterConsoles.BUTTON_STATION_SITE_BASE;
        if (operation.station().isEmpty()) {
            return Optional.empty();
        }
        dev.voidcraft.model.celestial.CelestialKey key = operation.station().orElseThrow();
        List<dev.voidcraft.domain.transporter.StationSiteCatalog.Site> sites = operations.stationSites()
                .catalogOf(key).map(dev.voidcraft.domain.transporter.StationSiteCatalog.Catalog::sites)
                .orElse(List.of());
        if (index < 0 || index >= sites.size()) {
            return Optional.empty();
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_STATION,
                new CommandPayload.TransporterStationPayload(core, source.orElseThrow().value(), key.namespace(),
                        key.path(), sites.get(index).id())));
    }

    /** The hostile ship the shell and attitude are of: the chosen destination, else the scanned ship. */
    private Optional<ShipKey> hostileTarget(ShipKey ship, ComponentKey core,
            TransportOperations.OperationView operation) {
        Optional<ShipKey> chosen = operation.destinationShip().filter(other -> !other.equals(ship));
        if (chosen.isEmpty()) {
            dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
            chosen = held == null ? Optional.empty() : held.scanOf(ship, core).map(
                    dev.voidcraft.domain.transporter.PersonnelSensing.ScanView::target);
        }
        return chosen.filter(other -> operations.hostile(ship, other));
    }

    /**
     * Decision D-04: a hostile target's attitude, only at DEEP while this installation's lock on her or a fire-control
     * lock of the ship's is held.
     */
    private Optional<TransporterConsoleView.Attitude> attitudeOf(ShipKey ship,
            TransportOperations.OperationView operation) {
        Appearance given = appearance;
        Optional<ShipKey> target = operation.destinationShip().filter(other -> !other.equals(ship)
                && operations.hostile(ship, other));
        if (given == null || target.isEmpty() || !dev.voidcraft.domain.transporter.ContactAppearance.attitudeDisclosed(
                given.deepest().apply(ship, target.get()), operation.stage(),
                given.fireLocked().test(ship, target.get()))) {
            return Optional.empty();
        }
        ShipResult<ShipHandle> handle = directory.resolve(target.get());
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = projection.state().frameOf(handle.orElseThrow());
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        dev.voidcraft.model.space.Rotation rotation = frame.orElseThrow().rotation();
        return Optional.of(new TransporterConsoleView.Attitude((float) rotation.x(), (float) rotation.y(),
                (float) rotation.z(), (float) rotation.w()));
    }

    @Override
    public Optional<dev.voidcraft.model.transporter.HullAppearanceShell> appearance(ShipKey ship, BlockCell console,
            long tick) {
        Appearance given = appearance;
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        if (given == null || bound.isEmpty()) {
            return Optional.empty();
        }
        ComponentKey core = bound.orElseThrow().installation().core().key();
        Optional<ShipKey> target = hostileTarget(ship, core, operations.viewOf(ship, core, tick).orElseThrow());
        if (target.isEmpty()) {
            return Optional.empty();
        }
        dev.voidcraft.model.sensor.ScanTier tier = given.deepest().apply(ship, target.get());
        if (!tier.atLeast(dev.voidcraft.model.sensor.ScanTier.BETTER)) {
            return Optional.empty();
        }
        given.shells().demand(target.get(), new dev.voidcraft.model.time.TickStamp(tick));
        return dev.voidcraft.domain.transporter.ContactAppearance.shellFor(tier, given.shells().shells(target.get()));
    }

    /**
     * Plan section 6.5: the faces the chosen beam crosses and whether each is open, as the server's path rule decides.
     * What it tells of a hostile destination's entry face is what energizing would tell the operator anyway.
     */
    private TransporterConsoleView.ShieldPath pathOf(ShipHandle ship, ComponentKey core,
            TransportOperations.OperationView operation, long tick) {
        dev.voidcraft.domain.transporter.ShieldPathEvaluator.Verdict verdict = operations.pathOf(ship, core, tick);
        // The hologram draws the destination only when she is friendly (hologramShip): then the line is on her.
        boolean onTarget = operation.destinationShip()
                .filter(other -> !other.equals(ship.ship()) && !operations.hostile(ship.ship(), other)).isPresent();
        return new TransporterConsoleView.ShieldPath(
                verdict.exit().map(face -> face.region().ordinal()).orElse(-1),
                verdict.exit().map(dev.voidcraft.domain.transporter.ShieldPathEvaluator.Face::open).orElse(true),
                verdict.entry().map(face -> face.region().ordinal()).orElse(-1),
                verdict.entry().map(dev.voidcraft.domain.transporter.ShieldPathEvaluator.Face::open).orElse(true),
                onTarget);
    }

    /** The ship's transport inhibitors (plan section 5.8): their class, mode, whether each works and its rooms. */
    private List<TransporterConsoleView.InhibitorRow> inhibitorsOf(ShipKey ship) {
        dev.voidcraft.domain.transporter.InhibitorFields fields = operations.installations().inhibitors();
        List<TransporterConsoleView.InhibitorRow> rows = new ArrayList<>();
        for (ComponentRecord inhibitor : operations.installations().inhibitorsOf(ship)) {
            if (rows.size() == TransporterConsoleView.MAX_INHIBITORS) {
                break;
            }
            rows.add(new TransporterConsoleView.InhibitorRow(inhibitor.key().value(), inhibitor.grade(),
                    dev.voidcraft.domain.transporter.InhibitorFields.modeOf(inhibitor),
                    fields.working(ship, inhibitor), fields.roomsOf(ship, inhibitor.key()).size()));
        }
        return rows;
    }

    /**
     * Wires the transport windows and their requests, for the bridge seats' status (plan section 12.3).
     *
     * @param requests the window requests and policies
     * @param ledger the open windows
     */
    public void useWindows(dev.voidcraft.domain.transporter.TransportWindowRequests requests,
            dev.voidcraft.domain.transporter.TransportWindowLedger ledger) {
        this.windowRequests = Objects.requireNonNull(requests, "requests");
        this.windowLedger = Objects.requireNonNull(ledger, "ledger");
    }

    @Override
    public dev.voidcraft.model.transporter.TransporterShipStatus shipStatus(ShipKey ship, long tick) {
        List<dev.voidcraft.model.transporter.TransporterShipStatus.Window> windows = new ArrayList<>();
        List<dev.voidcraft.model.transporter.TransporterShipStatus.Request> requests = new ArrayList<>();
        boolean auto = false;
        dev.voidcraft.domain.transporter.TransportWindowRequests asked = windowRequests;
        dev.voidcraft.domain.transporter.TransportWindowLedger ledger = windowLedger;
        if (asked != null && ledger != null) {
            for (dev.voidcraft.domain.transporter.TransportWindowLedger.Window window : ledger.windowsOf(ship)) {
                windows.add(new dev.voidcraft.model.transporter.TransporterShipStatus.Window(window.region(),
                        (int) Math.max(0, Math.min(Integer.MAX_VALUE, window.closesTick() - tick)),
                        window.boundTo().isPresent()));
            }
            for (dev.voidcraft.domain.transporter.TransportWindowRequests.Request request : asked.pendingFor(ship)) {
                if (requests.size() == dev.voidcraft.model.transporter.TransporterShipStatus.MAX_REQUESTS) {
                    break;
                }
                requests.add(new dev.voidcraft.model.transporter.TransporterShipStatus.Request(request.id(),
                        request.region(), request.requester().equals(ship),
                        (int) Math.max(0, Math.min(Integer.MAX_VALUE, request.expires() - tick))));
            }
            auto = asked.autoApproves(ship);
        }
        List<dev.voidcraft.model.transporter.TransporterShipStatus.Load> loads = new ArrayList<>();
        for (TransporterSystem.InstallationView view : operations.installations().installationsOf(ship)) {
            if (loads.size() == dev.voidcraft.model.transporter.TransporterShipStatus.MAX_LOADS) {
                break;
            }
            boolean standby = operations.viewOf(ship, view.installation().core().key(), tick)
                    .map(TransportOperations.OperationView::standby).orElse(false);
            var state = standby ? dev.voidcraft.model.transporter.TransporterShipStatus.LoadState.STANDBY
                    : view.state() == TransporterSystem.InstallationState.IDLE && !view.tripped()
                            ? dev.voidcraft.model.transporter.TransporterShipStatus.LoadState.ONLINE
                            : dev.voidcraft.model.transporter.TransporterShipStatus.LoadState.OFFLINE;
            loads.add(new dev.voidcraft.model.transporter.TransporterShipStatus.Load(
                    view.installation().core().grade(), state, view.coreDemand(), (int) Math.round(view.coreServed()),
                    (int) Math.min(1000L, 1000L * view.heat() / view.installation().tuning().heatCapacity()),
                    view.alarm(), view.tripped()));
        }
        return new dev.voidcraft.model.transporter.TransporterShipStatus(windows, requests, auto, loads);
    }

    @Override
    public Optional<TransporterConsoles.Press> inhibitor(ShipKey ship, int row,
            dev.voidcraft.model.station.StationCommandKind kind) {
        List<ComponentRecord> inhibitors = operations.installations().inhibitorsOf(ship);
        if (row < 0 || row >= Math.min(inhibitors.size(), TransporterConsoleView.MAX_INHIBITORS)) {
            return Optional.empty();
        }
        ComponentRecord inhibitor = inhibitors.get(row);
        dev.voidcraft.model.transporter.InhibitorMode next =
                nextMode(dev.voidcraft.domain.transporter.InhibitorFields.modeOf(inhibitor));
        return Optional.of(new TransporterConsoles.Press(kind, new CommandPayload.TransporterInhibitorPayload(
                inhibitor.key().value(), next)));
    }

    /**
     * @param mode an inhibitor's mode
     * @return the mode its key steps to: OFF, HOSTILE ONLY, LOCKDOWN and round again
     */
    public static dev.voidcraft.model.transporter.InhibitorMode nextMode(
            dev.voidcraft.model.transporter.InhibitorMode mode) {
        dev.voidcraft.model.transporter.InhibitorMode[] modes = dev.voidcraft.model.transporter.InhibitorMode.values();
        return modes[(mode.ordinal() + 1) % modes.length];
    }

    /** The involuntary panel (ADR-0156 D5): whether the rules allow it now, the authorization, the brig, immunity. */
    private TransporterConsoleView.Involuntary involuntaryOf(ShipHandle ship,
            TransporterInstallations.Installation parts, long tick) {
        dev.voidcraft.domain.transporter.CaptainAuthorizations grants = authorizations;
        dev.voidcraft.domain.transporter.BrigFields cages = brigs;
        java.util.function.Supplier<dev.voidcraft.model.transporter.TransporterRules> read = rules;
        if (grants == null || cages == null || read == null) {
            return TransporterConsoleView.Involuntary.NONE;
        }
        boolean allowed = read.get().involuntaryNow(matchLive.getAsBoolean());
        int inService = (int) parts.brigs().stream().filter(TransporterInstallations::inService).count();
        int free = 0;
        for (ComponentRecord brig : parts.brigs()) {
            if (cages.stillFree(ship, brig)) {
                free++;
            }
        }
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        long immune = held == null ? 0 : held.patternOf(ship.ship(), parts.core().key())
                .map(person -> operations.immunity(person, tick)).orElse(0L);
        return new TransporterConsoleView.Involuntary(allowed,
                (int) Math.min(Integer.MAX_VALUE, grants.remaining(ship.ship(), tick)), inService,
                Math.min(free, inService), (int) Math.min(Integer.MAX_VALUE, cages.longestHold(ship.ship(), tick)),
                (int) Math.min(Integer.MAX_VALUE, immune));
    }

    /** The installation's scan, as the console shows it (ADR-0155). */
    private TransporterConsoleView.Scan scanOf(ShipKey ship, ComponentKey core, long tick) {
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        if (held == null) {
            return TransporterConsoleView.Scan.NONE;
        }
        return held.scanOf(ship, core).map(scan -> new TransporterConsoleView.Scan(scan.target().value(),
                (int) Math.max(0, Math.min(Integer.MAX_VALUE, tick - scan.since())), scan.tracking(), scan.jammed(),
                scan.shielded())).orElse(TransporterConsoleView.Scan.NONE);
    }

    /**
     * The life signs the installation's scan tracks: a quantized cell of a disclosed room each, the centre of its
     * 2-block grid square, and a name only where the rules allow one (ADR-0155 D2 and D5).
     */
    private List<TransporterConsoleView.Track> tracksOf(ShipKey ship, ComponentKey core, long tick) {
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        if (held == null) {
            return List.of();
        }
        Optional<java.util.UUID> pattern = held.patternOf(ship, core);
        long patternHeld = held.patternHeldTicks(ship, core, tick);
        int quality = (int) Math.round(1000 * held.patternQuality(ship, core, tick));
        List<TransporterConsoleView.Track> rows = new ArrayList<>();
        for (dev.voidcraft.domain.transporter.PersonnelSensing.Track track : held.tracksOf(ship, core)) {
            if (rows.size() >= TransporterConsoleView.MAX_TRACKS) {
                break;
            }
            boolean locked = pattern.filter(track.person()::equals).isPresent();
            String name = track.name().map(found -> found.length() > TransporterConsoleView.MAX_NAME_CHARS
                    ? found.substring(0, TransporterConsoleView.MAX_NAME_CHARS) : found).orElse("");
            int grid = dev.voidcraft.domain.transporter.PersonnelSensing.GRID;
            rows.add(new TransporterConsoleView.Track(track.label(), name, track.cell().x() + grid / 2.0f,
                    track.cell().y(), track.cell().z() + grid / 2.0f,
                    (int) Math.max(0, Math.min(Short.MAX_VALUE, tick - track.measuredTick())), track.lost(),
                    track.scrambler(), locked ? Math.max(0, Math.min(1000, quality)) : -1,
                    locked && patternHeld >= dev.voidcraft.domain.transporter.PersonnelSensing.PATTERN_HOLD_TICKS));
        }
        return rows;
    }

    /** The ship's paired crew, the CREW SIGNALS tab (plan section 9.4): who, how far, and what would refuse them. */
    private List<TransporterConsoleView.CrewSignal> crewOf(ShipHandle ship,
            TransporterInstallations.Installation installation, long tick) {
        dev.voidcraft.domain.transporter.CommunicatorRegistry registry = crew.get();
        if (registry == null) {
            return List.of();
        }
        List<TransporterConsoleView.CrewSignal> rows = new ArrayList<>();
        for (dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing pairing : registry.crewOf(ship.ship())) {
            if (rows.size() >= TransporterConsoleView.MAX_CREW || !pairing.active()) {
                continue;
            }
            rows.add(signalOf(ship, installation, pairing, tick));
        }
        return rows;
    }

    /**
     * What a communicator's overlay shows its holder (plan section 9.4): range to the home ship, her free pads on her
     * first installation, why a recall would be refused now, the consents and whether a recall is under way.
     *
     * @param communicator the communicator's id
     * @param charges recalls left in its cell
     * @param tick the server tick now
     * @return the status, empty when it is not an active pairing
     */
    public Optional<dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.Status> communicatorStatus(
            long communicator, int charges, long tick) {
        dev.voidcraft.domain.transporter.CommunicatorRegistry registry = crew.get();
        if (registry == null) {
            return Optional.empty();
        }
        Optional<dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing> found = registry.find(communicator)
                .filter(dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing::active);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        var pairing = found.get();
        ShipResult<ShipHandle> home = directory.resolve(pairing.home());
        List<TransporterSystem.InstallationView> installations = home.isAvailable()
                ? operations.installations().installationsOf(pairing.home()) : List.of();
        if (!home.isAvailable() || installations.isEmpty()) {
            return Optional.of(new dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.Status(
                    pairing.home().value(), -1, 0, Optional.of(pairing.orphaned()
                            ? dev.voidcraft.model.transporter.TransportFaultCode.TARGET_DESTROYED
                            : dev.voidcraft.model.transporter.TransportFaultCode.CORE_OFFLINE),
                    pairing.standingConsent(), pairing.emergencyConsent(), charges, false));
        }
        TransporterInstallations.Installation installation = installations.get(0).installation();
        TransporterConsoleView.CrewSignal row = signalOf(home.orElseThrow(), installation, pairing, tick);
        int free = 0;
        for (ComponentRecord pad : installation.padsInService()) {
            if (passengers.standingOn(home.orElseThrow(), pad.placement().cell()).isEmpty()) {
                free++;
            }
        }
        Optional<dev.voidcraft.model.transporter.TransportFaultCode> verdict = row.verdict();
        if (verdict.isEmpty() && free == 0) {
            verdict = Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.NO_PAD_FREE);
        }
        if (verdict.isEmpty() && charges <= 0) {
            verdict = Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.COMMUNICATOR_DEPLETED);
        }
        return Optional.of(new dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.Status(
                pairing.home().value(), row.rangeMetres(), free, verdict, pairing.standingConsent(),
                pairing.emergencyConsent(), charges, operations.recalling(pairing.home(), pairing.holder())));
    }

    /** One crew member's row: their name, range, consents, emergency and why a beam-up would be refused now. */
    private TransporterConsoleView.CrewSignal signalOf(ShipHandle ship,
            TransporterInstallations.Installation installation,
            dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing pairing, long tick) {
        ShipResult<ShipFrame> frame = projection.state().frameOf(ship);
        double reach = dev.voidcraft.model.transporter.LockQualityMath.effectiveRange(
                installation.tuning().rangeMetres(), installation.hasBuffer());
        dev.voidcraft.domain.transporter.TransportRecallService service = recalls;
        Optional<TransportPassengerPort.Presence> where = passengers.locate(pairing.holder());
        String name = where.isEmpty() ? "" : projection.names().apply(pairing.holder()).orElse("");
        if (name.length() > TransporterConsoleView.MAX_NAME_CHARS) {
            name = name.substring(0, TransporterConsoleView.MAX_NAME_CHARS);
        }
        int range = -1;
        Optional<dev.voidcraft.model.transporter.TransportFaultCode> verdict = Optional.empty();
        if (where.isEmpty()) {
            verdict = Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.ACTOR_DISCONNECTED);
        } else if (!frame.isAvailable() || !frame.orElseThrow().dimension().equals(where.get().dimension())) {
            verdict = Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.TARGET_NOT_READY);
        } else {
            var anchor = frame.orElseThrow().worldAnchor();
            double dx = where.get().feet().x() - anchor.x();
            double dy = where.get().feet().y() - anchor.y();
            double dz = where.get().feet().z() - anchor.z();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            range = (int) Math.min(Integer.MAX_VALUE, Math.round(distance));
            if (where.get().aboard().filter(ship.ship()::equals).isPresent()) {
                verdict = Optional.empty();
            } else if (distance > reach) {
                verdict = Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.OUT_OF_RANGE);
            } else {
                verdict = pathVerdict(ship, where.get(), anchor, tick);
            }
        }
        boolean emergency = service != null && where.isPresent() && service.inEmergency(pairing.holder(), tick);
        return new TransporterConsoleView.CrewSignal(pairing.id(), name.isEmpty() ? "CREW " + pairing.id()
                : name, where.isPresent(), range, pairing.standingConsent(), pairing.emergencyConsent(),
                emergency, verdict);
    }

    /** Whether a raised shield region lies between a crew member and the ship (the recall's own path rule). */
    private Optional<dev.voidcraft.model.transporter.TransportFaultCode> pathVerdict(ShipHandle home,
            TransportPassengerPort.Presence where, dev.voidcraft.model.space.WorldPoint anchor, long tick) {
        var shields = operations.ports().shields();
        if (shields.isEmpty()) {
            return Optional.empty();
        }
        Optional<ShipKey> aboard = where.aboard();
        if (aboard.isPresent()) {
            ShipResult<ShipHandle> source = directory.resolve(aboard.get());
            return source.isAvailable() ? shields.get().blocked(source.orElseThrow(), where.feet(), home, anchor,
                    tick) : Optional.empty();
        }
        return shields.get().blockedFromOpenSpace(where.feet(), home, anchor, tick);
    }

    /** The landing markers on the hologram's ship, at most a view's worth, each as this installation sees it. */
    private Markers markers(ShipHandle ship, ComponentKey core, TransportOperations.OperationView operation,
            long tick) {
        ShipKey destination = operation.destinationShip().orElse(ship.ship());
        Optional<TransportSiteCatalog.Catalog> catalog = projection.sites().request(destination);
        if (catalog.isEmpty()) {
            return new Markers(List.of(), List.of(), -1);
        }
        List<TransportSiteCatalog.Site> sites = listed(catalog.orElseThrow());
        if (operations.hostile(ship.ship(), destination)) {
            // A hostile ship's interior never reaches the client: only her disclosed rooms' sites (Amendment 9).
            sites = sites.stream().filter(site -> !site.pad()
                    && operations.boarding().disclosed(ship.ship(), destination, site.floor())).toList();
        }
        List<String> rooms = new ArrayList<>();
        Map<Integer, Integer> roomIndex = new HashMap<>();
        List<BlockCell> floors = new ArrayList<>();
        for (TransportSiteCatalog.Site site : sites) {
            floors.add(site.floor());
        }
        Map<BlockCell, Boolean> vacuum = new HashMap<>();
        for (TransportSiteCatalog.Site site : sites) {
            vacuum.put(site.floor(), site.vacuum());
        }
        List<TransportOperations.SiteVerdict> verdicts = operations.evaluateSites(ship, core, destination, floors,
                cell -> vacuum.getOrDefault(cell, false), tick);
        List<TransporterConsoleView.Marker> markers = new ArrayList<>();
        int selected = -1;
        Optional<BlockCell> chosenFloor = operation.destinationSite().or(() -> operation.destinationPad()
                .flatMap(pad -> operations.installations().padsOf(destination).stream()
                        .filter(record -> record.key().equals(pad)).findFirst())
                .map(record -> record.placement().cell()));
        for (int i = 0; i < sites.size(); i++) {
            TransportSiteCatalog.Site site = sites.get(i);
            int room = -1;
            if (site.room() >= 0 && site.room() < catalog.orElseThrow().rooms().size()) {
                Integer known = roomIndex.get(site.room());
                if (known == null && rooms.size() < TransporterConsoleView.MAX_ROOMS) {
                    String label = catalog.orElseThrow().rooms().get(site.room());
                    rooms.add(label.length() > TransporterConsoleView.MAX_ROOM_CHARS
                            ? label.substring(0, TransporterConsoleView.MAX_ROOM_CHARS) : label);
                    known = rooms.size() - 1;
                    roomIndex.put(site.room(), known);
                }
                room = known == null ? -1 : known;
            }
            TransportOperations.SiteVerdict verdict = verdicts.get(i);
            markers.add(new TransporterConsoleView.Marker(site.id(), room, site.floor().x() + 0.5f,
                    site.floor().y() + 1.0f, site.floor().z() + 0.5f, verdict.colour(),
                    LandingMarkerReason.bits(verdict.reasons())));
            if (chosenFloor.filter(site.floor()::equals).isPresent()) {
                selected = site.id();
            }
        }
        return new Markers(rooms, markers, selected);
    }

    /** The sites a view lists, in order: the catalog's first {@link TransporterConsoleView#MAX_MARKERS}. */
    private static List<TransportSiteCatalog.Site> listed(TransportSiteCatalog.Catalog catalog) {
        return catalog.sites().subList(0, Math.min(catalog.sites().size(), TransporterConsoleView.MAX_MARKERS));
    }

    private record Markers(List<String> rooms, List<TransporterConsoleView.Marker> markers, int selected) {
    }

    /** A marker key: the listed site it names, as a site or, for a pad, as that pad. */
    private Optional<TransporterConsoles.Press> chooseMarker(ShipKey ship,
            TransporterInstallations.Installation parts, TransportOperations.OperationView operation, int index) {
        ShipKey destination = operation.destinationShip().orElse(ship);
        Optional<TransportSiteCatalog.Catalog> catalog = projection.sites().catalogOf(destination);
        if (catalog.isEmpty() || index < 0 || index >= listed(catalog.orElseThrow()).size()) {
            return Optional.empty();
        }
        List<TransportSiteCatalog.Site> shown = listed(catalog.orElseThrow());
        if (operations.hostile(ship, destination)) {
            shown = shown.stream().filter(candidate -> !candidate.pad()
                    && operations.boarding().disclosed(ship, destination, candidate.floor())).toList();
        }
        if (index >= shown.size()) {
            return Optional.empty();
        }
        TransportSiteCatalog.Site site = shown.get(index);
        List<ComponentRecord> sources = sortedPads(parts).stream().filter(TransporterInstallations::inService)
                .toList();
        if (sources.isEmpty()) {
            return Optional.empty();
        }
        ComponentKey source = operation.sourcePad().orElse(sources.get(0).key());
        long target = destination.equals(ship) ? 0 : destination.value();
        if (site.pad()) {
            Optional<ComponentRecord> pad = operations.installations().padsOf(destination).stream()
                    .filter(record -> record.placement().cell().equals(site.floor())).findFirst();
            if (pad.isEmpty() || target == 0 && pad.get().key().equals(source)) {
                return Optional.empty();
            }
            return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                    new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(), target,
                            pad.get().key().value())));
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_SITE,
                new CommandPayload.TransporterSitePayload(parts.core().key().value(), source.value(), target,
                        site.floor().x(), site.floor().y(), site.floor().z())));
    }

    /** The ship the console's hologram draws: the chosen target, else her own; 0 when neither has a client id. */
    private long hologramShip(ShipKey ship, TransportOperations.OperationView operation) {
        // A hostile target is not drawn from the client's blocks, which would show her whole interior (plan 6.6).
        return operation.destinationShip().filter(other -> !other.equals(ship) && !operations.hostile(ship, other))
                .flatMap(projection.engineIds())
                .or(() -> projection.engineIds().apply(ship)).orElse(0L);
    }

    @Override
    public Optional<TransporterConsoles.Press> press(ShipKey ship, BlockCell console, int button) {
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        if (bound.isEmpty()) {
            return Optional.empty();
        }
        TransporterInstallations.Installation parts = bound.orElseThrow().installation();
        long core = parts.core().key().value();
        TransportOperations.OperationView operation = operations.viewOf(ship, parts.core().key(), 0).orElseThrow();
        if (button >= TransporterConsoles.BUTTON_BEACON_BASE
                && button <= TransporterConsoles.BUTTON_BEACON_EXTRACT_LAST) {
            return directory.resolve(ship).isAvailable()
                    ? beaconKey(directory.resolve(ship).orElseThrow(), parts, operation, button) : Optional.empty();
        }
        if (button >= TransporterConsoles.BUTTON_STATION_BASE && button <= TransporterConsoles.BUTTON_STATION_LAST
                || button >= TransporterConsoles.BUTTON_STATION_SITE_BASE
                && button <= TransporterConsoles.BUTTON_STATION_SITE_LAST) {
            return directory.resolve(ship).isAvailable()
                    ? stationKey(directory.resolve(ship).orElseThrow(), parts, operation, button) : Optional.empty();
        }
        if (button >= TransporterConsoles.BUTTON_MARKER_BASE && button <= TransporterConsoles.BUTTON_MARKER_LAST) {
            return chooseMarker(ship, parts, operation, button - TransporterConsoles.BUTTON_MARKER_BASE);
        }
        if (button >= TransporterConsoles.BUTTON_SHIP_BASE && button <= TransporterConsoles.BUTTON_SHIP_LAST) {
            // A row the console shows; one it says cannot be chosen is not, and its reason stays on the row.
            // The ship of the row the operator saw (not of a list rebuilt now), and only while she is still offered
            // and choosable.
            List<TransportDestinationShips.Candidate> offered = destinations(ship, bound.orElseThrow());
            List<ShipKey> rows = shownTo(parts.core().key()).map(Shown::ships)
                    .orElseGet(() -> offered.stream().map(TransportDestinationShips.Candidate::ship).toList());
            int row = button - TransporterConsoles.BUTTON_SHIP_BASE;
            if (row >= rows.size()) {
                return Optional.empty();
            }
            ShipKey named = rows.get(row);
            return offered.stream().filter(candidate -> candidate.ship().equals(named)).findFirst()
                    .filter(TransportDestinationShips.Candidate::available)
                    .flatMap(candidate -> chooseShip(ship, bound.orElseThrow(), operation, named));
        }
        if (button >= TransporterConsoles.BUTTON_CREW_BEAM_BASE && button < TransporterConsoles.BUTTON_TRACK_BASE
                || button >= TransporterConsoles.BUTTON_CREW_REVOKE_BASE
                && button < TransporterConsoles.BUTTON_CREW_REVOKE_BASE + TransporterConsoleView.MAX_CREW) {
            return crewKey(ship, button);
        }
        if (button >= TransporterConsoles.BUTTON_INHIBITOR_BASE
                && button <= TransporterConsoles.BUTTON_INHIBITOR_LAST) {
            return inhibitor(ship, button - TransporterConsoles.BUTTON_INHIBITOR_BASE,
                    StationCommandKinds.TRANSPORTER_SET_INHIBITOR);
        }
        if (button >= TransporterConsoles.BUTTON_TRACK_BASE && button <= TransporterConsoles.BUTTON_TRACK_LAST) {
            return trackKey(ship, parts.core().key(), button - TransporterConsoles.BUTTON_TRACK_BASE);
        }
        if (button == TransporterConsoles.BUTTON_SCAN_NEXT) {
            return nextScan(ship, parts.core().key());
        }
        if (button == TransporterConsoles.BUTTON_PATTERN_NEXT) {
            return nextPattern(ship, parts.core().key());
        }
        if (button == TransporterConsoles.BUTTON_INVOLUNTARY_BRIG
                || button == TransporterConsoles.BUTTON_INVOLUNTARY_EXTERIOR) {
            return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_INVOLUNTARY_ENERGIZE,
                    new CommandPayload.TransporterInvoluntaryPayload(core,
                            button == TransporterConsoles.BUTTON_INVOLUNTARY_BRIG)));
        }
        if (button == TransporterConsoles.BUTTON_RELEASE_BRIG) {
            return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_RELEASE_BRIG,
                    new CommandPayload.TransporterCorePayload(core)));
        }
        if (operation.destinationShip().isPresent() && (button == TransporterConsoles.BUTTON_SOURCE_NEXT
                || button == TransporterConsoles.BUTTON_DESTINATION_NEXT)) {
            return chooseRemote(parts, operation, button == TransporterConsoles.BUTTON_SOURCE_NEXT);
        }
        return switch (button) {
            case TransporterConsoles.BUTTON_SHIP_NEXT -> nextShip(ship, bound.orElseThrow(), operation);
            case TransporterConsoles.BUTTON_SOURCE_NEXT, TransporterConsoles.BUTTON_DESTINATION_NEXT ->
                    choose(parts, operation, button == TransporterConsoles.BUTTON_SOURCE_NEXT);
            case TransporterConsoles.BUTTON_LOCK -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_LOCK, new CommandPayload.TransporterCorePayload(core)));
            case TransporterConsoles.BUTTON_ENERGIZE -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ENERGIZE, new CommandPayload.TransporterEnergizePayload(core, 0)));
            case TransporterConsoles.BUTTON_ENERGIZE_SELF -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ENERGIZE, new CommandPayload.TransporterEnergizePayload(core,
                            TransportOperations.DEFAULT_SELF_DELAY_TICKS)));
            case TransporterConsoles.BUTTON_ABORT -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ABORT, new CommandPayload.TransporterCorePayload(core)));
            case TransporterConsoles.BUTTON_STANDBY -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_SET_STANDBY,
                    new CommandPayload.TransporterStandbyPayload(core, !operation.standby())));
            case TransporterConsoles.BUTTON_ACKNOWLEDGE_VACUUM -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM, new CommandPayload.TransporterVacuumPayload(
                            core, !operations.vacuumAcknowledged(ship, new ComponentKey(core)))));
            case TransporterConsoles.BUTTON_DEPLOY -> operation.sourcePad().or(() -> parts.pads().stream()
                    .filter(TransporterInstallations::inService).map(ComponentRecord::key).findFirst())
                    .map(pad -> new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT,
                            new CommandPayload.TransporterDeployPayload(core, pad.value())));
            case TransporterConsoles.BUTTON_REQUEST_WINDOW -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_REQUEST_WINDOW, new CommandPayload.TransporterCorePayload(core)));
            default -> Optional.empty();
        };
    }

    /** SCAN: the next ship the installation may scan, after the one it scans; after the last, none. */
    private Optional<TransporterConsoles.Press> nextScan(ShipKey ship, ComponentKey core) {
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        if (held == null) {
            return Optional.empty();
        }
        List<ShipKey> candidates = held.scannable(ship, core, other -> operations.hostile(ship, other));
        Optional<ShipKey> current = held.targetOf(ship, core);
        int index = current.map(candidates::indexOf).orElse(-1);
        long next = index + 1 < candidates.size() ? candidates.get(index + 1).value() : 0L;
        if (next == 0L && current.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SCAN_SHIP,
                new CommandPayload.TransporterScanPayload(core.value(), next)));
    }

    /** PATTERN: a lock on the next current track after the locked one; after the last, the lock released. */
    private Optional<TransporterConsoles.Press> nextPattern(ShipKey ship, ComponentKey core) {
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        if (held == null) {
            return Optional.empty();
        }
        List<dev.voidcraft.domain.transporter.PersonnelSensing.Track> current = held.tracksOf(ship, core).stream()
                .filter(track -> !track.lost()).toList();
        Optional<java.util.UUID> locked = held.patternOf(ship, core);
        int index = -1;
        for (int i = 0; i < current.size(); i++) {
            if (locked.filter(current.get(i).person()::equals).isPresent()) {
                index = i;
            }
        }
        int label = index + 1 < current.size() ? current.get(index + 1).label() : 0;
        if (label == 0 && locked.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_PATTERN_LOCK,
                new CommandPayload.TransporterPatternPayload(core.value(), label)));
    }

    /** A LIFE SIGNS row: a pattern lock on that track, or the lock released when it is the locked one. */
    private Optional<TransporterConsoles.Press> trackKey(ShipKey ship, ComponentKey core, int row) {
        dev.voidcraft.domain.transporter.PersonnelSensing held = sensing;
        if (held == null) {
            return Optional.empty();
        }
        List<dev.voidcraft.domain.transporter.PersonnelSensing.Track> tracks = held.tracksOf(ship, core);
        if (row < 0 || row >= tracks.size()) {
            return Optional.empty();
        }
        var track = tracks.get(row);
        boolean locked = held.patternOf(ship, core).filter(track.person()::equals).isPresent();
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_PATTERN_LOCK,
                new CommandPayload.TransporterPatternPayload(core.value(), locked ? 0 : track.label())));
    }

    /** A CREW SIGNALS row's BEAM UP or EMERGENCY EXTRACT: the recall command for that communicator. */
    private Optional<TransporterConsoles.Press> crewKey(ShipKey ship, int button) {
        boolean revoke = button >= TransporterConsoles.BUTTON_CREW_REVOKE_BASE
                && button < TransporterConsoles.BUTTON_CREW_REVOKE_BASE + TransporterConsoleView.MAX_CREW;
        boolean emergency = !revoke && button >= TransporterConsoles.BUTTON_CREW_EXTRACT_BASE;
        int row = button - (revoke ? TransporterConsoles.BUTTON_CREW_REVOKE_BASE
                : emergency ? TransporterConsoles.BUTTON_CREW_EXTRACT_BASE : TransporterConsoles.BUTTON_CREW_BEAM_BASE);
        dev.voidcraft.domain.transporter.CommunicatorRegistry registry = crew.get();
        if (registry == null) {
            return Optional.empty();
        }
        List<dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing> active = registry.crewOf(ship).stream()
                .filter(dev.voidcraft.domain.transporter.CommunicatorRegistry.Pairing::active)
                .limit(TransporterConsoleView.MAX_CREW).toList();
        if (row < 0 || row >= active.size()) {
            return Optional.empty();
        }
        return Optional.of(new TransporterConsoles.Press(revoke ? StationCommandKinds.TRANSPORTER_REVOKE_COMMUNICATOR
                : StationCommandKinds.TRANSPORTER_RECALL_CREW,
                new CommandPayload.TransporterRecallPayload(active.get(row).id(), emergency)));
    }

    /**
     * The installation a console at a cell operates.
     *
     * @param ship the ship
     * @param console the console's cell
     * @return the nearest core's installation within that core's binding radius
     */
    public Optional<TransporterSystem.InstallationView> boundTo(ShipKey ship, BlockCell console) {
        Objects.requireNonNull(console, "console");
        TransporterSystem.InstallationView best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (TransporterSystem.InstallationView view : operations.installations().installationsOf(ship)) {
            BlockCell core = view.installation().core().placement().cell();
            int distance = Math.max(Math.abs(core.x() - console.x()),
                    Math.max(Math.abs(core.y() - console.y()), Math.abs(core.z() - console.z())));
            if (distance <= view.installation().tuning().bindingRadius() && distance < bestDistance) {
                best = view;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * The ships a console may target, in turn: her own, then every friendly ship in her dimension with a pad, within
     * the core's reach of her, in key order.
     *
     * @param ship the console's ship
     * @param installation the installation it is bound to
     * @return the candidates, her own first
     */
    public List<ShipKey> targets(ShipKey ship, TransporterSystem.InstallationView installation) {
        return destinations(ship, installation).stream().filter(TransportDestinationShips.Candidate::available)
                .map(TransportDestinationShips.Candidate::ship).toList();
    }

    /**
     * The SHIPS tab (ADR-0152 Amendment 24): her own ship, then every ship her crew's sensors hold, nearest first,
     * each with why it cannot be chosen when it cannot. A ship her sensors do not hold is not offered; a friendly
     * ship needs no pad to be chosen, only a known landing.
     *
     * @param ship the console's ship
     * @param installation the installation it is bound to
     * @return the rows, her own first
     */
    public List<TransportDestinationShips.Candidate> destinations(ShipKey ship,
            TransporterSystem.InstallationView installation) {
        var ports = operations.ports();
        ShipResult<ShipHandle> own = directory.resolve(ship);
        Optional<ShipFrame> here = own.isAvailable() && ports.state().frameOf(own.orElseThrow()).isAvailable()
                ? Optional.of(ports.state().frameOf(own.orElseThrow()).orElseThrow()) : Optional.empty();
        double reach = dev.voidcraft.model.transporter.LockQualityMath.effectiveRange(
                installation.installation().tuning().rangeMetres(), installation.installation().hasBuffer());
        TransportDestinationShips.Rules rules = new TransportDestinationShips.Rules() {
            @Override
            public boolean hostile(ShipKey from, ShipKey to) {
                return operations.hostile(from, to);
            }

            @Override
            public boolean mayBoard(ShipKey from, ShipKey to) {
                return operations.boarding().allows(from, to);
            }

            @Override
            public boolean hasLanding(ShipKey other) {
                return firstPad(other).isPresent() || firstSite(other).isPresent();
            }

        };
        return TransportDestinationShips.of(ship, here.map(ShipFrame::worldAnchor), picture.apply(ship), reach,
                rules);
    }

    /** A friendly ship's first pad in service, whether or not a core binds it. */
    private Optional<ComponentRecord> firstPad(ShipKey other) {
        return operations.installations().padsOf(other).stream().filter(TransporterInstallations::inService)
                .findFirst();
    }

    /** A friendly ship's first landing site that is no pad, once her catalog is built (Amendment 7). */
    private Optional<TransportSiteCatalog.Site> firstSite(ShipKey other) {
        return projection.sites().request(other).stream().flatMap(catalog -> catalog.sites().stream())
                .filter(candidate -> !candidate.pad()).findFirst();
    }

    private Optional<TransporterConsoles.Press> nextShip(ShipKey ship, TransporterSystem.InstallationView bound,
            TransportOperations.OperationView operation) {
        List<ShipKey> targets = targets(ship, bound);
        ShipKey current = operation.destinationShip().orElse(ship);
        int index = targets.indexOf(current);
        return chooseShip(ship, bound, operation, targets.get(Math.floorMod(index + 1, targets.size())));
    }

    /**
     * Chooses a ship as the destination: her own ship pad to pad; a hostile one at a disclosed site (Amendment 9);
     * a friendly one on her first pad in service or, with none, her first landing site (Amendment 24).
     */
    private Optional<TransporterConsoles.Press> chooseShip(ShipKey ship, TransporterSystem.InstallationView bound,
            TransportOperations.OperationView operation, ShipKey next) {
        TransporterInstallations.Installation parts = bound.installation();
        List<ComponentRecord> sources = sortedPads(parts).stream().filter(TransporterInstallations::inService)
                .toList();
        if (sources.isEmpty()) {
            return Optional.empty();
        }
        ComponentKey source = operation.sourcePad().orElse(sources.get(0).key());
        if (next.equals(ship)) {
            return choose(parts, new TransportOperations.OperationView(operation.core(), operation.standby(),
                    operation.stage(), Optional.of(source), Optional.empty(), Optional.empty(), -1, 0, 0, 0, 0,
                    List.of(), 0, -1, Optional.empty(), Optional.empty(), 0, Optional.empty(), false,
                    Optional.empty(), -1, Optional.empty()), false);
        }
        Optional<TransportSiteCatalog.Site> site;
        if (operations.hostile(ship, next)) {
            // Boarding lands only on a disclosed site, never on a hostile ship's pad (Amendment 9).
            site = projection.sites().request(next).stream()
                    .flatMap(catalog -> catalog.sites().stream())
                    .filter(candidate -> !candidate.pad() && operations.boarding().disclosed(ship, next,
                            candidate.floor()))
                    .findFirst();
        } else {
            Optional<ComponentRecord> landing = firstPad(next);
            if (landing.isPresent()) {
                return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                        new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(),
                                next.value(), landing.orElseThrow().key().value())));
            }
            // A friendly ship with no pad of her own is landed on at one of her sites (Amendment 24).
            site = firstSite(next);
        }
        return site.map(found -> new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_SITE,
                new CommandPayload.TransporterSitePayload(parts.core().key().value(), source.value(),
                        next.value(), found.floor().x(), found.floor().y(), found.floor().z())));
    }

    /** One end of a transport to another ship moves to the next pad in service on its own ship. */
    private Optional<TransporterConsoles.Press> chooseRemote(TransporterInstallations.Installation parts,
            TransportOperations.OperationView operation, boolean sourceEnd) {
        ShipKey target = operation.destinationShip().orElseThrow();
        List<ComponentRecord> sources = sortedPads(parts).stream().filter(TransporterInstallations::inService)
                .toList();
        List<ComponentRecord> landings = operations.installations().padsOf(target).stream()
                .filter(TransporterInstallations::inService).toList();
        if (sources.isEmpty() || landings.isEmpty()) {
            return Optional.empty();
        }
        ComponentKey source = operation.sourcePad().orElse(sources.get(0).key());
        ComponentKey destination = operation.destinationPad().orElse(landings.get(0).key());
        if (sourceEnd) {
            source = sources.get(Math.floorMod(indexOf(sources, source) + 1, sources.size())).key();
        } else {
            destination = landings.get(Math.floorMod(indexOf(landings, destination) + 1, landings.size())).key();
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(), target.value(),
                        destination.value())));
    }

    /** The next in-service pad for one end of the transport, never the other end's. */
    private static Optional<TransporterConsoles.Press> choose(TransporterInstallations.Installation parts,
            TransportOperations.OperationView operation, boolean sourceEnd) {
        List<ComponentRecord> usable = sortedPads(parts).stream().filter(TransporterInstallations::inService)
                .toList();
        if (usable.size() < 2) {
            return Optional.empty();
        }
        ComponentKey source = operation.sourcePad().orElse(usable.get(0).key());
        ComponentKey destination = operation.destinationPad().orElse(usable.get(1).key());
        if (operation.sourcePad().isPresent() || !sourceEnd) {
            ComponentKey moving = sourceEnd ? source : destination;
            ComponentKey other = sourceEnd ? destination : source;
            int index = indexOf(usable, moving);
            for (int step = 1; step <= usable.size(); step++) {
                ComponentKey candidate = usable.get(Math.floorMod(index + step, usable.size())).key();
                if (!candidate.equals(other)) {
                    moving = candidate;
                    break;
                }
            }
            if (sourceEnd) {
                source = moving;
            } else {
                destination = moving;
            }
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(),
                        destination.value())));
    }

    private static int indexOf(List<ComponentRecord> pads, ComponentKey key) {
        for (int i = 0; i < pads.size(); i++) {
            if (pads.get(i).key().equals(key)) {
                return i;
            }
        }
        return -1;
    }

    private static List<ComponentRecord> sortedPads(TransporterInstallations.Installation parts) {
        List<ComponentRecord> pads = new ArrayList<>(parts.pads());
        pads.sort(Comparator.comparingLong(pad -> pad.key().value()));
        return pads;
    }
}
