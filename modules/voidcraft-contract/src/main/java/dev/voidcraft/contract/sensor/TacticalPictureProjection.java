package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What a ship's main viewscreen shows of the Tactical station's picture: ADR-0065's bridge tactical
 * picture.
 *
 * <p>It is the Tactical seat's own Science report — its contacts under its own tokens, its own scan
 * progress, its own designation and solution, its own locks and its own interference band — with the
 * one section a screen does not show removed: the point-defense array readout, which is gated to the
 * {@code WEAPONS} command domain and is a console control, not a picture. Nothing is added and nothing
 * is re-derived: every value is one the Tactical seat was already sent, under the same token, so the
 * Tactical console and the viewscreen cannot disagree about which contact is designated or locked,
 * how good the lock is, where the contact is believed to be, or what it is believed to be.
 *
 * <p>An unmanned bridge — no Tactical seat open on the ship — publishes {@link #UNMANNED}: no picture
 * at all, which a viewscreen shows as "Tactical unmanned" rather than as an empty sky, because an
 * empty sky would be a claim that sensors see nothing.
 *
 * @param manned whether a Tactical seat on this ship is the picture's source
 * @param picture the Tactical seat's report, stripped of its point-defense section; empty when not
 *     {@code manned}
 */
public record TacticalPictureProjection(boolean manned, ScienceProjection picture) {

    /**
     * How near an occupied command chair a crew member stands to be sent this picture through it (plan §6.5, D14;
     * ADR-0127 Amendment 2): six metres, the projections' own size. The server decides readers by it and a bystander's
     * client draws the chair from it, so both read this one constant.
     */
    public static final double CHAIR_READ_RADIUS_METRES = 6.0;

    /** The report of a seat that holds nothing, as a picture: what an unmanned bridge carries. */
    public static final ScienceProjection EMPTY_PICTURE = new ScienceProjection(
            KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(), InterferenceBand.NONE,
            Optional.empty());

    /** No Tactical seat is open on the ship. */
    public static final TacticalPictureProjection UNMANNED = new TacticalPictureProjection(false, EMPTY_PICTURE);

    public TacticalPictureProjection {
        Objects.requireNonNull(picture, "picture");
        if (picture.pointDefense().isPresent()) {
            throw new IllegalArgumentException("a tactical picture never carries the point-defense readout");
        }
        if (!manned && !picture.equals(EMPTY_PICTURE)) {
            throw new IllegalArgumentException("an unmanned bridge has no picture to show");
        }
    }

    /**
     * The picture a Tactical seat's own report puts on the ship's screens.
     *
     * @param tacticalSeatReport the report the Tactical seat itself was built this tick
     * @return that report, without its point-defense section
     */
    public static TacticalPictureProjection of(ScienceProjection tacticalSeatReport) {
        Objects.requireNonNull(tacticalSeatReport, "tacticalSeatReport");
        return new TacticalPictureProjection(true, new ScienceProjection(
                tacticalSeatReport.knowledge(),
                tacticalSeatReport.progress(),
                tacticalSeatReport.solution(),
                tacticalSeatReport.locks(),
                tacticalSeatReport.interference(),
                Optional.empty()));
    }
}
