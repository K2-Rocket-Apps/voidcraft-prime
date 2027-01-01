package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What the Tactical console's Target page draws (ADR-0135 Amendment 1), folded once from this seat's own report, its
 * locks and its eye, so the page decides nothing and every value it draws is a disclosed field or a function of one.
 *
 * <p>Three parts:
 * <ul>
 *   <li>{@link #status}: the full read-out every Tactical surface shows ({@link TargetStatus}), drawn small;</li>
 *   <li>{@link #contact}: the designated contact as the hologram reads it (relation colour, size band);</li>
 *   <li>{@link #readings}: the values the page draws large or on the model. They carry no token, so two contacts
 *       with the same disclosed fields, a hull and the decoy imitating it, read the same here.</li>
 * </ul>
 *
 * <p><b>Nothing is invented.</b> A field the report does not carry reads as {@link TacticalReading.Unknown} with
 * the reason the console's sections use (needs a deeper scan, not this role's, or no data). The one exception is the
 * one the sections already make: {@code SHIELD_PRESENCE} is an existence field, so at a depth that discloses it its
 * absence is the answer "none detected".
 *
 * <p><b>Shields.</b> {@code SHIELD_STRENGTH_BAND} is one band for the whole bank. {@code SHIELD_REGION_CHARGE} is one
 * entry per raised region with no region named, so the page can say how many faces are raised and the weakest charge,
 * never which face is which.
 *
 * <p><b>Damage.</b> {@code STRUCTURAL_WEAKNESS} and {@code WEAPON_MOUNT_CELLS} are counted. Their cells are in the
 * target's own block frame, and the shell (ADR-0134) is laid over an extent that is never disclosed, so a cell cannot
 * be placed on the shell honestly; the page counts them and does not mark them. {@code SUBSYSTEM_HEALTH} carries
 * current points with no maximum, so the page counts the resolved subsystems and those at zero, never a percentage.
 *
 * @param status the full read-out
 * @param contact the designated contact, while the report holds it
 * @param readings the values the page draws large or on the model
 */
public record TargetPageModel(TargetStatus status, Optional<OverlayContact> contact, Readings readings) {

    public TargetPageModel {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(readings, "readings");
    }

    /**
     * The page's values, with no contact token in them.
     *
     * @param relation the disclosed relation, in words
     * @param lock the lock on the target, one large word
     * @param lockDetail acquisition progress or guidance quality beside it, when the lock reports one
     * @param lockBarPermille the bar under the lock word: progress while acquiring, quality once guiding
     * @param range the believed distance, or the disclosed band, large
     * @param closingLabelKey the label over the closing rate: closing, opening when it is negative, and the range rate
     *     when it is steady
     * @param closing the closing rate's magnitude, large
     * @param shield the target's shields
     * @param hull the disclosed hull integrity band
     * @param damage what the scan resolved of the target's damage
     */
    public record Readings(
            TacticalReading relation,
            TacticalReading lock,
            Optional<TacticalReading> lockDetail,
            OptionalInt lockBarPermille,
            TacticalReading range,
            String closingLabelKey,
            TacticalReading closing,
            Shield shield,
            Band hull,
            Damage damage) {

        public Readings {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(lock, "lock");
            Objects.requireNonNull(lockDetail, "lockDetail");
            Objects.requireNonNull(lockBarPermille, "lockBarPermille");
            Objects.requireNonNull(range, "range");
            Objects.requireNonNull(closingLabelKey, "closingLabelKey");
            Objects.requireNonNull(closing, "closing");
            Objects.requireNonNull(shield, "shield");
            Objects.requireNonNull(hull, "hull");
            Objects.requireNonNull(damage, "damage");
        }

        /**
         * @param reason why nothing is known
         * @return every reading unknown for that reason, and no lock
         */
        static Readings unknown(UnknownReason reason, TacticalReading lock, Optional<TacticalReading> lockDetail,
                OptionalInt lockBar) {
            TacticalReading none = TacticalReading.unknown(reason);
            return new Readings(none, lock, lockDetail, lockBar, none, Keys.LABEL_CLOSING, none,
                    new Shield(Shield.Presence.UNKNOWN, none, OptionalInt.empty(), 0, Optional.empty()),
                    new Band(OptionalInt.empty(), 0, none), new Damage(none, none, none));
        }
    }

    /**
     * The target's shields as disclosed.
     *
     * @param presence raised, none detected, or unknown
     * @param reading the line the page draws for them
     * @param bandIndex the disclosed strength band, zero-based, when disclosed
     * @param bandCount that band's scale, zero when no band was disclosed
     * @param faces how many faces are raised and the weakest charge, only while shields are raised
     */
    public record Shield(Presence presence, TacticalReading reading, OptionalInt bandIndex, int bandCount,
            Optional<TacticalReading> faces) {

        /** What is known of whether the target has shields up. */
        public enum Presence {
            /** Not disclosed to this seat at its depth. */
            UNKNOWN,
            /** Disclosed as absent: the depth tells presence, and none was reported. */
            NONE_DETECTED,
            /** Raised. */
            RAISED
        }

        public Shield {
            Objects.requireNonNull(presence, "presence");
            Objects.requireNonNull(reading, "reading");
            Objects.requireNonNull(bandIndex, "bandIndex");
            Objects.requireNonNull(faces, "faces");
        }

        /** @return whether a shield shell is drawn round the model */
        public boolean drawsShell() {
            return presence == Presence.RAISED;
        }

        /** @return how many of {@link #bandCount} gauge segments are lit: the band reached, none when unknown */
        public int litSegments() {
            return bandIndex.isPresent() ? bandIndex.getAsInt() + 1 : 0;
        }

        /**
         * How bright the shell is drawn: brighter for a higher band, and a dim shell when shields are raised but
         * their strength was not disclosed, so a bright shell never claims a strength nobody was told.
         *
         * @return 0 to 1
         */
        public double shellStrength() {
            if (!drawsShell()) {
                return 0.0;
            }
            if (bandIndex.isEmpty() || bandCount <= 0) {
                return 0.2;
            }
            return 0.2 + 0.6 * litSegments() / (double) bandCount;
        }
    }

    /**
     * A disclosed band, for a gauge.
     *
     * @param index the band, zero-based, when disclosed
     * @param count the scale, zero when not disclosed
     * @param reading the band as text, or why it is unknown
     */
    public record Band(OptionalInt index, int count, TacticalReading reading) {

        public Band {
            Objects.requireNonNull(index, "index");
            Objects.requireNonNull(reading, "reading");
        }

        /** @return how many of {@link #count} gauge segments are lit */
        public int lit() {
            return index.isPresent() ? index.getAsInt() + 1 : 0;
        }
    }

    /**
     * What the analysis resolved of the target's weak points, weapon mounts and subsystems, counted. The mounts are
     * not damage, and are drawn under their own label. None of it is placed on the model: see the class comment.
     *
     * @param weakPoints {@code STRUCTURAL_WEAKNESS}: how many damaged components are disclosed as weak points
     * @param mounts {@code WEAPON_MOUNT_CELLS}: how many weapon mounts were located
     * @param subsystems {@code SUBSYSTEM_INVENTORY} and {@code SUBSYSTEM_HEALTH}: how many subsystems were resolved,
     *     and how many of them read zero points
     */
    public record Damage(TacticalReading weakPoints, TacticalReading mounts, TacticalReading subsystems) {

        public Damage {
            Objects.requireNonNull(weakPoints, "weakPoints");
            Objects.requireNonNull(mounts, "mounts");
            Objects.requireNonNull(subsystems, "subsystems");
        }

        /** @return whether any of the three is known */
        public boolean anyKnown() {
            return weakPoints instanceof TacticalReading.Known || mounts instanceof TacticalReading.Known
                    || subsystems instanceof TacticalReading.Known;
        }
    }

    /**
     * Folds the page's values.
     *
     * @param picture this seat's own report, empty when none has arrived
     * @param locks this seat's locks as the lock component read them
     * @param viewpoint the operator's eye, for the range and closing rate in metres; empty leaves the band
     * @param reportHeldTicks client ticks since the report arrived
     * @return the page's values
     */
    public static TargetPageModel of(Optional<ScienceProjection> picture, List<Readout> locks,
            Optional<TargetStatus.Viewpoint> viewpoint, int reportHeldTicks) {
        Objects.requireNonNull(picture, "picture");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(viewpoint, "viewpoint");
        TargetStatus status = TargetStatus.of(picture, locks, viewpoint, reportHeldTicks);
        TacticalReading lock = lockReading(status.lock());
        Optional<TacticalReading> lockDetail = lockDetail(status.lock());
        OptionalInt lockBar = lockBar(status.lock());
        if (picture.isEmpty()) {
            return new TargetPageModel(status, Optional.empty(),
                    Readings.unknown(UnknownReason.NO_REPORT, lock, lockDetail, lockBar));
        }
        Optional<ContactProjection> known = status.target().flatMap(token -> picture.get().knowledge().contacts()
                .stream().filter(candidate -> candidate.token().equals(token)).findFirst());
        Optional<OverlayContact> drawn = status.target().flatMap(token -> OverlayContacts.of(picture.get())
                .contacts().stream().filter(candidate -> candidate.token().equals(token)).findFirst());
        if (known.isEmpty() || drawn.isEmpty()) {
            return new TargetPageModel(status, Optional.empty(),
                    Readings.unknown(UnknownReason.NO_DATA, lock, lockDetail, lockBar));
        }
        ContactProjection contact = known.get();
        OverlayContact overlay = drawn.get();
        long rate = status.closingMetresPerSecond().isPresent()
                ? Math.round(status.closingMetresPerSecond().getAsDouble()) : 1L;
        Readings readings = new Readings(
                relationReading(contact, overlay),
                lock,
                lockDetail,
                lockBar,
                rangeReading(status, contact),
                rate < 0L ? Keys.LABEL_OPENING : rate == 0L ? Keys.LABEL_RANGE_RATE : Keys.LABEL_CLOSING,
                closingReading(status, contact, overlay),
                shield(contact),
                band(contact, KnowledgeField.HULL_INTEGRITY_BAND),
                damage(contact));
        return new TargetPageModel(status, drawn, readings);
    }

    // --------------------------------------------------------------------------------------------- lock

    private static boolean held(Optional<Readout> lock) {
        return lock.isPresent() && lock.get().state() != LockState.RELEASED;
    }

    static TacticalReading lockReading(Optional<Readout> lock) {
        if (!held(lock)) {
            return TacticalReading.known(ConsoleText.of(Keys.LOCK_NONE), ConsoleState.DISABLED);
        }
        Readout readout = lock.get();
        String word = Keys.LOCK_PREFIX + readout.state().name().toLowerCase(Locale.ROOT);
        return TacticalReading.known(ConsoleText.of(word), stateOf(readout.tone()));
    }

    private static Optional<TacticalReading> lockDetail(Optional<Readout> lock) {
        if (!held(lock)) {
            return Optional.empty();
        }
        Readout readout = lock.get();
        if (readout.state() == LockState.ACQUIRING) {
            return Optional.of(TacticalReading.known(
                    ConsoleText.of(Keys.LOCK_PROGRESS, readout.progressPermille() / 10), stateOf(readout.tone())));
        }
        if (readout.qualityVisible()) {
            return Optional.of(TacticalReading.known(ConsoleText.of(Keys.LOCK_QUALITY, readout.qualityPercent(),
                    ConsoleText.of(readout.qualityKey())), stateOf(readout.tone())));
        }
        return Optional.empty();
    }

    private static OptionalInt lockBar(Optional<Readout> lock) {
        if (!held(lock)) {
            return OptionalInt.empty();
        }
        Readout readout = lock.get();
        if (readout.state() == LockState.ACQUIRING) {
            return OptionalInt.of(Math.max(0, Math.min(1000, readout.progressPermille())));
        }
        if (readout.qualityVisible()) {
            return OptionalInt.of(Math.max(0, Math.min(1000, readout.qualityPermille())));
        }
        return OptionalInt.empty();
    }

    private static ConsoleState stateOf(Tone tone) {
        return switch (tone) {
            case IDLE -> ConsoleState.DISABLED;
            case PROGRESS -> ConsoleState.SELECTED;
            case GOOD -> ConsoleState.LOCKED;
            case WARNING -> ConsoleState.WARNING;
            case CRITICAL -> ConsoleState.CRITICAL;
        };
    }

    // ---------------------------------------------------------------------------------- what and where

    private static TacticalReading relationReading(ContactProjection contact, OverlayContact overlay) {
        if (overlay.relation().isPresent()) {
            IffRelation relation = overlay.relation().get();
            return TacticalReading.known(ConsoleText.of(OverlayKeys.relationKey(relation)),
                    TacticalOverlay.colourStateOf(relation));
        }
        return TacticalReading.unknown(TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.IFF_RELATION));
    }

    private static TacticalReading rangeReading(TargetStatus status, ContactProjection contact) {
        if (status.rangeMetres().isPresent()) {
            long shown = OverlayKeys.shownMetres(status.rangeMetres().getAsDouble());
            ConsoleText text = shown >= 1000L
                    ? ConsoleText.of(Keys.RANGE_KILOMETRES, shown / 1000.0)
                    : ConsoleText.of(Keys.RANGE_METRES, shown);
            return TacticalReading.known(text, ConsoleState.NORMAL);
        }
        if (status.rangeBand().isPresent()) {
            int[] band = status.rangeBand().get();
            return TacticalReading.known(ConsoleText.of(Keys.RANGE_BAND, band[0] + 1, band[1]), ConsoleState.NORMAL);
        }
        return TacticalReading.unknown(TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.RANGE_BAND));
    }

    private static TacticalReading closingReading(TargetStatus status, ContactProjection contact,
            OverlayContact overlay) {
        if (status.closingMetresPerSecond().isPresent()) {
            // The magnitude: the label over it says closing or opening. Under half a metre a second the range is
            // steady, as the read-out under it says, never "closing 0".
            long rate = Math.round(status.closingMetresPerSecond().getAsDouble());
            if (rate == 0L) {
                return TacticalReading.known(ConsoleText.of(Keys.STEADY), ConsoleState.NORMAL);
            }
            return TacticalReading.known(ConsoleText.of(Keys.CLOSING_VALUE, Math.abs(rate)),
                    rate > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL);
        }
        if (!overlay.positioned()) {
            return TacticalReading.unknown(
                    TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.ESTIMATED_POSITION));
        }
        if (!overlay.velocityKnown()) {
            return TacticalReading.unknown(
                    TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.ESTIMATED_VELOCITY));
        }
        // Both were disclosed; the operator's own velocity is what is missing.
        return TacticalReading.unknown(UnknownReason.NO_DATA);
    }

    // ------------------------------------------------------------------------------------------ shields

    static Shield shield(ContactProjection contact) {
        if (!contact.carries(KnowledgeField.SHIELD_PRESENCE)) {
            UnknownReason reason = TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.SHIELD_PRESENCE);
            if (reason == UnknownReason.NO_DATA) {
                // An existence field at a depth that tells it: its absence is the answer.
                return new Shield(Shield.Presence.NONE_DETECTED,
                        TacticalReading.known(ConsoleText.of(Keys.SHIELDS_NONE), ConsoleState.NORMAL),
                        OptionalInt.empty(), 0, Optional.empty());
            }
            return new Shield(Shield.Presence.UNKNOWN, TacticalReading.unknown(reason), OptionalInt.empty(), 0,
                    Optional.empty());
        }
        Band strength = band(contact, KnowledgeField.SHIELD_STRENGTH_BAND);
        TacticalReading reading = strength.index().isPresent()
                ? TacticalReading.known(ConsoleText.of(Keys.SHIELDS_BAND, strength.lit(), strength.count()),
                        ConsoleState.WARNING)
                : TacticalReading.known(ConsoleText.of(Keys.SHIELDS_UP), ConsoleState.WARNING);
        return new Shield(Shield.Presence.RAISED, reading, strength.index(), strength.count(),
                Optional.of(faces(contact)));
    }

    /**
     * How many faces are raised and the weakest of them: the count of {@code SHIELD_REGION_CHARGE} entries, which
     * the server emits one per raised region with no region named, and the least of their charges.
     */
    private static TacticalReading faces(ContactProjection contact) {
        List<DisclosedField> entries = contact.entriesOf(KnowledgeField.SHIELD_REGION_CHARGE);
        if (entries.isEmpty()) {
            return TacticalReading.unknown(
                    TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.SHIELD_REGION_CHARGE));
        }
        long weakest = Long.MAX_VALUE;
        for (DisclosedField entry : entries) {
            if (entry.value() instanceof DisclosedValue.Exact exact) {
                long charge = dev.voidcraft.model.sensor.ShieldFaceReading.charge(exact.value());
                weakest = Math.min(weakest, charge);
            }
        }
        if (weakest == Long.MAX_VALUE) {
            return TacticalReading.unknown(UnknownReason.NO_DATA);
        }
        return TacticalReading.known(ConsoleText.of(Keys.SHIELDS_FACES, entries.size(), weakest / 10),
                weakest < 250 ? ConsoleState.CRITICAL : ConsoleState.NORMAL);
    }

    // --------------------------------------------------------------------------------------- hull, damage

    static Band band(ContactProjection contact, KnowledgeField field) {
        List<DisclosedField> entries = contact.entriesOf(field);
        if (!entries.isEmpty() && entries.get(0).value() instanceof DisclosedValue.Bucket bucket) {
            return new Band(OptionalInt.of(bucket.index()), bucket.bucketCount(), TacticalReading.known(
                    ConsoleText.of(Keys.BAND, bucket.index() + 1, bucket.bucketCount()), ConsoleState.NORMAL));
        }
        UnknownReason reason = entries.isEmpty()
                ? TacticalConsolePresentation.reasonAbsent(contact, field)
                : UnknownReason.NO_DATA;
        return new Band(OptionalInt.empty(), 0, TacticalReading.unknown(reason));
    }

    static Damage damage(ContactProjection contact) {
        return new Damage(count(contact, KnowledgeField.STRUCTURAL_WEAKNESS, Keys.DAMAGE_WEAK_POINTS),
                count(contact, KnowledgeField.WEAPON_MOUNT_CELLS, Keys.DAMAGE_MOUNTS), subsystems(contact));
    }

    private static TacticalReading count(ContactProjection contact, KnowledgeField field, String key) {
        int entries = contact.entriesOf(field).size();
        if (entries == 0) {
            return TacticalReading.unknown(TacticalConsolePresentation.reasonAbsent(contact, field));
        }
        return TacticalReading.known(ConsoleText.of(key, entries), ConsoleState.NORMAL);
    }

    private static TacticalReading subsystems(ContactProjection contact) {
        int resolved = contact.entriesOf(KnowledgeField.SUBSYSTEM_INVENTORY).size();
        List<DisclosedField> health = contact.entriesOf(KnowledgeField.SUBSYSTEM_HEALTH);
        if (resolved == 0) {
            return TacticalReading.unknown(
                    TacticalConsolePresentation.reasonAbsent(contact, KnowledgeField.SUBSYSTEM_INVENTORY));
        }
        if (health.isEmpty()) {
            return TacticalReading.known(ConsoleText.of(Keys.DAMAGE_SUBSYSTEMS, resolved), ConsoleState.NORMAL);
        }
        int zero = 0;
        for (DisclosedField entry : health) {
            if (entry.value() instanceof DisclosedValue.Exact exact && exact.value() == 0L) {
                zero++;
            }
        }
        return TacticalReading.known(ConsoleText.of(Keys.DAMAGE_SUBSYSTEMS_ZERO, resolved, zero),
                zero > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL);
    }

    /** The page's lang keys; {@code TargetPageModelTest} proves each has an English string. */
    public static final class Keys {

        public static final String LABEL_LOCK = "voidcraft.tactical.target_view.label.lock";
        public static final String LABEL_RANGE = "voidcraft.tactical.target_view.label.range";
        public static final String LABEL_CLOSING = "voidcraft.tactical.target_view.label.closing";
        public static final String LABEL_OPENING = "voidcraft.tactical.target_view.label.opening";
        public static final String LABEL_SHIELDS = "voidcraft.tactical.target_view.label.shields";
        public static final String LABEL_HULL = "voidcraft.tactical.target_view.label.hull";
        public static final String LABEL_RANGE_RATE = "voidcraft.tactical.target_view.label.range_rate";
        public static final String LABEL_FACES = "voidcraft.tactical.target_view.label.faces";
        public static final String LABEL_WEAK_POINTS = "voidcraft.tactical.target_view.label.weak_points";
        public static final String LABEL_MOUNTS = "voidcraft.tactical.target_view.label.mounts";
        public static final String LABEL_SUBSYSTEMS = "voidcraft.tactical.target_view.label.subsystems";
        public static final String STEADY = "voidcraft.tactical.target_view.steady";
        public static final String LOCK_PREFIX = "voidcraft.tactical.target_view.lock.";
        public static final String LOCK_NONE = LOCK_PREFIX + "none";
        public static final String LOCK_PROGRESS = "voidcraft.tactical.target_view.lock_progress";
        public static final String LOCK_QUALITY = "voidcraft.tactical.target_view.lock_quality";
        public static final String RANGE_METRES = "voidcraft.tactical.target_view.range.metres";
        public static final String RANGE_KILOMETRES = "voidcraft.tactical.target_view.range.kilometres";
        public static final String RANGE_BAND = "voidcraft.tactical.target_view.range.band";
        public static final String CLOSING_VALUE = "voidcraft.tactical.target_view.closing";
        public static final String SHIELDS_UP = "voidcraft.tactical.target_view.shields.up";
        public static final String SHIELDS_BAND = "voidcraft.tactical.target_view.shields.band";
        public static final String SHIELDS_NONE = "voidcraft.tactical.target_view.shields.none";
        public static final String SHIELDS_FACES = "voidcraft.tactical.target_view.shields.faces";
        public static final String BAND = "voidcraft.tactical.target_view.band";
        public static final String DAMAGE_WEAK_POINTS = "voidcraft.tactical.target_view.damage.weak_points";
        public static final String DAMAGE_MOUNTS = "voidcraft.tactical.target_view.damage.mounts";
        public static final String DAMAGE_SUBSYSTEMS = "voidcraft.tactical.target_view.damage.subsystems";
        public static final String DAMAGE_SUBSYSTEMS_ZERO = "voidcraft.tactical.target_view.damage.subsystems_zero";

        /** Every key above, and one per lock state. */
        public static final List<String> ALL;

        static {
            List<String> all = new java.util.ArrayList<>(List.of(LABEL_LOCK, LABEL_RANGE, LABEL_CLOSING,
                    LABEL_OPENING, LABEL_SHIELDS, LABEL_HULL, LABEL_RANGE_RATE, LABEL_FACES,
                    LABEL_WEAK_POINTS, LABEL_MOUNTS, LABEL_SUBSYSTEMS, STEADY, LOCK_NONE,
                    LOCK_PROGRESS, LOCK_QUALITY, RANGE_METRES, RANGE_KILOMETRES, RANGE_BAND, CLOSING_VALUE,
                    SHIELDS_UP, SHIELDS_BAND, SHIELDS_NONE, SHIELDS_FACES, BAND, DAMAGE_WEAK_POINTS, DAMAGE_MOUNTS,
                    DAMAGE_SUBSYSTEMS, DAMAGE_SUBSYSTEMS_ZERO));
            for (LockState state : LockState.values()) {
                all.add(LOCK_PREFIX + state.name().toLowerCase(Locale.ROOT));
            }
            ALL = List.copyOf(all);
        }

        private Keys() {
        }
    }
}
