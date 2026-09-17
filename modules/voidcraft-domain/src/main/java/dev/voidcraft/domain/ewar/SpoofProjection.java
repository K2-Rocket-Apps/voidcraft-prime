package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One decoy, as one observer believes it: a contact that is not a ship.
 *
 * <p><b>The safety property is the type, not a check.</b> A weapon reaches a hull through a
 * {@code TargetRef}, which names a {@link ShipKey}; a projection holds no ship key at the projected
 * position and offers no accessor that could invent one. So a decoy can be seen, plotted, and even
 * designated, and it can never become a target solution, therefore never a lock, therefore never a
 * missile's target. Firing at one refuses exactly the way every other unavailable target does — the
 * operator learns their solution failed, not that the contact was fake.
 *
 * <p>{@link #emittingShip()} is the one {@link ShipKey} here and it is <em>not</em> the decoy. It
 * is the real hull whose launcher put this projection out, recorded for server-side accounting
 * only: the per-emitter cap in {@link SpoofProjectionStore}, and the counter-detection gate that
 * stops a good sensor operator from being fooled by that emitter again. It is never disclosed, and
 * it must never be used as the thing a weapon shoots at — that would be shooting at the jammer,
 * which is a genuine target the observer may or may not actually hold a contact on.
 *
 * <p>The tier is fixed at {@link ScanTier#BASIC}: a decoy never survives an analysis, because an
 * analysis reads subsystems and a projection has none to report. The confidence is capped by
 * {@link SpoofTuning#confidenceCapPermille()} for the same reason — a contact nobody can quite
 * firm up is what a decoy feels like, and a full-confidence decoy would be more believable than
 * the real ship beside it.
 *
 * @param token this projection's own contact token, distinct from every genuine contact's
 * @param observer the one seat that believes it
 * @param emittingShip the real hull that launched it, for server-side accounting only
 * @param believed where the observer thinks it is and how fast they think it is moving
 * @param confidence how firmly they believe it, already capped
 * @param createdAt the tick it was launched on
 * @param expiresAt the tick after which it is no longer believed
 */
public record SpoofProjection(
        ContactToken token,
        ObserverId observer,
        ShipKey emittingShip,
        ContactEstimate believed,
        Confidence confidence,
        TickStamp createdAt,
        TickStamp expiresAt) {

    /** The deepest a decoy is ever believed at. */
    public static final ScanTier TIER = ScanTier.BASIC;

    /** What a decoy claims to be: an ordinary return off the observer's own hardware. */
    public static final Provenance PROVENANCE = Provenance.OWN_SENSORS;

    public SpoofProjection {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(emittingShip, "emittingShip");
        Objects.requireNonNull(believed, "believed");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (createdAt.isAfter(expiresAt)) {
            throw new IllegalArgumentException(
                    "a projection cannot expire before it was created");
        }
    }

    /**
     * Builds a projection with its lifetime and confidence taken from the tuning.
     *
     * <p>A factory rather than a caller doing the arithmetic, because the confidence cap and the
     * lifetime are the two bounds that make a decoy bounded, and a caller that computed either of
     * them itself would be a caller that could get them wrong.
     *
     * @param token this projection's own contact token
     * @param observer the seat that will believe it
     * @param emittingShip the real hull launching it
     * @param believed where it appears to be
     * @param tuning the configured bounds
     * @param now the launching tick
     * @return the projection
     */
    public static SpoofProjection launched(
            ContactToken token,
            ObserverId observer,
            ShipKey emittingShip,
            ContactEstimate believed,
            SpoofTuning tuning,
            TickStamp now) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(now, "now");
        return new SpoofProjection(
                token,
                observer,
                emittingShip,
                believed,
                new Confidence(tuning.confidenceCapPermille()),
                now,
                new TickStamp(Math.addExact(now.tick(), tuning.lifetimeTicks())));
    }

    /**
     * The tier this projection is believed at, which is always {@link #TIER}.
     *
     * @return {@link ScanTier#BASIC}
     */
    public ScanTier tier() {
        return TIER;
    }

    /**
     * The provenance this projection imitates.
     *
     * @return {@link Provenance#OWN_SENSORS}
     */
    public Provenance provenance() {
        return PROVENANCE;
    }

    /**
     * Whether this projection is still believed.
     *
     * @param now the current tick
     * @return true when {@code now} is not past the expiry
     */
    public boolean activeAt(TickStamp now) {
        Objects.requireNonNull(now, "now");
        return !now.isAfter(expiresAt);
    }
}
