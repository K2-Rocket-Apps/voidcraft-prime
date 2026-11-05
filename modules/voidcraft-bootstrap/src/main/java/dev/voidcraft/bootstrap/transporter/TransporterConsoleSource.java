package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.application.transporter.TransportProjectionAudience;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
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
    private final TransportPassengerPort passengers;
    private final Projection projection;

    /**
     * What the console's projection needs (ADR-0152 Amendment 6).
     *
     * @param state the ships' frames
     * @param engineIds each ship's client-facing id
     * @param aboard the ship a player is aboard
     * @param audience who is entitled to the operator's picture
     * @param sites where transports may land besides pads (Amendment 7)
     */
    public record Projection(ShipStatePort state, Function<ShipKey, Optional<Long>> engineIds,
            Function<UUID, Optional<ShipKey>> aboard, TransportProjectionAudience audience,
            TransportSiteCatalog sites) {

        public Projection {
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
        return Optional.of(new TransporterProjectionView(own.orElseThrow(), console.x(), console.y(), console.z(),
                target.orElse(own.orElseThrow()), target.isPresent(), camera, operation.stage()));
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
                markers.rooms(), markers.markers(), markers.selected());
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
        if (button >= TransporterConsoles.BUTTON_MARKER_BASE && button <= TransporterConsoles.BUTTON_MARKER_LAST) {
            return chooseMarker(ship, parts, operation, button - TransporterConsoles.BUTTON_MARKER_BASE);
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
            default -> Optional.empty();
        };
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
        List<ShipKey> targets = new ArrayList<>();
        targets.add(ship);
        var ports = operations.ports();
        ShipResult<ShipHandle> own = directory.resolve(ship);
        if (!own.isAvailable() || !ports.state().frameOf(own.orElseThrow()).isAvailable()) {
            return targets;
        }
        var here = ports.state().frameOf(own.orElseThrow()).orElseThrow();
        double reach = dev.voidcraft.model.transporter.LockQualityMath.effectiveRange(
                installation.installation().tuning().rangeMetres(), installation.installation().hasBuffer());
        List<ShipHandle> others = new ArrayList<>(directory.activeShips());
        others.sort(Comparator.comparingLong(other -> other.ship().value()));
        for (ShipHandle other : others) {
            boolean hostile = operations.hostile(ship, other.ship());
            // A friendly ship with a pad, or (Amendment 9) a hostile one the rules let her crew board.
            if (other.ship().equals(ship) || hostile && !operations.boarding().allows(ship, other.ship())
                    || !hostile && operations.installations().padsOf(other.ship()).isEmpty()) {
                continue;
            }
            var there = ports.state().frameOf(other);
            if (!there.isAvailable() || !there.orElseThrow().dimension().equals(here.dimension())) {
                continue;
            }
            double dx = there.orElseThrow().worldAnchor().x() - here.worldAnchor().x();
            double dy = there.orElseThrow().worldAnchor().y() - here.worldAnchor().y();
            double dz = there.orElseThrow().worldAnchor().z() - here.worldAnchor().z();
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) <= reach) {
                targets.add(other.ship());
            }
        }
        return targets;
    }

    private Optional<TransporterConsoles.Press> nextShip(ShipKey ship, TransporterSystem.InstallationView bound,
            TransportOperations.OperationView operation) {
        List<ShipKey> targets = targets(ship, bound);
        ShipKey current = operation.destinationShip().orElse(ship);
        int index = targets.indexOf(current);
        ShipKey next = targets.get(Math.floorMod(index + 1, targets.size()));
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
                    List.of(), 0, -1, Optional.empty(), Optional.empty(), 0, Optional.empty()), false);
        }
        if (operations.hostile(ship, next)) {
            // Boarding lands only on a disclosed site, never on a hostile ship's pad (Amendment 9).
            Optional<TransportSiteCatalog.Site> site = projection.sites().request(next).stream()
                    .flatMap(catalog -> catalog.sites().stream())
                    .filter(candidate -> !candidate.pad() && operations.boarding().disclosed(ship, next,
                            candidate.floor()))
                    .findFirst();
            return site.map(found -> new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_SITE,
                    new CommandPayload.TransporterSitePayload(parts.core().key().value(), source.value(),
                            next.value(), found.floor().x(), found.floor().y(), found.floor().z())));
        }
        Optional<ComponentRecord> landing = operations.installations().padsOf(next).stream()
                .filter(TransporterInstallations::inService).findFirst();
        return landing.map(pad -> new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(), next.value(),
                        pad.key().value())));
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
