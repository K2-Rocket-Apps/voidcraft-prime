package dev.voidcraft.contract.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0193: what one crew's charting instruments have read ahead of their ship in warp, {@code voidcraft:warp_survey}
 * (master plan R10). Charts only: each place is a chart's key and the name the Helm calls it, never a coordinate,
 * never a ship, never a space object or a station's state, and never a feature the charts keep hidden. Built on the
 * server from her survey log and sent to the crew aboard her when it changes.
 *
 * @param survey her survey of the end of her lane, while she holds one
 * @param finds what her instruments raised ahead of her in warp, newest first, at most {@link #MAX_FINDS}
 * @param omittedFinds how many older finds were left out
 * @param asOfTick the server tick this picture was made at; a find's age is {@code asOfTick - tick} plus however long
 *     the client has held the picture
 * @param status why her charting instruments are or are not reading ahead now: while she is in warp her crew are told
 *     it even when she holds no survey (no scanner, unpowered, damaged, destroyed), and {@link SurveyAheadStatus#IDLE}
 *     when she is not
 */
public record WarpSurveyProjection(Optional<Toward> survey, List<Find> finds, int omittedFinds, long asOfTick,
        SurveyAheadStatus status) {

    /** The most finds one picture carries. */
    public static final int MAX_FINDS = 24;
    /** The most instruments one survey names: one of each charting kind. */
    public static final int MAX_INSTRUMENTS = 3;
    /** The most finds a ship keeps; what {@link #omittedFinds} cannot exceed. */
    public static final int MAX_OMITTED = 1 << 16;

    /** Nothing read ahead: what a player who is not aboard a ship with a survey is sent once. */
    public static final WarpSurveyProjection NONE =
            new WarpSurveyProjection(Optional.empty(), List.of(), 0, 0, SurveyAheadStatus.IDLE);

    /**
     * A charted place, by its chart key and the name the Helm calls it.
     *
     * @param key the chart's key
     * @param name what the Helm calls it, printable ASCII, at most {@link Destination#MAX_NAME_CHARS}
     */
    public record Place(CelestialKey key, String name) {
        /** Checks the parts. */
        public Place {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(name, "name");
            if (!key.isReplicable()) {
                throw new IllegalArgumentException("not a replicable key: " + key);
            }
            if (name.isEmpty() || name.length() > Destination.MAX_NAME_CHARS || !printable(name)) {
                throw new IllegalArgumentException("a place's name is 1 to " + Destination.MAX_NAME_CHARS
                        + " printable characters");
            }
        }
    }

    /**
     * Her survey of the end of her lane.
     *
     * @param lane the lane she flies
     * @param from the system at its other end
     * @param toward the system she flies toward, whose charts her instruments read
     * @param underway whether she is in warp on that lane now; false once she has arrived, dropped out or aborted,
     *     when what she read is kept and nothing more is read
     * @param instruments each kind of charting instrument's share, at most {@link #MAX_INSTRUMENTS}
     */
    public record Toward(CelestialKey lane, Place from, Place toward, boolean underway, List<Progress> instruments) {
        /** Checks the parts. */
        public Toward {
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(toward, "toward");
            instruments = List.copyOf(Objects.requireNonNull(instruments, "instruments"));
            if (!lane.isReplicable()) {
                throw new IllegalArgumentException("not a replicable key: " + lane);
            }
            if (instruments.size() > MAX_INSTRUMENTS) {
                throw new IllegalArgumentException("a survey names at most " + MAX_INSTRUMENTS + " instruments");
            }
            if (instruments.stream().map(Progress::instrument).distinct().count() != instruments.size()) {
                throw new IllegalArgumentException("a survey names each instrument once");
            }
        }
    }

    /**
     * One kind of charting instrument's share of the survey.
     *
     * @param instrument which kind: a planet, far planet or solar system scanner
     * @param grade the class that reads it
     * @param donePermille how much of what that class can read it has read, 0 to 1000
     * @param reading whether it reads now; false while it is unpowered, damaged, missing or she is not underway
     */
    public record Progress(SurveyInstrument instrument, ComponentGrade grade, int donePermille, boolean reading) {
        /** Checks the parts. */
        public Progress {
            Objects.requireNonNull(instrument, "instrument");
            Objects.requireNonNull(grade, "grade");
            if (!charting(instrument)) {
                throw new IllegalArgumentException("only a charting instrument surveys ahead: " + instrument);
            }
            if (donePermille < 0 || donePermille > 1000) {
                throw new IllegalArgumentException("done is 0 to 1000 permille");
            }
        }
    }

    /**
     * A chart her instruments raised ahead of her.
     *
     * @param destination the place
     * @param level what she knows of it now, at least {@link ChartLevel#CHARTED}
     * @param instrument which kind of instrument found it
     * @param grade its class
     * @param tick the server tick it was found at, never after {@link #asOfTick}
     * @param current whether it belongs to the survey she holds now (same lane, same end)
     */
    public record Find(Place destination, ChartLevel level, SurveyInstrument instrument, ComponentGrade grade,
            long tick, boolean current) {
        /** Checks the parts. */
        public Find {
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(instrument, "instrument");
            Objects.requireNonNull(grade, "grade");
            if (level == ChartLevel.UNCHARTED || !charting(instrument) || tick < 0) {
                throw new IllegalArgumentException("invalid chart find");
            }
        }
    }

    /** Checks the parts. */
    public WarpSurveyProjection {
        Objects.requireNonNull(survey, "survey");
        Objects.requireNonNull(status, "status");
        finds = List.copyOf(Objects.requireNonNull(finds, "finds"));
        if (finds.size() > MAX_FINDS) {
            throw new IllegalArgumentException("a survey picture carries at most " + MAX_FINDS + " finds");
        }
        if (omittedFinds < 0 || omittedFinds > MAX_OMITTED || asOfTick < 0) {
            throw new IllegalArgumentException("invalid survey picture");
        }
        for (Find find : finds) {
            if (find.tick() > asOfTick) {
                throw new IllegalArgumentException("a find is never after its picture");
            }
        }
        if (survey.isEmpty() && finds.stream().anyMatch(Find::current)) {
            throw new IllegalArgumentException("no find belongs to a survey she does not hold");
        }
    }

    /** @return whether it shows nothing: no survey, no find, and she is not in warp */
    public boolean isEmpty() {
        return survey.isEmpty() && finds.isEmpty() && omittedFinds == 0 && status == SurveyAheadStatus.IDLE;
    }

    /**
     * @param instrument a kind of instrument
     * @return whether it charts ahead in warp
     */
    public static boolean charting(SurveyInstrument instrument) {
        return instrument == SurveyInstrument.PLANET_SCANNER || instrument == SurveyInstrument.DEEP_PLANET_SCANNER
                || instrument == SurveyInstrument.STELLAR_SCANNER;
    }

    private static boolean printable(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                return false;
            }
        }
        return true;
    }
}
