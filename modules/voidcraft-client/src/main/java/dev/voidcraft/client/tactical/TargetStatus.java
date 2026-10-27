package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.LeadSolution;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Issue D's one answer to "what have I designated, what have I locked, and how is it going", decided
 * once from one picture and shown the same way everywhere: the Tactical console's target read-out, the
 * main viewscreen's status strip and the full-screen viewscreen.
 *
 * <p><b>Selected is designated.</b> Pressing Next target asks the server to designate the next contact;
 * there is no client-side selection cursor that could disagree with what the server designated. So the
 * contact this read-out calls the target is {@code solution.contact} — the seat's own designation — and
 * the lock it reports is the lock on that same token. The overlay's emphasised bracket, the plot's
 * selection ring and this read-out all read the same field of the same report.
 *
 * <p><b>Nothing new is known here.</b> Every value is a disclosed field of the picture or a function of
 * one: the relation word only when {@code IFF_RELATION} was disclosed, a range in metres only when a
 * believed position was (else the disclosed band), a bearing in degrees only when a believed position
 * was — rounded to a step no finer than the fix allows at that range — else the disclosed sector, and a
 * closing rate only when position, velocity and the viewer's own velocity are all known. The lock's
 * state, progress, quality and reason are the lock component's own readout of the published lock.
 *
 * @param source where the picture came from, or why there is none
 * @param target the designated contact's token
 * @param targetHeld whether the designated contact is still in the disclosed set
 * @param relation the designated contact's disclosed relation; empty is unknown
 * @param lock the lock on the designated contact, as the lock component reads it
 * @param otherLocks live locks on other contacts
 * @param contactsHeld contacts the picture holds
 * @param rangeMetres the distance to the believed position, when there is one, rounded to a step no finer than
 *     its error ({@link #roundedRange})
 * @param rangeBand the disclosed range band as {@code [bucket, count]}, when there is no position
 * @param bearingDegrees the compass bearing to the believed position, rounded to {@code bearingStep}
 * @param bearingStep the step the bearing is rounded to, in degrees
 * @param bearingSector the disclosed bearing sector {@code [from, to]}, when there is no position
 * @param closingMetresPerSecond the closing rate, when it is known
 */
public record TargetStatus(
        Source source,
        Optional<ContactToken> target,
        boolean targetHeld,
        Optional<IffRelation> relation,
        Optional<Readout> lock,
        int otherLocks,
        int contactsHeld,
        OptionalDouble rangeMetres,
        Optional<int[]> rangeBand,
        OptionalDouble bearingDegrees,
        int bearingStep,
        Optional<int[]> bearingSector,
        OptionalDouble closingMetresPerSecond) {

    /** Where a read-out's picture comes from. */
    public enum Source {

        /** Nothing has arrived. */
        NO_PICTURE,

        /** The ship's bridge has no Tactical seat, so its screens have no picture to show. */
        UNMANNED,

        /** A picture. */
        PICTURE
    }

    /** The bearing steps a read-out may round to, finest first. */
    static final int[] BEARING_STEPS = {1, 5, 10, 15, 30, 45, 90};

    /** The range steps a read-out may round to, finest first, in metres. */
    static final int[] RANGE_STEPS = {10, 20, 50, 100, 200, 500, 1000};

    public TargetStatus {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(lock, "lock");
        Objects.requireNonNull(rangeMetres, "rangeMetres");
        Objects.requireNonNull(rangeBand, "rangeBand");
        Objects.requireNonNull(bearingDegrees, "bearingDegrees");
        Objects.requireNonNull(bearingSector, "bearingSector");
        Objects.requireNonNull(closingMetresPerSecond, "closingMetresPerSecond");
    }

    /** The read-out when nothing has arrived. */
    public static final TargetStatus NO_PICTURE = empty(Source.NO_PICTURE);

    /** The read-out of an unmanned bridge. */
    public static final TargetStatus UNMANNED = empty(Source.UNMANNED);

    private static TargetStatus empty(Source source) {
        return new TargetStatus(source, Optional.empty(), false, Optional.empty(), Optional.empty(), 0, 0,
                OptionalDouble.empty(), Optional.empty(), OptionalDouble.empty(), 0, Optional.empty(),
                OptionalDouble.empty());
    }

    /**
     * Where a read-out is seen from: an eye in world space and, when known, how fast it is moving. The
     * range, bearing and closing rate are measured from here, which is why the Tactical console and a
     * viewscreen may show the same target at slightly different ranges: one is measured from the
     * operator's eye, the other from the hull camera.
     *
     * @param eyeX metres east
     * @param eyeY metres up
     * @param eyeZ metres south
     * @param velocityKnown whether the velocity below means anything
     * @param velocityX metres per second east
     * @param velocityY metres per second up
     * @param velocityZ metres per second south
     */
    public record Viewpoint(
            double eyeX, double eyeY, double eyeZ,
            boolean velocityKnown, double velocityX, double velocityY, double velocityZ) {
    }

    /**
     * Decides the read-out.
     *
     * @param picture the picture, empty when none has arrived
     * @param locks the picture's locks as the lock component read them
     * @param viewpoint where it is seen from, empty when unknown (no range, bearing or closing rate in
     *     degrees or metres then; the disclosed band and sector still show)
     * @param reportHeldTicks client ticks since the picture arrived
     * @return the read-out
     */
    public static TargetStatus of(
            Optional<ScienceProjection> picture, List<Readout> locks, Optional<Viewpoint> viewpoint,
            int reportHeldTicks) {
        Objects.requireNonNull(picture, "picture");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (picture.isEmpty()) {
            return NO_PICTURE;
        }
        ScienceProjection report = picture.get();
        int held = report.knowledge().contacts().size();
        Optional<ContactToken> target = report.solution().map(TargetSolutionProjection::contact);
        Optional<Readout> targetLock = target.flatMap(token ->
                locks.stream().filter(lock -> lock.contact().equals(token)).findFirst());
        int others = (int) locks.stream()
                .filter(lock -> lock.state() != LockState.RELEASED)
                .filter(lock -> target.map(token -> !token.equals(lock.contact())).orElse(true))
                .count();
        if (target.isEmpty()) {
            return new TargetStatus(Source.PICTURE, Optional.empty(), false, Optional.empty(), Optional.empty(),
                    others, held, OptionalDouble.empty(), Optional.empty(), OptionalDouble.empty(), 0,
                    Optional.empty(), OptionalDouble.empty());
        }
        Optional<OverlayContact> contact = OverlayContacts.of(report).contacts().stream()
                .filter(candidate -> candidate.token().equals(target.get()))
                .findFirst();
        if (contact.isEmpty()) {
            return new TargetStatus(Source.PICTURE, target, false, Optional.empty(), targetLock, others, held,
                    OptionalDouble.empty(), Optional.empty(), OptionalDouble.empty(), 0, Optional.empty(),
                    OptionalDouble.empty());
        }
        OverlayContact known = contact.get();
        OptionalDouble range = OptionalDouble.empty();
        OptionalDouble bearing = OptionalDouble.empty();
        OptionalDouble closing = OptionalDouble.empty();
        int step = 0;
        if (known.positioned() && viewpoint.isPresent()) {
            Viewpoint eye = viewpoint.get();
            int carry = TacticalOverlay.carryTicks(known, reportHeldTicks);
            double dx = LeadSolution.extrapolated(known.positionX(), known.velocityX(), carry) - eye.eyeX();
            double dy = LeadSolution.extrapolated(known.positionY(), known.velocityY(), carry) - eye.eyeY();
            double dz = LeadSolution.extrapolated(known.positionZ(), known.velocityZ(), carry) - eye.eyeZ();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            // Rounded to a step no finer than the fix's own error, as the bearing is: a loose fix is not told to the
            // ten metres.
            range = OptionalDouble.of(roundedRange(distance, TacticalOverlay.errorRadiusMetres(known)));
            if (Math.hypot(dx, dz) > 1e-6) {
                step = bearingStep(TacticalOverlay.errorRadiusMetres(known), Math.hypot(dx, dz));
                double degrees = Math.toDegrees(Math.atan2(dx, -dz));
                double rounded = Math.round(degrees / step) * (double) step;
                bearing = OptionalDouble.of(((rounded % 360.0) + 360.0) % 360.0);
            }
            if (known.velocityKnown() && eye.velocityKnown() && distance > 0.0) {
                double rx = known.velocityX() - eye.velocityX();
                double ry = known.velocityY() - eye.velocityY();
                double rz = known.velocityZ() - eye.velocityZ();
                closing = OptionalDouble.of(-(rx * dx + ry * dy + rz * dz) / distance);
            }
        }
        Optional<int[]> band = known.ranged() && range.isEmpty()
                ? Optional.of(new int[] {known.rangeBucket(), known.rangeBucketCount()})
                : Optional.empty();
        Optional<int[]> sector = known.bearing() && bearing.isEmpty()
                ? Optional.of(new int[] {(int) Math.floor(known.bearingFromDegrees()),
                        (int) Math.ceil(known.bearingToDegrees())})
                : Optional.empty();
        return new TargetStatus(Source.PICTURE, target, true, known.relation(), targetLock, others, held, range,
                band, bearing, step, sector, closing);
    }

    /**
     * The coarsest honest bearing step: the finest of {@link #BEARING_STEPS} no finer than the angle the
     * believed position's own error subtends at this range.
     *
     * @param errorMetres the believed position's error radius
     * @param horizontalMetres the horizontal distance to it
     * @return degrees
     */
    static int bearingStep(double errorMetres, double horizontalMetres) {
        double uncertainty = Math.toDegrees(Math.atan2(errorMetres, horizontalMetres));
        for (int step : BEARING_STEPS) {
            if (step >= uncertainty) {
                return step;
            }
        }
        return BEARING_STEPS[BEARING_STEPS.length - 1];
    }

    /**
     * A believed distance rounded to the finest of {@link #RANGE_STEPS} no finer than the believed position's own
     * error, so a range is never shown more exactly than the fix it comes from.
     *
     * @param metres the distance to the believed position
     * @param errorMetres that position's error radius
     * @return the distance, rounded
     */
    static double roundedRange(double metres, double errorMetres) {
        int step = RANGE_STEPS[RANGE_STEPS.length - 1];
        for (int candidate : RANGE_STEPS) {
            if (candidate >= errorMetres) {
                step = candidate;
                break;
            }
        }
        return Math.round(metres / step) * (double) step;
    }

    /**
     * The full read-out: what is designated, the lock on it, where it is, and why a lock is not
     * holding. The Tactical console and the full-screen viewscreen show these lines.
     *
     * @return one to five lines: the target, its lock, where it is, why the lock is not holding, and the
     *     locks held on other contacts
     */
    public List<ConsoleText> lines() {
        List<ConsoleText> lines = new ArrayList<>(4);
        switch (source) {
            case NO_PICTURE -> {
                lines.add(ConsoleText.of(Keys.NO_PICTURE));
                return lines;
            }
            case UNMANNED -> {
                lines.add(ConsoleText.of(Keys.UNMANNED));
                return lines;
            }
            default -> {
            }
        }
        if (target.isEmpty()) {
            lines.add(contactsHeld == 0
                    ? ConsoleText.of(Keys.NO_TARGET_EMPTY)
                    : ConsoleText.of(Keys.NO_TARGET_HELD, contactsHeld));
        } else if (!targetHeld) {
            lines.add(ConsoleText.of(Keys.TARGET_LOST, label()));
        } else {
            lines.add(ConsoleText.of(Keys.TARGET, label(),
                    ConsoleText.of(OverlayKeys.relationKey(relation.orElse(null)))));
        }
        if (target.isPresent()) {
            lines.add(lockLine());
            geometry().ifPresent(lines::add);
            lock.filter(Readout::causeVisible)
                    .ifPresent(readout -> lines.add(ConsoleText.of(Keys.REASON, ConsoleText.of(readout.causeKey()))));
        }
        if (otherLocks > 0) {
            lines.add(ConsoleText.of(Keys.OTHER_LOCKS, otherLocks));
        }
        return lines;
    }

    /**
     * The one-line read-out a viewscreen's status strip shows.
     *
     * @return the line
     */
    public ConsoleText compact() {
        return switch (source) {
            case NO_PICTURE -> ConsoleText.of(Keys.NO_PICTURE);
            case UNMANNED -> ConsoleText.of(Keys.UNMANNED);
            case PICTURE -> {
                if (target.isEmpty()) {
                    yield ConsoleText.of(Keys.NO_TARGET);
                }
                if (!targetHeld) {
                    yield ConsoleText.of(Keys.TARGET_LOST, label());
                }
                yield ConsoleText.of(Keys.COMPACT, label(),
                        ConsoleText.of(OverlayKeys.relationShortKey(relation.orElse(null))),
                        lockShort(), geometry().orElse(ConsoleText.of(Keys.EMPTY)));
            }
        };
    }

    /**
     * The one-line read-out in the forms a narrow strip chooses from, fullest first (ADR-0078): the whole
     * line, then without the closing rate, then without the bearing as well, then without the geometry at
     * all. The designated contact, its relation and its lock are in every form — they are what the line is
     * for — so a strip that has to shorten it drops the least important trailing fields first. A read-out
     * with no target has one form.
     *
     * @return one to four forms, the first equal to {@link #compact()}
     */
    public List<ConsoleText> compactForms() {
        if (source != Source.PICTURE || target.isEmpty() || !targetHeld) {
            return List.of(compact());
        }
        ConsoleText relationText = ConsoleText.of(OverlayKeys.relationShortKey(relation.orElse(null)));
        ConsoleText lockText = lockShort();
        List<Object> parts = geometry().orElseThrow().args();
        ConsoleText empty = ConsoleText.of(Keys.EMPTY);
        return List.of(
                compact(),
                ConsoleText.of(Keys.COMPACT, label(), relationText, lockText,
                        ConsoleText.of(Keys.GEOMETRY, parts.get(0), parts.get(1), empty)),
                ConsoleText.of(Keys.COMPACT, label(), relationText, lockText,
                        ConsoleText.of(Keys.GEOMETRY, parts.get(0), empty, empty)),
                ConsoleText.of(Keys.COMPACT_SHORT, label(), relationText, lockText));
    }

    private ConsoleText label() {
        return ConsoleText.of(OverlayKeys.LABEL_SELECTED, target.orElseThrow().value());
    }

    private ConsoleText lockLine() {
        if (lock.isEmpty() || lock.get().state() == LockState.RELEASED) {
            return ConsoleText.of(Keys.LOCK_NONE);
        }
        Readout readout = lock.get();
        ConsoleText state = ConsoleText.of(readout.stateKey());
        if (readout.state() == LockState.ACQUIRING) {
            return ConsoleText.of(Keys.LOCK_ACQUIRING, state, readout.progressPermille() / 10);
        }
        if (readout.qualityVisible()) {
            return ConsoleText.of(Keys.LOCK_QUALITY, state, readout.qualityPercent(),
                    ConsoleText.of(readout.qualityKey()));
        }
        return ConsoleText.of(Keys.LOCK_STATE, state);
    }

    private ConsoleText lockShort() {
        if (lock.isEmpty() || lock.get().state() == LockState.RELEASED) {
            return ConsoleText.of(Keys.LOCK_SHORT_NONE);
        }
        Readout readout = lock.get();
        ConsoleText state = ConsoleText.of(readout.stateKey());
        if (readout.state() == LockState.ACQUIRING) {
            return ConsoleText.of(Keys.LOCK_SHORT_PERCENT, state, readout.progressPermille() / 10);
        }
        if (readout.qualityVisible()) {
            return ConsoleText.of(Keys.LOCK_SHORT_PERCENT, state, readout.qualityPercent());
        }
        return state;
    }

    private Optional<ConsoleText> geometry() {
        Object[] parts = new Object[3];
        if (rangeMetres.isPresent()) {
            parts[0] = rangeText(rangeMetres.getAsDouble());
        } else if (rangeBand.isPresent()) {
            parts[0] = ConsoleText.of(OverlayKeys.RANGE_BAND, rangeBand.get()[0] + 1, rangeBand.get()[1]);
        } else {
            parts[0] = ConsoleText.of(Keys.RANGE_UNKNOWN);
        }
        if (bearingDegrees.isPresent()) {
            parts[1] = ConsoleText.of(Keys.BEARING, Math.round(bearingDegrees.getAsDouble()) % 360);
        } else if (bearingSector.isPresent()) {
            parts[1] = ConsoleText.of(Keys.BEARING_SECTOR, bearingSector.get()[0], bearingSector.get()[1]);
        } else {
            parts[1] = ConsoleText.of(Keys.BEARING_UNKNOWN);
        }
        if (closingMetresPerSecond.isPresent()) {
            long rate = Math.round(closingMetresPerSecond.getAsDouble());
            // Under half a metre a second either way the range is steady, never "opening 0".
            parts[2] = rate == 0L ? ConsoleText.of(OverlayKeys.TAG_STEADY)
                    : ConsoleText.of(rate > 0 ? Keys.CLOSING_IN : Keys.CLOSING_OUT, rate);
        } else {
            parts[2] = ConsoleText.of(Keys.EMPTY);
        }
        return Optional.of(ConsoleText.of(Keys.GEOMETRY, parts));
    }

    /**
     * A believed distance, worded as the overlay's tag words it: tens of metres under a kilometre, a
     * tenth of a kilometre beyond.
     */
    static ConsoleText rangeText(double metres) {
        long shown = OverlayKeys.shownMetres(metres);
        if (shown >= 1000L) {
            return ConsoleText.of(OverlayKeys.RANGE_KILOMETRES, shown / 1000.0);
        }
        return ConsoleText.of(OverlayKeys.RANGE_METRES, shown);
    }

    /** The read-out's lang keys; {@code TargetStatusTest} proves each has an English string. */
    public static final class Keys {

        public static final String NO_PICTURE = "voidcraft.target_status.no_picture";
        public static final String UNMANNED = "voidcraft.target_status.unmanned";
        public static final String NO_TARGET = "voidcraft.target_status.no_target";
        public static final String NO_TARGET_EMPTY = "voidcraft.target_status.no_target.empty";
        public static final String NO_TARGET_HELD = "voidcraft.target_status.no_target.held";
        public static final String TARGET = "voidcraft.target_status.target";
        public static final String TARGET_LOST = "voidcraft.target_status.target_lost";
        public static final String LOCK_NONE = "voidcraft.target_status.lock.none";
        public static final String LOCK_STATE = "voidcraft.target_status.lock.state";
        public static final String LOCK_ACQUIRING = "voidcraft.target_status.lock.acquiring";
        public static final String LOCK_QUALITY = "voidcraft.target_status.lock.quality";
        public static final String LOCK_SHORT_NONE = "voidcraft.target_status.lock_short.none";
        public static final String LOCK_SHORT_PERCENT = "voidcraft.target_status.lock_short.percent";
        public static final String REASON = "voidcraft.target_status.reason";
        public static final String OTHER_LOCKS = "voidcraft.target_status.other_locks";
        public static final String GEOMETRY = "voidcraft.target_status.geometry";
        public static final String BEARING = "voidcraft.target_status.bearing";
        public static final String BEARING_SECTOR = "voidcraft.target_status.bearing_sector";
        public static final String BEARING_UNKNOWN = "voidcraft.target_status.bearing.unknown";
        public static final String RANGE_UNKNOWN = "voidcraft.target_status.range.unknown";
        public static final String CLOSING_IN = "voidcraft.target_status.closing.in";
        public static final String CLOSING_OUT = "voidcraft.target_status.closing.out";
        public static final String COMPACT = "voidcraft.target_status.compact";
        public static final String COMPACT_SHORT = "voidcraft.target_status.compact.short";
        public static final String EMPTY = "voidcraft.target_status.empty";

        /** Every key above. */
        public static final List<String> ALL = List.of(NO_PICTURE, UNMANNED, NO_TARGET, NO_TARGET_EMPTY,
                NO_TARGET_HELD, TARGET, TARGET_LOST, LOCK_NONE, LOCK_STATE, LOCK_ACQUIRING, LOCK_QUALITY,
                LOCK_SHORT_NONE, LOCK_SHORT_PERCENT, REASON, OTHER_LOCKS, GEOMETRY, BEARING, BEARING_SECTOR,
                BEARING_UNKNOWN, RANGE_UNKNOWN, CLOSING_IN, CLOSING_OUT, COMPACT, COMPACT_SHORT, EMPTY);

        private Keys() {
        }
    }
}
