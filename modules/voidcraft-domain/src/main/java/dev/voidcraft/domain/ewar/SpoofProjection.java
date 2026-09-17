package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanReturn;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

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
 * <p><b>A decoy carries a signal, not a tier and not a confidence.</b> Its depth and the confidence
 * a crew is shown are derived from that signal by {@link ScanProgression}, the same function every
 * real return goes through, against the observer's own suite and how long they have held it. That
 * is not tidiness: a decoy that carried a confidence of its own carried a number no honest contact
 * can report, and an adversarial review recovered every decoy in a plot with one integer
 * comparison on a field already on the wire.
 *
 * <p>The signal is tuned below the analysis floor, so a decoy is classifiable and never analysable.
 * It has to be classifiable or fire control could never act on it, and a decoy nobody has to answer
 * is not a decoy. It must never be analysable, because an analysis reads subsystems and a
 * projection has none to report.
 *
 * @param phantom the reserved ship key this decoy wears, which resolves to no hull
 * @param observer the one seat that believes it
 * @param emittingShip the real hull that launched it, for server-side accounting only
 * @param believed where the observer thinks it is and how fast they think it is moving
 * @param signalPermille how strong a return it imitates, 0 to 1000
 * @param createdAt the tick it was launched on
 * @param expiresAt the tick after which it is no longer believed
 */
public record SpoofProjection(
        ShipKey phantom,
        ObserverId observer,
        ShipKey emittingShip,
        ContactEstimate believed,
        int signalPermille,
        TickStamp createdAt,
        TickStamp expiresAt) {

    /** What a decoy claims to be: an ordinary return off the observer's own hardware. */
    public static final Provenance PROVENANCE = Provenance.OWN_SENSORS;

    public SpoofProjection {
        Objects.requireNonNull(phantom, "phantom");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(emittingShip, "emittingShip");
        Objects.requireNonNull(believed, "believed");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (signalPermille < 0 || signalPermille > 1000) {
            throw new IllegalArgumentException(
                    "signal must be 0..1000 permille, got " + signalPermille);
        }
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
     * Builds a projection with its lifetime and signal taken from the tuning.
     *
     * <p>A factory rather than a caller doing the arithmetic, because the signal and the lifetime
     * are the two bounds that make a decoy bounded, and a caller that computed either of them
     * itself would be a caller that could get them wrong.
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
                tuning.signalPermille(),
                now,
                new TickStamp(Math.addExact(now.tick(), tuning.lifetimeTicks())));
    }

    /**
     * What this decoy looks like to one observer right now.
     *
     * <p>Run through {@link ScanProgression#tierFor} exactly as a real return is, so a decoy earns
     * its depth and its disclosed confidence from the observer's own suite and how long they have
     * held it. A decoy the crew has just noticed is shallow and uncertain; one they have held is
     * classified and firm, and can be locked and fired at. Neither number is a decoy's own.
     *
     * @param capability the observer's suite envelope
     * @param heldTicks how long this observer has held it, non-negative
     * @param thresholds the configured scan floors
     * @return the return, empty when the imitated signal is below the observer's detection floor
     */
    public Optional<ScanReturn> returnFor(
            SensorCapability capability, int heldTicks, ScanThresholds thresholds) {
        return ScanProgression.tierFor(capability, signalPermille, heldTicks, thresholds);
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
