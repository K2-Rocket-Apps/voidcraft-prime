package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.transporter.LockQualityMath;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Personnel sensing at levels 3 and 4 (ADR-0155 D2, D4 and D5; plan sections 10.2, 10.3, 10.5 to 10.7): a transporter
 * installation's scan of another ship, the life signs it tracks, and the pattern lock it may hold on one of them.
 *
 * <p>A scan is held while the installation's ship holds the scanned ship at {@link ScanTier#DEEP} and she is within
 * the core's nominal range. After {@value #TRACK_HOLD_TICKS} ticks of it, each person aboard whose room is disclosed
 * to the installation's side ({@link InteriorDisclosure}, or open to space) is tracked: measured at most twice a second
 * (once a second under LIGHT jamming) on a 2-block grid of the ship's model space. A track is lost, and frozen at its
 * last cell, when the person leaves a disclosed room, when an inhibitor covers them, when a polarized hull section is
 * over them (unless they carry a scrambler, which makes them easier to find), when a raised shield region lies on the
 * scan's path to them, or when the observer is jammed at MODERATE or worse; a lost track never follows the person.
 * Held for {@value #LAYOUT_HOLD_TICKS} ticks, the scan discloses the rooms within {@link #scanDepth} blocks of the hull
 * face turned toward the scanning ship, minus those under a polarized section.
 *
 * <p>A pattern lock is level 4: a lock on one tracked person, held {@value #PATTERN_HOLD_TICKS} ticks while the track
 * stays current, its quality the plan's product with a sensor factor of {@value #PATTERN_SENSOR}, times
 * {@value #SCRAMBLER_FACTOR} while the person carries an active scrambler. It moves nobody by itself; an involuntary
 * transport needs it.
 *
 * <p>No position leaves this class but a track's quantized cell, and only for a disclosed room; a name only when
 * {@link Ports#identifiable} allows it. Work scales with the scans held, not with the ships in the world. Server thread
 * only.
 */
public final class PersonnelSensing {

    /** A scan must be held this long before it tracks anyone: 3 s. */
    public static final int TRACK_HOLD_TICKS = 60;
    /** A pattern lock must be held this long to be level 4: 2 s. */
    public static final int PATTERN_HOLD_TICKS = 40;
    /** A scan held this long discloses the rooms near the hull face it looks at: 10 s. */
    public static final int LAYOUT_HOLD_TICKS = 200;
    /** Ticks between measurements: 2 Hz. */
    public static final int UPDATE_TICKS = 10;
    /** Ticks between measurements under LIGHT jamming. */
    public static final int JAMMED_UPDATE_TICKS = 20;
    /** The grid a track's position is quantized to, blocks. */
    public static final int GRID = 2;
    /** The sensor factor of a pattern lock: a disclosed room, not an authenticated signal. */
    public static final double PATTERN_SENSOR = 0.95;
    /** A scrambler's effect on a pattern lock on its holder (plan section 5.11). */
    public static final double SCRAMBLER_FACTOR = 0.4;
    /** The most tracks one scan keeps. */
    public static final int MAX_TRACKS = 16;
    /** Ticks between scan-depth disclosure passes. */
    public static final int LAYOUT_EVERY_TICKS = 20;

    /** What the sensing reads. */
    public interface Ports {

        /**
         * @param observer the scanning ship
         * @param target the scanned ship
         * @return the deepest tier any observer aboard the scanning ship holds the scanned ship at
         */
        ScanTier deepest(ShipKey observer, ShipKey target);

        /**
         * @param observer the scanning ship
         * @return the interference band against her sensors
         */
        InterferenceBand jamming(ShipKey observer);

        /**
         * @param ship a ship
         * @return everyone the server counts aboard her, where they stand in her model space
         */
        List<Person> aboard(ShipKey ship);

        /**
         * @param ship a ship
         * @param cell a cell of hers
         * @return whether a polarized hull section is over it
         */
        boolean polarizedAt(ShipKey ship, BlockCell cell);

        /**
         * @param person a player
         * @return whether they carry an active scrambler
         */
        boolean scrambled(UUID person);

        /**
         * @param observer the scanning ship
         * @param person a tracked player
         * @return whether the observer's side may know who they are: their own side or an ally, or a paired
         *     communicator of that side (plan section 10.6)
         */
        boolean identifiable(ShipKey observer, UUID person);

        /**
         * @param person a player
         * @return their name
         */
        Optional<String> nameOf(UUID person);
    }

    /**
     * Someone aboard a ship, as the server holds them.
     *
     * @param id the player
     * @param feet where they stand, in her model space
     */
    public record Person(UUID id, ModelPoint feet) {

        public Person {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(feet, "feet");
        }
    }

    /**
     * A tracked life sign as a console may show it.
     *
     * @param label its stable number, LIFE SIGN n
     * @param person who it is: never sent to a client, only used on the server to resolve a pattern lock
     * @param name their name when the rules allow it, else empty
     * @param cell the measured cell, on the grid, in the scanned ship's model space
     * @param measuredTick when it was measured
     * @param lost whether it is no longer tracked
     * @param scrambler whether they carry an active scrambler
     */
    public record Track(int label, UUID person, Optional<String> name, BlockCell cell, long measuredTick, boolean lost,
            boolean scrambler) {
    }

    /**
     * A scan as a console may show it.
     *
     * @param target the scanned ship
     * @param since when it began to be held
     * @param tracking whether it is held long enough to track and not jammed
     * @param jammed whether the observer is jammed too hard to track
     * @param shielded whether a raised region lies on the path to anyone aboard
     */
    public record ScanView(ShipKey target, long since, boolean tracking, boolean jammed, boolean shielded) {
    }

    private final TransporterSystem system;
    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final Optional<ShieldPathEvaluator> shields;
    private final InteriorDisclosure disclosure;
    private final Function<ShipKey, Optional<CompartmentPublishedView>> topology;
    private final TransportSiteCatalog sites;
    private final Ports ports;
    private final Map<Installation, Scan> scans = new LinkedHashMap<>();

    /**
     * @param system the installations
     * @param directory the live ships
     * @param state their frames
     * @param shields the beam path rule, empty for a rig with no shields
     * @param disclosure which rooms are known to whom
     * @param topology each ship's published compartments
     * @param sites the landing-site catalog, whose room boxes the scan-depth rule reads
     * @param ports what the sensing reads
     */
    public PersonnelSensing(TransporterSystem system, ShipDirectory directory, ShipStatePort state,
            Optional<ShieldPathEvaluator> shields, InteriorDisclosure disclosure,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology, TransportSiteCatalog sites, Ports ports) {
        this.system = Objects.requireNonNull(system, "system");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.state = Objects.requireNonNull(state, "state");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.disclosure = Objects.requireNonNull(disclosure, "disclosure");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.sites = Objects.requireNonNull(sites, "sites");
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    /**
     * Starts, or stops, an installation's scan of another ship.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param target the ship to scan; empty to stop
     * @param tick the server tick
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> scan(ShipHandle ship, ComponentKey core, Optional<ShipKey> target, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(core, "core");
        Installation key = new Installation(ship.ship(), core);
        if (target.isEmpty()) {
            scans.remove(key);
            return Optional.empty();
        }
        if (system.installationOf(ship.ship(), core).isEmpty()) {
            return Optional.of(TransportFaultCode.CORE_OFFLINE);
        }
        ShipKey other = target.orElseThrow();
        if (other.equals(ship.ship())) {
            return Optional.of(TransportFaultCode.NO_TARGET);
        }
        if (!ports.deepest(ship.ship(), other).atLeast(ScanTier.DEEP)) {
            return Optional.of(TransportFaultCode.NO_SCAN);
        }
        Scan existing = scans.get(key);
        if (existing != null && existing.target.equals(other)) {
            return Optional.empty();
        }
        scans.put(key, new Scan(other, tick));
        return Optional.empty();
    }

    /**
     * Holds, or releases, a pattern lock on one tracked life sign.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param label the life sign's number; 0 to release
     * @param tick the server tick
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> patternLock(ShipHandle ship, ComponentKey core, int label, long tick) {
        Scan scan = scans.get(new Installation(ship.ship(), core));
        if (scan == null) {
            return Optional.of(TransportFaultCode.NO_SCAN);
        }
        if (label == 0) {
            scan.pattern = null;
            return Optional.empty();
        }
        if (!scan.tracking) {
            return Optional.of(scan.jammed ? TransportFaultCode.JAMMED : TransportFaultCode.NO_SCAN);
        }
        for (TrackState track : scan.tracks.values()) {
            if (track.label == label) {
                if (track.lost) {
                    return Optional.of(TransportFaultCode.NO_TRACK);
                }
                if (scan.pattern == null || !scan.pattern.person.equals(track.person)) {
                    scan.pattern = new Pattern(track.person, tick);
                }
                return Optional.empty();
            }
        }
        return Optional.of(TransportFaultCode.NO_TRACK);
    }

    /**
     * Advances every held scan one tick: holds, measurements, losses and scan-depth disclosure.
     *
     * @param tick the server tick
     */
    public void step(long tick) {
        var each = scans.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<Installation, Scan> entry = each.next();
            if (!stepOne(entry.getKey(), entry.getValue(), tick)) {
                each.remove();
            }
        }
    }

    /** @return false when the scan ends: its installation or its target is gone */
    private boolean stepOne(Installation key, Scan scan, long tick) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(key.ship, key.core);
        ShipResult<ShipHandle> own = directory.resolve(key.ship);
        ShipResult<ShipHandle> target = directory.resolve(scan.target);
        if (view.isEmpty() || !own.isAvailable() || !target.isAvailable()) {
            return false;
        }
        sites.request(scan.target);
        ShipResult<ShipFrame> from = state.frameOf(own.orElseThrow());
        ShipResult<ShipFrame> to = state.frameOf(target.orElseThrow());
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        WorldPoint coreAt = from.isAvailable() ? from.orElseThrow().toWorld(centre(installation.core()
                .placement().cell())) : null;
        boolean held = from.isAvailable() && to.isAvailable()
                && from.orElseThrow().dimension().equals(to.orElseThrow().dimension())
                && distance(coreAt, to.orElseThrow().worldAnchor()) <= installation.tuning().rangeMetres()
                && ports.deepest(key.ship, scan.target).atLeast(ScanTier.DEEP)
                && DisclosureMatrix.INSTANCE.row(KnowledgeField.PERSONNEL_TRACKS).disclosedTo(ScanTier.DEEP,
                        Set.of(CommandDomain.TRANSPORTER))
                && view.orElseThrow().state() == TransporterSystem.InstallationState.IDLE;
        if (!held) {
            scan.since = tick;
            scan.tracking = false;
            scan.loseAll();
            return true;
        }
        InterferenceBand band = ports.jamming(key.ship);
        scan.jammed = band.ordinal() >= InterferenceBand.MODERATE.ordinal();
        scan.tracking = !scan.jammed && tick - scan.since >= TRACK_HOLD_TICKS;
        if (!scan.tracking) {
            scan.loseAll();
            return true;
        }
        if (tick - scan.since >= LAYOUT_HOLD_TICKS && tick % LAYOUT_EVERY_TICKS == 0) {
            discloseNearFace(key, scan, target.orElseThrow(), to.orElseThrow(), coreAt, installation);
        }
        int every = band == InterferenceBand.LIGHT ? JAMMED_UPDATE_TICKS : UPDATE_TICKS;
        if ((tick + key.core.value()) % every != 0) {
            return true;
        }
        measure(key, scan, own.orElseThrow(), target.orElseThrow(), to.orElseThrow(), coreAt, tick);
        return true;
    }

    /** One measurement of everyone aboard the scanned ship. */
    private void measure(Installation key, Scan scan, ShipHandle own, ShipHandle target, ShipFrame frame,
            WorldPoint coreAt, long tick) {
        Optional<CompartmentPublishedView> rooms = topology.apply(scan.target);
        Set<UUID> seen = new HashSet<>();
        boolean anyShielded = false;
        for (Person person : ports.aboard(scan.target)) {
            seen.add(person.id());
            BlockCell cell = cellOf(person.feet());
            boolean scrambler = ports.scrambled(person.id());
            Optional<CompartmentId> room = rooms.flatMap(view -> view.lookup().compartmentAt(cell));
            boolean known = room.isPresent() && (exposed(rooms.orElseThrow(), room.orElseThrow())
                    || disclosure.disclosed(key.ship, target, room.orElseThrow()));
            boolean shielded = shields.isPresent() && coreAt != null && shields.orElseThrow()
                    .blocked(own, coreAt, target, frame.toWorld(person.feet()), tick).isPresent();
            anyShielded |= shielded;
            boolean visible = known && !shielded && !system.inhibited(scan.target, person.feet())
                    && (scrambler || !ports.polarizedAt(scan.target, cell));
            TrackState track = scan.tracks.get(person.id());
            if (track == null) {
                if (!visible || scan.tracks.size() >= MAX_TRACKS) {
                    continue;
                }
                track = new TrackState(person.id(), scan.labelOf(person.id()));
                scan.tracks.put(person.id(), track);
            }
            track.scrambler = scrambler;
            if (visible) {
                if (track.lost) {
                    track.since = tick;
                }
                track.cell = quantize(cell);
                track.measured = tick;
                track.lost = false;
            } else {
                track.lost = true;
            }
        }
        for (TrackState track : scan.tracks.values()) {
            if (!seen.contains(track.person)) {
                track.lost = true;
            }
        }
        scan.shielded = anyShielded;
        if (scan.pattern != null) {
            TrackState locked = scan.tracks.get(scan.pattern.person);
            if (locked == null || locked.lost) {
                scan.pattern = null;
            }
        }
    }

    /** The rooms within the core's scan depth of the hull face turned toward the scanner, minus polarized ones. */
    private void discloseNearFace(Installation key, Scan scan, ShipHandle target, ShipFrame frame, WorldPoint coreAt,
            TransporterInstallations.Installation installation) {
        Optional<TransportSiteCatalog.Catalog> catalog = sites.catalogOf(scan.target);
        if (catalog.isEmpty() || catalog.orElseThrow().boxes().isEmpty() || coreAt == null) {
            return;
        }
        BlockRegion hull = null;
        for (BlockRegion box : catalog.orElseThrow().boxes().values()) {
            hull = hull == null ? box : BlockRegion.between(min(hull.min(), box.min()), max(hull.max(), box.max()));
        }
        ModelPoint observer = frame.toModel(coreAt);
        double cx = (hull.min().x() + hull.max().x() + 1) / 2.0;
        double cy = (hull.min().y() + hull.max().y() + 1) / 2.0;
        double cz = (hull.min().z() + hull.max().z() + 1) / 2.0;
        double dx = observer.x() - cx;
        double dy = observer.y() - cy;
        double dz = observer.z() - cz;
        int depth = scanDepth(installation.core().grade());
        List<CompartmentId> reached = new ArrayList<>();
        for (Map.Entry<CompartmentId, BlockRegion> room : catalog.orElseThrow().boxes().entrySet()) {
            BlockRegion box = room.getValue();
            double gap;
            if (Math.abs(dx) >= Math.abs(dy) && Math.abs(dx) >= Math.abs(dz)) {
                gap = dx > 0 ? hull.max().x() - box.max().x() : box.min().x() - hull.min().x();
            } else if (Math.abs(dz) >= Math.abs(dy)) {
                gap = dz > 0 ? hull.max().z() - box.max().z() : box.min().z() - hull.min().z();
            } else {
                gap = dy > 0 ? hull.max().y() - box.max().y() : box.min().y() - hull.min().y();
            }
            BlockCell middle = new BlockCell((box.min().x() + box.max().x()) / 2, (box.min().y() + box.max().y()) / 2,
                    (box.min().z() + box.max().z()) / 2);
            if (gap <= depth && !ports.polarizedAt(scan.target, middle)) {
                reached.add(room.getKey());
            }
        }
        disclosure.scanned(target, key.ship, reached);
    }

    /**
     * @param grade a core's class
     * @return how deep into a hull its scan discloses rooms, blocks (ADR-0155 D3: 6, 10 or 16; ADR-0174: 24 and 32)
     */
    public static int scanDepth(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> 6;
            case STANDARD -> 10;
            case CAPITAL -> 16;
            case SUPERCAPITAL -> 24;
            case STRATEGIC -> 32;
        };
    }

    /**
     * @param ship the installation's ship
     * @param core its core
     * @return its scan, empty when it holds none
     */
    public Optional<ScanView> scanOf(ShipKey ship, ComponentKey core) {
        Scan scan = scans.get(new Installation(ship, core));
        return scan == null ? Optional.empty()
                : Optional.of(new ScanView(scan.target, scan.since, scan.tracking, scan.jammed, scan.shielded));
    }

    /**
     * The life signs an installation's scan tracks, as a console may show them, by label.
     *
     * @param ship the installation's ship
     * @param core its core
     * @return the tracks, at most {@link #MAX_TRACKS}
     */
    public List<Track> tracksOf(ShipKey ship, ComponentKey core) {
        Scan scan = scans.get(new Installation(ship, core));
        if (scan == null) {
            return List.of();
        }
        List<Track> tracks = new ArrayList<>();
        for (TrackState track : scan.tracks.values()) {
            Optional<String> name = ports.identifiable(ship, track.person) ? ports.nameOf(track.person)
                    : Optional.empty();
            tracks.add(new Track(track.label, track.person, name, track.cell, track.measured, track.lost,
                    track.scrambler));
        }
        tracks.sort(Comparator.comparingInt(Track::label));
        return tracks;
    }

    /**
     * @param ship the installation's ship
     * @param core its core
     * @return the person a pattern lock is held on, empty when none
     */
    public Optional<UUID> patternOf(ShipKey ship, ComponentKey core) {
        Scan scan = scans.get(new Installation(ship, core));
        return scan == null || scan.pattern == null ? Optional.empty() : Optional.of(scan.pattern.person);
    }

    /**
     * A pattern lock's quality now (plan section 10.5).
     *
     * @param ship the installation's ship
     * @param core its core
     * @param tick the server tick
     * @return its quality in [0, 1]; 0 when no lock is held or the track is lost
     */
    public double patternQuality(ShipKey ship, ComponentKey core, long tick) {
        Scan scan = scans.get(new Installation(ship, core));
        if (scan == null || scan.pattern == null || !scan.tracking) {
            return 0.0;
        }
        TrackState track = scan.tracks.get(scan.pattern.person);
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship, core);
        ShipResult<ShipHandle> own = directory.resolve(ship);
        ShipResult<ShipHandle> target = directory.resolve(scan.target);
        if (track == null || track.lost || view.isEmpty() || !own.isAvailable() || !target.isAvailable()) {
            return 0.0;
        }
        ShipResult<ShipFrame> from = state.frameOf(own.orElseThrow());
        ShipResult<ShipFrame> to = state.frameOf(target.orElseThrow());
        if (!from.isAvailable() || !to.isAvailable()) {
            return 0.0;
        }
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        double reach = installation.tuning().rangeMetres();
        double d = distance(from.orElseThrow().toWorld(centre(installation.core().placement().cell())),
                to.orElseThrow().toWorld(centre(track.cell)));
        double hardware = installation.core().operatingState() == ComponentOperatingState.DEGRADED ? 0.8 : 1.0;
        double spin = Math.max(spinOf(own.orElseThrow()), spinOf(target.orElseThrow()));
        double quality = LockQualityMath.quality(PATTERN_SENSOR, LockQualityMath.rangeFactor(Math.min(d, reach),
                reach), LockQualityMath.motionFactor(spin, 0.0), hardware,
                LockQualityMath.interferenceFactor(ports.jamming(ship).ordinal()), 1.0,
                installation.hasBuffer() ? LockQualityMath.BUFFER_FACTOR : 1.0);
        if (d > reach) {
            return 0.0;
        }
        return track.scrambler ? quality * SCRAMBLER_FACTOR : quality;
    }

    /**
     * Whether a level-4 pattern lock is held: the lock held {@value #PATTERN_HOLD_TICKS} ticks on a current track, no
     * inhibitor over the person, and its quality stable.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param tick the server tick
     * @return why not, empty when it is held
     */
    public Optional<TransportFaultCode> patternFault(ShipKey ship, ComponentKey core, long tick) {
        Scan scan = scans.get(new Installation(ship, core));
        if (scan == null) {
            return Optional.of(TransportFaultCode.NO_SCAN);
        }
        if (scan.jammed) {
            return Optional.of(TransportFaultCode.JAMMED);
        }
        if (scan.pattern == null) {
            return Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED);
        }
        TrackState track = scan.tracks.get(scan.pattern.person);
        if (track == null || track.lost || !scan.tracking) {
            return Optional.of(TransportFaultCode.NO_TRACK);
        }
        if (tick - scan.pattern.since < PATTERN_HOLD_TICKS) {
            return Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED);
        }
        if (track.scrambler) {
            return Optional.of(TransportFaultCode.SCRAMBLED);
        }
        if (LockQualityMath.band(patternQuality(ship, core, tick)) != LockQualityMath.Band.STABLE) {
            return Optional.of(TransportFaultCode.LOCK_TOO_WEAK);
        }
        return Optional.empty();
    }

    /**
     * The ships an installation may scan now, in key order: every other ship in her dimension that her sensors hold
     * deep and that stands within the core's nominal range.
     *
     * @param ship the installation's ship
     * @param core its core
     * @param hostile which ships count as not friendly
     * @return the candidates
     */
    public List<ShipKey> scannable(ShipKey ship, ComponentKey core, java.util.function.Predicate<ShipKey> hostile) {
        Optional<TransporterSystem.InstallationView> view = system.installationOf(ship, core);
        ShipResult<ShipHandle> own = directory.resolve(ship);
        if (view.isEmpty() || !own.isAvailable() || !state.frameOf(own.orElseThrow()).isAvailable()) {
            return List.of();
        }
        ShipFrame here = state.frameOf(own.orElseThrow()).orElseThrow();
        TransporterInstallations.Installation installation = view.orElseThrow().installation();
        WorldPoint coreAt = here.toWorld(centre(installation.core().placement().cell()));
        List<ShipHandle> others = new ArrayList<>(directory.activeShips());
        others.sort(Comparator.comparingLong(other -> other.ship().value()));
        List<ShipKey> candidates = new ArrayList<>();
        for (ShipHandle other : others) {
            if (other.ship().equals(ship) || !hostile.test(other.ship())) {
                continue;
            }
            ShipResult<ShipFrame> there = state.frameOf(other);
            if (there.isAvailable() && there.orElseThrow().dimension().equals(here.dimension())
                    && distance(coreAt, there.orElseThrow().worldAnchor()) <= installation.tuning().rangeMetres()
                    && ports.deepest(ship, other.ship()).atLeast(ScanTier.DEEP)) {
                candidates.add(other.ship());
            }
        }
        return candidates;
    }

    /**
     * @param ship the installation's ship
     * @param core its core
     * @return the ship its scan is of, empty when none
     */
    public Optional<ShipKey> targetOf(ShipKey ship, ComponentKey core) {
        Scan scan = scans.get(new Installation(ship, core));
        return scan == null ? Optional.empty() : Optional.of(scan.target);
    }

    /**
     * @param ship the installation's ship
     * @param core its core
     * @param tick the server tick
     * @return how long its pattern lock has been held, ticks, -1 when none
     */
    public long patternHeldTicks(ShipKey ship, ComponentKey core, long tick) {
        Scan scan = scans.get(new Installation(ship, core));
        return scan == null || scan.pattern == null ? -1 : tick - scan.pattern.since;
    }

    /** @param ship a ship retired: her scans, and every scan of her, end */
    public void forget(ShipKey ship) {
        scans.entrySet().removeIf(entry -> entry.getKey().ship.equals(ship) || entry.getValue().target.equals(ship));
    }

    /** @return how many scans are held, for diagnostics */
    public int scans() {
        return scans.size();
    }

    private static boolean exposed(CompartmentPublishedView view, CompartmentId room) {
        CompartmentAggregates aggregates = view.compartments().get(room);
        return aggregates != null && aggregates.breached();
    }

    private double spinOf(ShipHandle ship) {
        var motion = state.kinematicsOf(ship);
        if (!motion.isAvailable()) {
            return 0.0;
        }
        WorldVector w = motion.orElseThrow().angularVelocityRadiansPerSecond();
        return Math.sqrt(w.x() * w.x() + w.y() * w.y() + w.z() * w.z());
    }

    private static BlockCell cellOf(ModelPoint feet) {
        return new BlockCell((int) Math.floor(feet.x()), (int) Math.floor(feet.y() + 0.01),
                (int) Math.floor(feet.z()));
    }

    /** A cell snapped to the grid's lower corner. */
    static BlockCell quantize(BlockCell cell) {
        return new BlockCell(Math.floorDiv(cell.x(), GRID) * GRID, cell.y(), Math.floorDiv(cell.z(), GRID) * GRID);
    }

    private static ModelPoint centre(BlockCell cell) {
        return new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    private static BlockCell min(BlockCell a, BlockCell b) {
        return new BlockCell(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
    }

    private static BlockCell max(BlockCell a, BlockCell b) {
        return new BlockCell(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        if (a == null || b == null) {
            return Double.POSITIVE_INFINITY;
        }
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private record Installation(ShipKey ship, ComponentKey core) {
    }

    private record Pattern(UUID person, long since) {
    }

    /** One installation's scan of one ship. */
    private static final class Scan {
        private final ShipKey target;
        private long since;
        private boolean tracking;
        private boolean jammed;
        private boolean shielded;
        private final Map<UUID, TrackState> tracks = new LinkedHashMap<>();
        private final Map<UUID, Integer> labels = new HashMap<>();
        private int nextLabel = 1;
        private Pattern pattern;

        private Scan(ShipKey target, long since) {
            this.target = target;
            this.since = since;
        }

        /** A person's number, stable while the scan lasts. */
        private int labelOf(UUID person) {
            return labels.computeIfAbsent(person, ignored -> nextLabel++);
        }

        private void loseAll() {
            for (TrackState track : tracks.values()) {
                track.lost = true;
            }
            pattern = null;
        }
    }

    /** One tracked person. */
    private static final class TrackState {
        private final UUID person;
        private final int label;
        private BlockCell cell = new BlockCell(0, 0, 0);
        private long measured;
        private long since;
        private boolean lost = true;
        private boolean scrambler;

        private TrackState(UUID person, int label) {
            this.person = person;
            this.label = label;
        }
    }
}
