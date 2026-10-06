package dev.voidcraft.replication.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.space.RegistryLoadReport;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.SectorTickResult;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.domain.space.SpaceTransitionPipeline;
import dev.voidcraft.domain.space.TransitionRecoveryReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0025 bound to a running server (Issue #37): the one object the space dimension's tick drives.
 *
 * <p>It owns the celestial registry, sector residency, per-observer interest, the sky projector and
 * the transition pipeline, and nothing else. The composition root feeds it authoritative positions
 * — each player in the space dimension and each hull there — and sends whatever
 * {@link #observe} returns. A client never supplies a position to it.
 *
 * <p><b>Omission is coalesced here, not in {@link SkyProjector}.</b> The projector returns
 * {@link SkyProjection#omitted()} on every call for an observer it cannot place, which is correct
 * for one call and wrong for a tick loop: a player past the envelope would be sent the same
 * omission twenty times a second. This class sends it once per change of state.
 *
 * <p>Single-threaded: server game thread only, like everything it owns (ADR-0002).
 */
public final class SpaceSkyService {

    /**
     * How often an unchanged sky is refreshed: every two seconds, so orbits keep moving.
     *
     * <p>This interval is what bounds the sky's <i>mean</i> bandwidth. A review found that at one
     * second the standard policy's worst case — 64 bodies at the longest keys, about 9.6 KB — was
     * more than ADR-0003 D5's whole S-Patrol mean budget of 8 KiB/s on its own. At two seconds it is
     * under 4.8 KB/s, and a real sky (two bodies, ~85 bytes) is ~42 B/s. Anything that changes the
     * sky sooner — a sector crossing, a registry change — is still sent at once.
     */
    public static final long REFRESH_INTERVAL_TICKS = 40L;

    /** How many sectors out an observer's interest reaches: ADR-0025 D6's standard radius. */
    public static final int INTEREST_RADIUS_SECTORS = 2;

    private final SectorLayout layout;
    private final CelestialRegistry registry;
    private final SectorActivity activity;
    private final SkyProjector projector;
    private final SpaceTransitionPipeline transitions;
    private final int radiusSectors;
    private final Set<ActorKey> observers = new LinkedHashSet<>();
    private final Set<ActorKey> omitted = new HashSet<>();
    private final Set<ShipKey> ships = new LinkedHashSet<>();
    private boolean booted;

    /**
     * What boot did.
     *
     * @param seeded whether the world had no space data and was given {@link SolSeed}
     * @param load what the registry admitted and quarantined
     * @param recovery which interrupted transitions were rolled back or settled
     */
    public record BootReport(boolean seeded, RegistryLoadReport load, TransitionRecoveryReport recovery) {

        public BootReport {
            Objects.requireNonNull(load, "load");
            Objects.requireNonNull(recovery, "recovery");
        }

        /**
         * Whether boot changed what the file should hold: a seed, a refusal or quarantine whose
         * fault a save should record, or a recovered transition. A clean load is not rewritten.
         *
         * @return whether the contents should be saved now
         */
        public boolean needsSave() {
            return seeded || !load.isClean() || recovery.resolved() > 0;
        }
    }

    /**
     * @param layout the sector lattice
     * @param sectors the residency caps and dormancy grace
     * @param lod the detail thresholds and projection cap
     * @param limits the registry caps
     * @param refreshIntervalTicks how often an unchanged sky is refreshed; positive
     * @param radiusSectors how far an observer's interest reaches
     * @param relocation the engine's hull relocation port
     */
    public SpaceSkyService(
            SectorLayout layout,
            SectorPolicy sectors,
            LodPolicy lod,
            RegistryLimits limits,
            long refreshIntervalTicks,
            int radiusSectors,
            ShipRelocationPort relocation) {
        this.layout = Objects.requireNonNull(layout, "layout");
        this.registry = new CelestialRegistry(Objects.requireNonNull(limits, "limits"));
        this.activity = new SectorActivity(layout, Objects.requireNonNull(sectors, "sectors"));
        this.projector = new SkyProjector(registry, activity,
                new SpaceInterestManager(registry, layout, Objects.requireNonNull(lod, "lod")),
                refreshIntervalTicks);
        this.transitions = new SpaceTransitionPipeline(layout, activity,
                Objects.requireNonNull(relocation, "relocation"),
                new BoundedCausalJournal(CausalJournalLimits.patrol()));
        if (radiusSectors < 0 || radiusSectors > layout.maxNeighbourhoodRadius()) {
            // Past the lattice's cap the projector would answer omitted() on every call, a path the
            // once-only omission below does not cover.
            throw new IllegalArgumentException("radiusSectors must be in [0, "
                    + layout.maxNeighbourhoodRadius() + "], got " + radiusSectors);
        }
        this.radiusSectors = radiusSectors;
    }

    /**
     * The production configuration. Relocation is {@link ShipRelocationPort#unsupported()}: the
     * qualified Valkyrien Skies release publishes no teleport contract (ADR-0001), so a commit
     * declines and a prepared transition stays rollback-able, exactly as ADR-0025 D7 specifies.
     *
     * @return a service over the standard lattice and policies
     */
    public static SpaceSkyService standard() {
        return new SpaceSkyService(SectorLayout.standard(), SectorPolicy.standard(), LodPolicy.standard(),
                RegistryLimits.standard(), REFRESH_INTERVAL_TICKS, INTEREST_RADIUS_SECTORS,
                ShipRelocationPort.unsupported());
    }

    /**
     * Load a world's space contents, or seed {@link SolSeed} when it has none, then recover any
     * transition that was interrupted.
     *
     * @param saved what the world save held, empty for a world that never saved space
     * @param tick the server tick
     * @return what was loaded, seeded and recovered
     * @throws IllegalStateException when called twice
     */
    public BootReport boot(Optional<SpaceContents> saved, TickStamp tick) {
        Objects.requireNonNull(saved, "saved");
        Objects.requireNonNull(tick, "tick");
        if (booted) {
            throw new IllegalStateException("space is already booted");
        }
        booted = true;
        SpaceContents contents = saved.orElseGet(SolSeed::contents);
        RegistryLoadReport load = registry.load(contents.systems(), contents.bodies());
        transitions.restore(contents.transitions(), tick);
        TransitionRecoveryReport recovery = transitions.recover(tick);
        transitions.pruneTerminal();
        return new BootReport(saved.isEmpty(), load, recovery);
    }

    /**
     * Place an observer at their authoritative position and return their sky if it needs sending.
     *
     * @param observer the player
     * @param at where the server holds them
     * @param tick the server tick
     * @return the sky to send, or empty when they are already up to date
     */
    public Optional<SkyProjection> observe(ActorKey observer, WorldPoint at, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        observers.add(observer);
        if (!activity.placeObserver(observer, at, tick).isAvailable()) {
            // Outside the envelope: hold no sector rather than the last one, and say so once.
            activity.removeObserver(observer, tick);
            projector.forget(observer);
            return omitted.add(observer) ? Optional.of(SkyProjection.omitted()) : Optional.empty();
        }
        omitted.remove(observer);
        return projector.project(observer, at, radiusSectors, tick.tick());
    }

    /**
     * An observer left the space dimension but is still connected. They are owed one omission, so
     * their client stops drawing a sky the server no longer sends; a client resets its sky only on
     * join and disconnect, and a review found a player teleported home still holding space's.
     *
     * @param observer the player
     * @param tick the server tick
     * @return the omission to send, or empty when they were not being observed
     */
    public Optional<SkyProjection> depart(ActorKey observer, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        if (!observers.contains(observer)) {
            return Optional.empty();
        }
        leave(observer, tick);
        return Optional.of(SkyProjection.omitted());
    }

    /**
     * An observer disconnected. Their next {@link #observe} is sent a full sky, which is what a
     * client that lost its state needs.
     *
     * @param observer the player
     * @param tick the server tick
     */
    public void leave(ActorKey observer, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(tick, "tick");
        observers.remove(observer);
        omitted.remove(observer);
        activity.removeObserver(observer, tick);
        projector.forget(observer);
    }

    /**
     * Record where a hull in the space dimension is. A hull outside the envelope holds no sector.
     *
     * @param ship the hull
     * @param at its world anchor
     * @param tick the server tick
     */
    public void trackShip(ShipKey ship, WorldPoint at, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        requireBooted();
        ships.add(ship);
        if (!activity.placeShip(ship, at, tick).isAvailable()) {
            activity.removeShip(ship, tick);
        }
    }

    /**
     * Release every tracked hull that is not in {@code present}: unloaded, destroyed, or moved out
     * of the space dimension.
     *
     * @param present the hulls still in the dimension this tick
     * @param tick the server tick
     */
    public void retainShips(Set<ShipKey> present, TickStamp tick) {
        Objects.requireNonNull(present, "present");
        Objects.requireNonNull(tick, "tick");
        for (ShipKey ship : List.copyOf(ships)) {
            if (!present.contains(ship)) {
                ships.remove(ship);
                activity.removeShip(ship, tick);
            }
        }
    }

    /**
     * Advance sector dormancy.
     *
     * @param tick the server tick
     * @return what activated, what went dormant, and whether a budget was exceeded
     */
    public SectorTickResult tick(TickStamp tick) {
        requireBooted();
        return activity.tick(tick);
    }

    /** @return what a world save should hold now */
    public SpaceContents contents() {
        requireBooted();
        // Refused systems and quarantined bodies are written back with the admitted ones: a save is
        // built from what the registry holds, and dropping them would delete an operator's content
        // on the first save after the load that refused it (ADR-0025 D8).
        List<SystemDescriptor> systems = new ArrayList<>(registry.systems());
        systems.addAll(registry.refusedSystems());
        List<CelestialBody> bodies = new ArrayList<>(registry.bodies());
        bodies.addAll(registry.quarantinedBodies());
        return new SpaceContents(systems, bodies, transitions.unsettled());
    }

    /**
     * @param observer a player
     * @return the sector the server holds them in, empty when they are outside the envelope or
     *     not observed
     */
    public Optional<SectorIndex> sectorOfObserver(ActorKey observer) {
        return activity.sectorOfObserver(observer);
    }

    /** @return how many players are observed */
    public int observers() {
        return observers.size();
    }

    /** @return how many hulls are tracked */
    public int trackedShips() {
        return ships.size();
    }

    /** @return how many sectors are active */
    public int activeSectors() {
        return activity.activeSectors().size();
    }

    /** @return the registry revision a sky is built from */
    public long registryRevision() {
        return registry.revision();
    }

    /** @return the lattice this service runs under, which a save must match */
    public SectorLayout layout() {
        return layout;
    }

    private void requireBooted() {
        if (!booted) {
            throw new IllegalStateException("space has not been booted");
        }
    }
}
