package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorCatchReadiness;
import dev.voidcraft.contract.tactical.TractorCycleReadiness;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.contract.tactical.TractorGroupReadiness;
import dev.voidcraft.contract.tactical.TractorShipReadiness;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * A Tactical seat's tractor rows (Issue #276, tractor T4; ADR-0073): the hull's first
 * {@link TacticalReadinessProjection#MAXIMUM_TACTICAL_TRACTORS} emitters for Tactical, or up to
 * {@link TacticalReadinessProjection#MAXIMUM_TRACTORS} for Operations, in slot order; the remainder
 * are counted along with how many of those hold a hull.
 *
 * <p>Pure: it reads the tractor system's own emitter views and the seat's own contact identity for a
 * held hull, and nothing else. A held hull's {@link ShipKey} goes in and never comes out: the row names it
 * by the seat's {@link SeatContacts.Sighting} — its own contact token, or unidentified — exactly as a
 * fire result names a struck ship (ADR-0067). Every figure is quantised to what the console shows, so a
 * beam settling at one hold length does not change the report a tick.
 */
public final class TractorReadinessRows {

    /** A hull with no tractor emitter: no rows, nothing omitted. */
    public static final Rows NONE = new Rows(List.of(), 0, 0);

    private TractorReadinessRows() {
    }

    /**
     * One seat's rows, for a seat whose engage keys would aim down the emitter's axis.
     *
     * @param emitters every emitter aboard the seat's ship, in component-key order (slot order)
     * @param identify how this seat knows a held hull: its own contact token, or none
     * @return the rows, the omitted count, and how many of the omitted hold a hull
     */
    public static Rows of(List<TractorViews.Emitter> emitters, Function<ShipKey, SeatContacts.Sighting> identify) {
        return of(emitters, identify, false, TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS);
    }

    /**
     * One seat's rows.
     *
     * @param emitters every emitter aboard the seat's ship, in component-key order (slot order)
     * @param identify how this seat knows a held hull: its own contact token, or none
     * @param aimsAtDesignation whether an engage key pressed at this seat now would aim at its designation:
     *     the server's own choice for the press, carried on every row (Issue #276's review)
     * @return the rows, the omitted count, and how many of the omitted hold a hull
     */
    public static Rows of(List<TractorViews.Emitter> emitters, Function<ShipKey, SeatContacts.Sighting> identify,
            boolean aimsAtDesignation) {
        return of(emitters, identify, aimsAtDesignation,
                TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS);
    }

    /** Operations can page through twelve rows; Tactical retains its original two-row budget. */
    public static Rows of(List<TractorViews.Emitter> emitters, Function<ShipKey, SeatContacts.Sighting> identify,
            boolean aimsAtDesignation, int maximumRows) {
        return of(emitters, identify, aimsAtDesignation, maximumRows, cell -> Optional.empty(),
                TractorShipReadiness.NONE);
    }

    /**
     * One seat's rows with tractor v2's cycle on each and the ship strip (readiness v6).
     *
     * @param emitters every emitter aboard the seat's ship, in component-key order (slot order)
     * @param identify how this seat knows a hull: its own contact token, or none
     * @param aimsAtDesignation whether an engage key pressed at this seat now would aim at its designation
     * @param maximumRows how many rows the seat is sent
     * @param cycles each emitter's own sample, by its cell; an emitter with none reads cold
     * @param strip the ship's level and catch list as this seat is shown them
     * @return the rows, the omitted counts and the strip
     */
    public static Rows of(List<TractorViews.Emitter> emitters, Function<ShipKey, SeatContacts.Sighting> identify,
            boolean aimsAtDesignation, int maximumRows,
            Function<BlockCell, Optional<TractorEmitterSample>> cycles,
            TractorShipReadiness strip) {
        Objects.requireNonNull(emitters, "emitters");
        Objects.requireNonNull(identify, "identify");
        Objects.requireNonNull(cycles, "cycles");
        Objects.requireNonNull(strip, "strip");
        if (maximumRows < 1 || maximumRows > TacticalReadinessProjection.MAXIMUM_TRACTORS) {
            throw new IllegalArgumentException("unsupported tractor readiness row limit");
        }
        List<TractorEmitterReadiness> rows = new ArrayList<>(maximumRows);
        int holding = 0;
        for (TractorViews.Emitter emitter : emitters) {
            if (rows.size() < maximumRows) {
                rows.add(rowOf(rows.size() + 1, emitter, identify, aimsAtDesignation)
                        .withCycle(cycles.apply(emitter.cell()).map(TractorCycleReadiness::of)
                                .orElse(TractorCycleReadiness.COLD)));
            } else if (emitter.link().isPresent()) {
                // Counted, never named: the seat is not asked who an omitted beam holds.
                holding++;
            }
        }
        int omitted = Math.min(TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS, emitters.size() - rows.size());
        return new Rows(rows, omitted, Math.min(omitted, holding), strip);
    }

    /**
     * The ship strip for one seat: her level, and each listed ship named only as this seat knows her.
     *
     * @param level her automatic level
     * @param catches her auto catch list, in list order
     * @param identify how this seat knows a ship
     * @return the strip
     */
    public static TractorShipReadiness stripOf(TractorAutoLevel level,
            List<TractorViews.Catch> catches, Function<ShipKey, SeatContacts.Sighting> identify) {
        return stripOf(level, catches, List.of(), identify);
    }

    /**
     * The ship strip with her groups' rows (readiness v7): each group's hull as this seat knows her, its force and
     * need in kilonewtons and its sync.
     *
     * @param level her automatic level
     * @param catches her auto catch list, in list order
     * @param groups her groups, by number
     * @param identify how this seat knows a ship
     * @return the strip
     */
    public static TractorShipReadiness stripOf(TractorAutoLevel level, List<TractorViews.Catch> catches,
            List<TractorViews.Group> groups, Function<ShipKey, SeatContacts.Sighting> identify) {
        Objects.requireNonNull(groups, "groups");
        TractorShipReadiness listed = catchStrip(level, catches, identify);
        List<TractorGroupReadiness> rows = new ArrayList<>(Math.min(groups.size(),
                TractorGroupReadiness.MAXIMUM_GROUPS));
        for (TractorViews.Group group : groups) {
            if (rows.size() == TractorGroupReadiness.MAXIMUM_GROUPS) {
                break;
            }
            if (group.id() < 1 || group.id() > 255) {
                continue;
            }
            SeatContacts.Sighting sighting = Objects.requireNonNull(identify.apply(group.target()), "sighting");
            FireTargetRelation relation = sighting.relation() == FireTargetRelation.NONE
                    ? FireTargetRelation.UNIDENTIFIED : sighting.relation();
            Optional<ContactToken> contact =
                    relation == FireTargetRelation.UNIDENTIFIED ? Optional.empty() : sighting.contact();
            rows.add(new TractorGroupReadiness(group.id(), relation, contact,
                    TractorGroupReadiness.kilonewtonsOf(group.forceNewtons()),
                    TractorGroupReadiness.kilonewtonsOf(group.needNewtons()),
                    Math.min(group.syncTicks(), TractorGroupReadiness.MAXIMUM_SYNC_TICKS)));
        }
        return new TractorShipReadiness(listed.level(), listed.catches(), rows);
    }

    private static TractorShipReadiness catchStrip(TractorAutoLevel level,
            List<TractorViews.Catch> catches, Function<ShipKey, SeatContacts.Sighting> identify) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(catches, "catches");
        Objects.requireNonNull(identify, "identify");
        List<TractorCatchReadiness> listed = new ArrayList<>(catches.size());
        for (TractorViews.Catch entry : catches) {
            if (listed.size() == TractorShipSettings.MAXIMUM_CATCHES) {
                break;
            }
            SeatContacts.Sighting sighting = Objects.requireNonNull(identify.apply(entry.target()), "sighting");
            FireTargetRelation relation = sighting.relation() == FireTargetRelation.NONE
                    ? FireTargetRelation.UNIDENTIFIED : sighting.relation();
            Optional<ContactToken> contact =
                    relation == FireTargetRelation.UNIDENTIFIED ? Optional.empty() : sighting.contact();
            listed.add(new TractorCatchReadiness(listed.size() + 1, entry.mode(), entry.state(), relation, contact,
                    entry.lastRefusal()));
        }
        return new TractorShipReadiness(level, listed);
    }

    private static TractorEmitterReadiness rowOf(int slot, TractorViews.Emitter emitter,
            Function<ShipKey, SeatContacts.Sighting> identify, boolean aimsAtDesignation) {
        Optional<TractorViews.Link> link = emitter.link();
        FireTargetRelation relation = FireTargetRelation.NONE;
        Optional<ContactToken> contact = Optional.empty();
        if (link.isPresent()) {
            SeatContacts.Sighting sighting = Objects.requireNonNull(identify.apply(link.get().target()), "sighting");
            // A hull the seat knows nothing of is unidentified, never "no hull": the beam holds something.
            relation = sighting.relation() == FireTargetRelation.NONE ? FireTargetRelation.UNIDENTIFIED
                    : sighting.relation();
            contact = relation == FireTargetRelation.UNIDENTIFIED ? Optional.empty() : sighting.contact();
        }
        Optional<TractorMode> linkMode = link.map(TractorViews.Link::mode)
                .filter(mode -> mode != TractorMode.RELEASE);
        if (link.isPresent() && linkMode.isEmpty()) {
            // A link the crew just released is still in the table until the commit ends it; it reads as held
            // until then, by the mode it was held in, and never as RELEASE.
            linkMode = Optional.of(TractorMode.HOLD);
        }
        return new TractorEmitterReadiness(
                slot,
                gradeOf(emitter.grade()),
                emitter.state() != ComponentOperatingState.INOPERATIVE
                        && emitter.state() != ComponentOperatingState.DESTROYED,
                emitter.pendingMode().filter(TractorMode::engages).isPresent(),
                linkMode,
                TractorEmitterReadiness.quantiseStrength(emitter.strengthPermille()),
                powerOf(emitter.demandWatts(), emitter.servedWatts()),
                emitter.alarm(),
                relation,
                contact,
                link.map(held -> TractorEmitterReadiness.quantiseMetres(held.beamLength())).orElse(0),
                link.map(held -> TractorEmitterReadiness.quantiseStrain(held.strainLimit() <= 0.0 ? 1.0
                        : held.strain() / held.strainLimit())).orElse(0),
                emitter.lastFault(),
                aimsAtDesignation,
                towMetresOf(emitter, linkMode),
                linkMode.orElse(null) == TractorMode.DOCK
                        && link.flatMap(TractorViews.Link::dock).map(TractorViews.Dock::docked).orElse(false));
    }

    /**
     * The row's length figure (ADR-0081): a TOW beam's tether as it is now; a DOCK beam's distance still to go, rounded
     * up; otherwise the crew's tow length setting, which a TOW would use.
     */
    static int towMetresOf(TractorViews.Emitter emitter, Optional<TractorMode> linkMode) {
        Optional<TractorViews.Link> link = emitter.link();
        if (linkMode.orElse(null) == TractorMode.TOW) {
            // The tether as it is now, reeling toward the crew's setting.
            return TractorEmitterReadiness.quantiseMetres(link.orElseThrow().holdLength());
        }
        if (linkMode.orElse(null) == TractorMode.DOCK) {
            return link.flatMap(TractorViews.Link::dock)
                    .map(dock -> TractorEmitterReadiness.quantiseRemaining(dock.distanceMetres())).orElse(0);
        }
        return TractorEmitterReadiness.quantiseMetres(emitter.towLengthSetting());
    }

    /** The tractor tuning names its class as a word; the wire carries the class itself. */
    static ComponentGrade gradeOf(String grade) {
        for (ComponentGrade candidate : ComponentGrade.values()) {
            if (candidate.name().equalsIgnoreCase(grade)) {
                return candidate;
            }
        }
        return ComponentGrade.STANDARD;
    }

    /** What the allocation did for the emitter on the reporting tick, in the words every row uses. */
    static PowerFeed powerOf(int demandWatts, int servedWatts) {
        if (demandWatts <= 0) {
            return PowerFeed.IDLE;
        }
        if (servedWatts <= 0) {
            return PowerFeed.UNFED;
        }
        return servedWatts >= demandWatts ? PowerFeed.FED : PowerFeed.SHORT;
    }

    /**
     * One seat's rows and how many emitters they left out.
     *
     * @param rows the first emitters, slots 1 up
     * @param omitted emitters beyond them
     * @param omittedHolding how many of those hold a hull
     * @param strip the ship's level and catch list, or {@link TractorShipReadiness#NONE} for a seat not shown it
     */
    public record Rows(List<TractorEmitterReadiness> rows, int omitted, int omittedHolding,
            TractorShipReadiness strip) {
        public Rows {
            Objects.requireNonNull(rows, "rows");
            Objects.requireNonNull(strip, "strip");
            rows = List.copyOf(rows);
        }

        /**
         * Rows with no ship strip.
         *
         * @param rows the first emitters, slots 1 up
         * @param omitted emitters beyond them
         * @param omittedHolding how many of those hold a hull
         */
        public Rows(List<TractorEmitterReadiness> rows, int omitted, int omittedHolding) {
            this(rows, omitted, omittedHolding, TractorShipReadiness.NONE);
        }
    }
}
