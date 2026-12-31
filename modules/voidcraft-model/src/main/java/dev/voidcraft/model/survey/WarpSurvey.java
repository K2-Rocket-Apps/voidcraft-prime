package dev.voidcraft.model.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Objects;

/**
 * A ship's survey of the end of her lane while she is in warp (master plan R10): which lane and destination, and how
 * far each kind of instrument has got. Its clock is the lane itself: what she travelled along it while that kind of
 * instrument worked. It is kept through a drop-out, so a RESUME down the same lane goes on from where it was.
 *
 * @param lane the lane
 * @param toward the system at its end
 * @param startedTick when it began, on the server tick
 * @param lastReachedPermille how far along the lane she was at the last pass, or -1 before the first in this transit
 * @param tracks one a kind of instrument that has worked on it
 */
public record WarpSurvey(CelestialKey lane, CelestialKey toward, long startedTick, int lastReachedPermille,
        List<Track> tracks) {

    /** The most tracks: one each for the planet, far planet and solar system scanners. */
    public static final int MAX_TRACKS = 3;

    /**
     * One kind of instrument's share of the survey.
     *
     * @param instrument which kind
     * @param grade the class that led it last
     * @param travelledPermille the lane it has worked over, 0 to 1000
     */
    public record Track(SurveyInstrument instrument, ComponentGrade grade, int travelledPermille) {
        public Track {
            Objects.requireNonNull(instrument, "instrument");
            Objects.requireNonNull(grade, "grade");
            if (travelledPermille < 0 || travelledPermille > 1000) {
                throw new IllegalArgumentException("travelled must be 0 to 1000 permille, got " + travelledPermille);
            }
        }
    }

    public WarpSurvey {
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(toward, "toward");
        tracks = List.copyOf(Objects.requireNonNull(tracks, "tracks"));
        if (startedTick < 0 || lastReachedPermille < -1 || lastReachedPermille > 1000) {
            throw new IllegalArgumentException("invalid warp survey");
        }
        if (tracks.size() > MAX_TRACKS || tracks.stream().map(Track::instrument).distinct().count() != tracks.size()) {
            throw new IllegalArgumentException("at most one track a kind of instrument");
        }
    }
}
