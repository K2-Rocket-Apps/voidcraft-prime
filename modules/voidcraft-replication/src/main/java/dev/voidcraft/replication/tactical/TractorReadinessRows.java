package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * A Tactical seat's tractor rows (Issue #276, tractor T4; ADR-0073): the hull's first
 * {@link TacticalReadinessProjection#MAXIMUM_TRACTORS} emitters in slot order, as the console's Tractor
 * page shows and commands them, how many more the hull has, and how many of those hold a hull.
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
     * One seat's rows.
     *
     * @param emitters every emitter aboard the seat's ship, in component-key order (slot order)
     * @param identify how this seat knows a held hull: its own contact token, or none
     * @return the rows, the omitted count, and how many of the omitted hold a hull
     */
    public static Rows of(List<TractorViews.Emitter> emitters, Function<ShipKey, SeatContacts.Sighting> identify) {
        Objects.requireNonNull(emitters, "emitters");
        Objects.requireNonNull(identify, "identify");
        List<TractorEmitterReadiness> rows = new ArrayList<>(TacticalReadinessProjection.MAXIMUM_TRACTORS);
        int holding = 0;
        for (TractorViews.Emitter emitter : emitters) {
            if (rows.size() < TacticalReadinessProjection.MAXIMUM_TRACTORS) {
                rows.add(rowOf(rows.size() + 1, emitter, identify));
            } else if (emitter.link().isPresent()) {
                // Counted, never named: the seat is not asked who an omitted beam holds.
                holding++;
            }
        }
        int omitted = Math.min(TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS, emitters.size() - rows.size());
        return new Rows(rows, omitted, Math.min(omitted, holding));
    }

    private static TractorEmitterReadiness rowOf(
            int slot, TractorViews.Emitter emitter, Function<ShipKey, SeatContacts.Sighting> identify) {
        Optional<TractorViews.Link> link = emitter.link();
        FireTargetRelation relation = FireTargetRelation.NONE;
        Optional<dev.voidcraft.model.sensor.ContactToken> contact = Optional.empty();
        if (link.isPresent()) {
            SeatContacts.Sighting sighting = Objects.requireNonNull(identify.apply(link.get().target()), "sighting");
            // A hull the seat knows nothing of is unidentified, never "no hull": the beam holds something.
            relation = sighting.relation() == FireTargetRelation.NONE ? FireTargetRelation.UNIDENTIFIED
                    : sighting.relation();
            contact = relation == FireTargetRelation.UNIDENTIFIED ? Optional.empty() : sighting.contact();
        }
        // The v3 row carries HOLD, PULL and PUSH in two bits; a TOW or DOCK link reads as held there.
        Optional<TractorMode> linkMode = link.map(TractorViews.Link::mode)
                .filter(mode -> mode != TractorMode.RELEASE)
                .map(mode -> mode == TractorMode.TOW || mode == TractorMode.DOCK ? TractorMode.HOLD : mode);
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
                emitter.lastFault());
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
     */
    public record Rows(List<TractorEmitterReadiness> rows, int omitted, int omittedHolding) {
        public Rows {
            Objects.requireNonNull(rows, "rows");
            rows = List.copyOf(rows);
        }
    }
}
