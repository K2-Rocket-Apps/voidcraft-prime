package dev.voidcraft.model.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0186: what one warp scanner read of one ship's forming warp field, already reduced to what its class may tell
 * ({@link WarpScannerClasses}). Every field a class may not read is empty, {@link #UNKNOWN} or blank, so a reading can
 * be sent as it is and carries nothing more. Her orders, and her destination beyond the lane she is on, are never
 * here: {@link #to} is the system at the end of that lane, and only from a capital scanner up.
 *
 * @param band where her drive is (CHARGING, READY or ENGAGING), from a standard scanner up; empty from a light one,
 *     which hears only that a field is forming
 * @param chargePermille how full her field is, 0 to 1000, or {@link #UNKNOWN}
 * @param spinningUp whether she is spinning up (ENGAGING), from a standard scanner up
 * @param coilClass her coils' class, the lowest that works, from a capital scanner up
 * @param coils how many coils she carries, from a capital scanner up; 0 when not read
 * @param lane the lane she is lined up on, from a capital scanner up
 * @param to the system at that lane's end, from a capital scanner up
 * @param fromName the name of the system she leaves, blank when the lane is not read
 * @param toName the name of {@link #to}, blank when it is not read
 * @param etaTicks how long until she arrives at {@link #to}, ticks, from a strategic scanner; else {@link #UNKNOWN}
 * @param kind her drive, from a capital scanner up
 * @param setFactor the warp factor she will fly at (her crew's, held to her top and her group's), from a capital
 *     scanner up, read with her coils; 0 when not read (the master plan's section 7: "how fast it can go")
 * @param topFactor the highest her coils and core reach, from a capital scanner up; 0 when not read
 */
public record WarpFieldReading(Optional<Warp.State> band, int chargePermille, boolean spinningUp,
        Optional<ComponentGrade> coilClass, int coils, Optional<CelestialKey> lane, Optional<CelestialKey> to,
        String fromName, String toName, long etaTicks, Optional<Warp.Kind> kind, int setFactor, int topFactor) {

    /** What an unread number holds. */
    public static final int UNKNOWN = -1;

    /** The longest system name a reading carries; longer ones are cut. */
    public static final int NAME_LIMIT = 32;

    public WarpFieldReading {
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(coilClass, "coilClass");
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(fromName, "fromName");
        Objects.requireNonNull(toName, "toName");
        Objects.requireNonNull(kind, "kind");
        if (band.isPresent() && band.get() != Warp.State.CHARGING && band.get() != Warp.State.READY
                && band.get() != Warp.State.ENGAGING) {
            throw new IllegalArgumentException("a forming field is charging, ready or engaging, not " + band.get());
        }
        if (chargePermille != UNKNOWN && (chargePermille < 0 || chargePermille > 1000)) {
            throw new IllegalArgumentException("a charge is 0 to 1000 permille, got " + chargePermille);
        }
        if (coils < 0 || coils > 255 || (coils == 0) != coilClass.isEmpty()) {
            throw new IllegalArgumentException("her coils are read with their class or not at all");
        }
        if (lane.isPresent() != to.isPresent() || to.isPresent() == toName.isEmpty()
                || to.isPresent() == fromName.isEmpty()) {
            throw new IllegalArgumentException("a lane is read with its end and both names, or not at all");
        }
        if (fromName.length() > NAME_LIMIT || toName.length() > NAME_LIMIT) {
            throw new IllegalArgumentException("a system name in a reading is at most " + NAME_LIMIT + " chars");
        }
        if (etaTicks != UNKNOWN && etaTicks < 0) {
            throw new IllegalArgumentException("an ETA is not negative");
        }
        if (band.isEmpty() && (chargePermille != UNKNOWN || spinningUp)) {
            throw new IllegalArgumentException("a charge is read with the drive's band");
        }
        if ((setFactor == 0) != (topFactor == 0) || (setFactor != 0 && (coilClass.isEmpty()
                || setFactor < WarpFactors.MIN || topFactor > WarpFactors.MAX || setFactor > topFactor))) {
            throw new IllegalArgumentException("her set and top factor are read together, with her coils, set <= top");
        }
    }

    /** A reading with no factor read: every class below capital, and capital readings made before factors were. */
    public WarpFieldReading(Optional<Warp.State> band, int chargePermille, boolean spinningUp,
            Optional<ComponentGrade> coilClass, int coils, Optional<CelestialKey> lane, Optional<CelestialKey> to,
            String fromName, String toName, long etaTicks, Optional<Warp.Kind> kind) {
        this(band, chargePermille, spinningUp, coilClass, coils, lane, to, fromName, toName, etaTicks, kind, 0, 0);
    }

    /** @return a light scanner's reading: a field is forming, and nothing more */
    public static WarpFieldReading charging() {
        return new WarpFieldReading(Optional.empty(), UNKNOWN, false, Optional.empty(), 0, Optional.empty(),
                Optional.empty(), "", "", UNKNOWN, Optional.empty());
    }

    /**
     * @param name a system's name
     * @return it, cut to {@link #NAME_LIMIT}
     */
    public static String fit(String name) {
        Objects.requireNonNull(name, "name");
        return name.length() <= NAME_LIMIT ? name : name.substring(0, NAME_LIMIT);
    }
}
