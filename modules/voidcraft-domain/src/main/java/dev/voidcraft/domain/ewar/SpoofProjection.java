package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One decoy, as one observer believes it: a contact that is not a ship.
 *
 * <p><b>The safety property is spatial, not a check on the target.</b> A decoy carries a real
 * {@link ShipKey} from {@link ShipKey#FIRST_RESERVED_VALUE}'s band, so it can be plotted,
 * designated, locked and fired at exactly like a hull — which is the entire point of a decoy, and
 * the reason it is worth an emitter, its power and its heat. What makes that safe is that a round
 * damages whatever ship actually occupies the space it reaches, never whatever it was aimed at. A
 * round that follows a decoy arrives at empty space, finds no claimant, and flies on until it runs
 * out of range. There is no hit validation to bypass, because the validation was never keyed on the
 * target in the first place.
 *
 * <p>An earlier revision of this record made the decoy unable to carry a ship key at all and called
 * that the safety property. It was a safety property, and it also made a decoy something no crew
 * could see, designate or waste a round on — which is to say, not a decoy. The band gives the same
 * guarantee without buying it with the feature.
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
 * @param phantom the reserved ship key this decoy wears, which resolves to no hull
 * @param observer the one seat that believes it
 * @param emittingShip the real hull that launched it, for server-side accounting only
 * @param believed where the observer thinks it is and how fast they think it is moving
 * @param confidence how firmly they believe it, already capped
 * @param createdAt the tick it was launched on
 * @param expiresAt the tick after which it is no longer believed
 */
public record SpoofProjection(
        ShipKey phantom,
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
        Objects.requireNonNull(phantom, "phantom");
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
        if (!DecoyIdentity.isDecoy(phantom)) {
            // A projection wearing a real hull's key would make every round aimed at the decoy a
            // round aimed at that hull, which is spoofing damaging a real ship — the one outcome
            // this subsystem's non-goals rule out. Refusing here rather than downstream means no
            // caller can construct the unsafe object at all.
            throw new IllegalArgumentException(
                    "a decoy must wear a reserved key, got " + phantom);
        }
        if (phantom.equals(emittingShip)) {
            throw new IllegalArgumentException("a decoy cannot wear its own emitter's key");
        }
    }

    /**
     * Builds a projection with its lifetime and confidence taken from the tuning.
     *
     * <p>A factory rather than a caller doing the arithmetic, because the confidence cap and the
     * lifetime are the two bounds that make a decoy bounded, and a caller that computed either of
     * them itself would be a caller that could get them wrong.
     *
     * @param phantom the reserved key this decoy will wear
     * @param observer the seat that will believe it
     * @param emittingShip the real hull launching it
     * @param believed where it appears to be
     * @param tuning the configured bounds
     * @param now the launching tick
     * @return the projection
     */
    public static SpoofProjection launched(
            ShipKey phantom,
            ObserverId observer,
            ShipKey emittingShip,
            ContactEstimate believed,
            SpoofTuning tuning,
            TickStamp now) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(now, "now");
        return new SpoofProjection(
                phantom,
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
