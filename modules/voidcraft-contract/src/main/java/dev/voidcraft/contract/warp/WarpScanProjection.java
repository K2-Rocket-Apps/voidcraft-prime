package dev.voidcraft.contract.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0186: one player's warp scanner picture, {@code voidcraft:warp_scan}: their ship's scanner and every forming warp
 * field it reads, each already reduced to what that scanner's class may tell. Built per player on the server, so a
 * ship her stealth hides from them is not in it. A field is named by a handle local to the reading ship, never by a
 * ship key, and its place by a bearing and a range from her, never by a coordinate.
 *
 * @param status whether the ship has a scanner and, if so, whether it reads
 * @param grade the class of the scanner that reads (or, when every one is blind, the largest she carries)
 * @param rows what it reads, at most {@link #MAX_ROWS}, nearest first; empty unless {@link Status#READING}
 */
public record WarpScanProjection(Status status, Optional<ComponentGrade> grade, List<Row> rows, List<WakeRow> wakes,
        Optional<Intercept> intercept) {

    /** The most fields one picture carries. */
    public static final int MAX_ROWS = 16;
    /** The most wakes one picture carries. */
    public static final int MAX_WAKES = 16;
    /** The oldest a wake read is, ticks: a strategic scanner's 30 minutes. */
    public static final int MAX_WAKE_AGE_TICKS = 30 * 60 * 20;

    /** Whether a ship's warp scanner reads, and if not, why. New values go last. */
    public enum Status {
        /** She carries no warp scanner. */
        NO_SCANNER,
        /** Her scanner reads. */
        READING,
        /** Every scanner she carries is destroyed. */
        DESTROYED,
        /** Her scanners are below half their health, or knocked out. */
        DAMAGED,
        /** Her scanners are not served by her power. */
        UNPOWERED,
        /** Her own coils are over their heat limit and drown out any other field. */
        HOT
    }

    /**
     * One forming field, as its scanner's class may tell it. Every number a class may not read is
     * {@link WarpFieldReading#UNKNOWN}, every name blank, every choice empty.
     *
     * @param handle the field, local to the reading ship and stable while it is read; what INTERCEPT names
     * @param bearingDegrees which way she lies from the reading ship, 0 north (-Z), 90 east (+X), to 359
     * @param elevationDegrees how far above (positive) or below her, -90 to 90
     * @param rangeMetres how far she is, metres, to the nearest 100
     * @param band where her drive is, from a standard scanner up
     * @param chargePermille how full her field is, or unknown
     * @param spinningUp whether she is spinning up
     * @param coilClass her coils' class, from a capital scanner up
     * @param coils how many coils she carries, 0 when not read
     * @param fromName the system she leaves, blank when her lane is not read
     * @param toName the system at her lane's end, blank when it is not read
     * @param etaTicks how long until she arrives there, from a strategic scanner, or unknown
     * @param kind her drive, from a capital scanner up
     * @param setFactor the factor she will fly at, from a capital scanner up; 0 when not read
     * @param topFactor the highest her coils and core reach, from a capital scanner up; 0 when not read
     */
    public record Row(int handle, int bearingDegrees, int elevationDegrees, int rangeMetres,
            Optional<Warp.State> band, int chargePermille, boolean spinningUp, Optional<ComponentGrade> coilClass,
            int coils, String fromName, String toName, long etaTicks, Optional<Warp.Kind> kind, int setFactor,
            int topFactor) {
        public Row {
            if (handle < 1 || bearingDegrees < 0 || bearingDegrees > 359 || elevationDegrees < -90
                    || elevationDegrees > 90 || rangeMetres < 0 || rangeMetres > 1_000_000) {
                throw new IllegalArgumentException("invalid warp scan row");
            }
            // The reading's own rules, minus its keys (a client needs the names, never the catalog keys).
            new WarpFieldReading(band, chargePermille, spinningUp, coilClass, coils,
                    toName.isEmpty() ? Optional.empty() : Optional.of(PLACEHOLDER),
                    toName.isEmpty() ? Optional.empty() : Optional.of(PLACEHOLDER), fromName, toName, etaTicks, kind,
                    setFactor, topFactor);
        }

        /** A row whose factors were not read. */
        public Row(int handle, int bearingDegrees, int elevationDegrees, int rangeMetres, Optional<Warp.State> band,
                int chargePermille, boolean spinningUp, Optional<ComponentGrade> coilClass, int coils, String fromName,
                String toName, long etaTicks, Optional<Warp.Kind> kind) {
            this(handle, bearingDegrees, elevationDegrees, rangeMetres, band, chargePermille, spinningUp, coilClass,
                    coils, fromName, toName, etaTicks, kind, 0, 0);
        }

        /**
         * @param handle the field's handle
         * @param bearingDegrees which way she lies
         * @param elevationDegrees how far above or below
         * @param rangeMetres how far, metres, already rounded
         * @param reading what the scanner read of her
         * @return the row that carries exactly the reading
         */
        public static Row of(int handle, int bearingDegrees, int elevationDegrees, int rangeMetres,
                WarpFieldReading reading) {
            Objects.requireNonNull(reading, "reading");
            return new Row(handle, bearingDegrees, elevationDegrees, rangeMetres, reading.band(),
                    reading.chargePermille(), reading.spinningUp(), reading.coilClass(), reading.coils(),
                    reading.fromName(), reading.toName(), reading.etaTicks(), reading.kind(), reading.setFactor(),
                    reading.topFactor());
        }
    }

    /** Which end of her lane a wake marks. New values go last. */
    public enum WakeEnd {
        /** Where she went to warp. */
        DEPARTED,
        /** Where she came out. */
        ARRIVED
    }

    /**
     * One wake, read by a supercapital or strategic scanner: where a ship went to warp or came out of it.
     *
     * @param handle the wake, local to the reading ship and stable while it is read; its own count, not a field's
     * @param bearingDegrees which way it lies, 0 north (-Z), 90 east (+X), to 359
     * @param elevationDegrees how far above (positive) or below, -90 to 90
     * @param rangeMetres how far it is, metres, to the nearest 100
     * @param end which end of her lane it marks
     * @param otherName for a departure the system she went to, for an arrival the one she came from
     * @param ageTicks how long ago she left it, ticks
     * @param kind her drive
     */
    public record WakeRow(int handle, int bearingDegrees, int elevationDegrees, int rangeMetres, WakeEnd end,
            String otherName, int ageTicks, Warp.Kind kind) {
        public WakeRow {
            Objects.requireNonNull(end, "end");
            Objects.requireNonNull(otherName, "otherName");
            Objects.requireNonNull(kind, "kind");
            if (handle < 1 || bearingDegrees < 0 || bearingDegrees > 359 || elevationDegrees < -90
                    || elevationDegrees > 90 || rangeMetres < 0 || rangeMetres > 1_000_000 || ageTicks < 0
                    || ageTicks > MAX_WAKE_AGE_TICKS || otherName.isEmpty()
                    || otherName.length() > WarpFieldReading.NAME_LIMIT) {
                throw new IllegalArgumentException("invalid warp wake row");
            }
        }
    }

    /**
     * The answer to her crew's last INTERCEPT, shown for a minute (ADR-0186). Every figure comes from what their own
     * scanner disclosed of the other ship and from their own drive; her time is the earliest she could arrive unless a
     * strategic scanner read it exactly, so on a course with no {@link #stops() stops} a margin is at least what it
     * says.
     *
     * @param handle the field it named
     * @param refusal why it was refused, or {@link Warp.Refusal#NONE} when a course was planned and her warp armed
     * @param toName the end of the other ship's lane, blank when it was not read
     * @param yourArrivalTicks when you would arrive, from the press, ticks; 0 when refused before a course
     * @param herArrivalTicks when she would, from the press, ticks; 0 when refused before a course
     * @param marginTicks how much sooner you arrive (negative: later); 0 when refused before a course
     * @param exact whether her time was read exactly
     * @param stops how many times the course has her stop on the way and go on (each later warp of it, and any other
     *     leg), where her crew slow her and arm again, which nothing can time. With none, your time is what her drive
     *     takes going now at full power, and the margin is as sure as her time is. With any, your time is only the
     *     soonest you could arrive, and the margin is not a lead you are sure of: only when her time was read exactly
     *     and you arrive after her even so is it sure, and then you are at least that much later
     * @param slowFirst whether she was moving too fast for a bubble to form (over 40 m/s), so her crew must slow her
     *     before she can spin up. Her field charges meanwhile; your time assumes she is slowed before it is full, so
     *     it is only the soonest, as with a stop, and the margin is not a lead you are sure of. It is not a stop: the
     *     route has none for it
     */
    public record Intercept(int handle, Warp.Refusal refusal, String toName, long yourArrivalTicks,
            long herArrivalTicks, long marginTicks, boolean exact, int stops, boolean slowFirst) {
        /** The most stops an answer counts; a course with more says this many. */
        public static final int MAX_STOPS = 255;

        public Intercept {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(toName, "toName");
            if (handle < 1 || yourArrivalTicks < 0 || herArrivalTicks < 0
                    || toName.length() > WarpFieldReading.NAME_LIMIT || stops < 0 || stops > MAX_STOPS) {
                throw new IllegalArgumentException("invalid intercept answer");
            }
            if (slowFirst && refusal != Warp.Refusal.NONE) {
                throw new IllegalArgumentException("only a planned course is slowed for");
            }
        }

        /**
         * A course she need not slow for.
         *
         * @param handle the field it named
         * @param refusal why it was refused, or none
         * @param toName the end of her lane
         * @param yourArrivalTicks when you would arrive
         * @param herArrivalTicks when she would
         * @param marginTicks how much sooner you arrive
         * @param exact whether her time was read exactly
         * @param stops how many times she stops on the way
         */
        public Intercept(int handle, Warp.Refusal refusal, String toName, long yourArrivalTicks, long herArrivalTicks,
                long marginTicks, boolean exact, int stops) {
            this(handle, refusal, toName, yourArrivalTicks, herArrivalTicks, marginTicks, exact, stops, false);
        }

        /**
         * @return whether the margin is a lead you are sure of: a planned course arriving no later than her, with no
         *     stop on the way and nothing to slow for first. Only then may a screen show it as a lead
         */
        public boolean leadSure() {
            return refusal == Warp.Refusal.NONE && stops == 0 && !slowFirst && marginTicks >= 0;
        }

        /**
         * A course with no stops on the way.
         *
         * @param handle the field it named
         * @param refusal why it was refused, or none
         * @param toName the end of her lane
         * @param yourArrivalTicks when you would arrive
         * @param herArrivalTicks when she would
         * @param marginTicks how much sooner you arrive
         * @param exact whether her time was read exactly
         */
        public Intercept(int handle, Warp.Refusal refusal, String toName, long yourArrivalTicks, long herArrivalTicks,
                long marginTicks, boolean exact) {
            this(handle, refusal, toName, yourArrivalTicks, herArrivalTicks, marginTicks, exact, 0, false);
        }
    }

    private static final dev.voidcraft.model.celestial.CelestialKey PLACEHOLDER =
            new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "read");

    public WarpScanProjection {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(grade, "grade");
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        wakes = List.copyOf(Objects.requireNonNull(wakes, "wakes"));
        Objects.requireNonNull(intercept, "intercept");
        if (rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("a warp scan picture carries at most " + MAX_ROWS + " fields");
        }
        if (wakes.size() > MAX_WAKES) {
            throw new IllegalArgumentException("a warp scan picture carries at most " + MAX_WAKES + " wakes");
        }
        if (status != Status.READING && (!rows.isEmpty() || !wakes.isEmpty())) {
            throw new IllegalArgumentException("a scanner that does not read has nothing to show");
        }
        if (!wakes.isEmpty() && grade.map(g -> !g.atLeast(ComponentGrade.SUPERCAPITAL)).orElse(true)) {
            throw new IllegalArgumentException("only a supercapital or strategic scanner reads a wake");
        }
        if ((status == Status.NO_SCANNER) != grade.isEmpty()) {
            throw new IllegalArgumentException("a scanner has a class; no scanner has none");
        }
    }

    /**
     * A picture with no wakes.
     *
     * @param status whether the scanner reads
     * @param grade its class
     * @param rows the fields it reads
     */
    public WarpScanProjection(Status status, Optional<ComponentGrade> grade, List<Row> rows) {
        this(status, grade, rows, List.of(), Optional.empty());
    }

    /**
     * A picture with no INTERCEPT answer.
     *
     * @param status whether the scanner reads
     * @param grade its class
     * @param rows the fields it reads
     * @param wakes the wakes it reads
     */
    public WarpScanProjection(Status status, Optional<ComponentGrade> grade, List<Row> rows, List<WakeRow> wakes) {
        this(status, grade, rows, wakes, Optional.empty());
    }

    /** @return the picture of a ship with no warp scanner */
    public static WarpScanProjection none() {
        return new WarpScanProjection(Status.NO_SCANNER, Optional.empty(), List.of());
    }
}
