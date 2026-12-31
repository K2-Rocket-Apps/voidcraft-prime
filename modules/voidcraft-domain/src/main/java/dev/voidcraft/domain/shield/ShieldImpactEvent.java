package dev.voidcraft.domain.shield;

import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One committed Issue #22 frequency-warfare impact, for presentation hooks.
 *
 * <p>Emitted only after {@link dev.voidcraft.model.shield.ShieldFrequencyMath#resolveImpact}'s
 * outcome committed, so exterior ripple/collapse and bridge feedback derive from an authoritative
 * outcome, never a fabricated animation. The attacker's exact frequency does not ride here: this
 * event is what presentation may know, and presentation is not the sensor-entitlement surface
 * Issue #35 owns.
 *
 * <p>The {@code anchor} is the one addition Issue #22's own acceptance criterion "exterior effects
 * identify the correct local-space quadrant/impact/severity" requires and the original event could
 * not satisfy: a region alone says which face, not where on it. It is ship-local, so a renderer
 * that transforms it through the ship's current transform gets a ripple welded to the hull on a
 * ship that is moving and rotating, and a renderer that forgets to has an obviously wrong picture
 * rather than a subtly wrong one.
 *
 * <p>The {@code colour} is the struck ship's bubble colour when the impact committed (ADR-0063
 * D13), read from the same bank the impact was resolved against. It rides the event, rather than
 * being looked up by each viewer, so everyone who sees the hit sees the bubble the same colour.
 *
 * @param ship the ship
 * @param region the region that was hit
 * @param anchor where on that region's face the impact landed, in ship model space
 * @param bypassPermille thousandths of incoming that skipped the region
 * @param absorbedEnergy energy the region's charge removed
 * @param severity how this outcome should read to presentation
 * @param collapsed whether this impact collapsed the region
 * @param colour the struck ship's bubble colour at commit
 * @param tick the committing tick
 * @param sequence per-ship impact sequence, positive
 * @param source what struck: the weapon or munition the damage request named (ADR-0063's 2026-12-28
 *     amendment), {@link ShieldHitSource#OTHER} when nothing named one. Presentation provenance only;
 *     it rides to clients with the absorbed energy so the hit can look like what struck it
 */
public record ShieldImpactEvent(
        ShipKey ship,
        ShieldRegion region,
        ShieldSurfaceAnchor anchor,
        int bypassPermille,
        int absorbedEnergy,
        ShieldImpactSeverity severity,
        boolean collapsed,
        ShieldColour colour,
        TickStamp tick,
        long sequence,
        ShieldHitSource source) {

    /** An impact nothing named a source for: {@link ShieldHitSource#OTHER}. */
    public ShieldImpactEvent(
            ShipKey ship,
            ShieldRegion region,
            ShieldSurfaceAnchor anchor,
            int bypassPermille,
            int absorbedEnergy,
            ShieldImpactSeverity severity,
            boolean collapsed,
            ShieldColour colour,
            TickStamp tick,
            long sequence) {
        this(ship, region, anchor, bypassPermille, absorbedEnergy, severity, collapsed, colour, tick, sequence,
                ShieldHitSource.OTHER);
    }

    public ShieldImpactEvent {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(colour, "colour");
        Objects.requireNonNull(tick, "tick");
        if (anchor.region() != region) {
            throw new IllegalArgumentException(
                    "impact on " + region + " carries an anchor on " + anchor.region());
        }
        if (bypassPermille < 0 || bypassPermille > 1000) {
            throw new IllegalArgumentException(
                    "bypass permille must be 0..1000, got " + bypassPermille);
        }
        if (absorbedEnergy < 0) {
            throw new IllegalArgumentException(
                    "absorbed energy must not be negative, got " + absorbedEnergy);
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException(
                    "shield impact sequence must be positive, got " + sequence);
        }
    }
}
