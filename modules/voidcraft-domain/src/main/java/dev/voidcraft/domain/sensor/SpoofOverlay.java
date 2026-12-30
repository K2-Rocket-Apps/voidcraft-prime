package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The electronic-warfare extension point: alters what an observation reports, never what is true.
 *
 * <p>It sits between a sensor implementation and {@link KnowledgeLedger}. Its whole surface takes
 * an {@link Observation} and returns an {@link Observation}, so the only thing it can change is a
 * belief. A jammer cannot write to a ship, a decoy cannot move a hull, and a future spoof that
 * tried to would have nothing to write to.
 *
 * <p>Effects are keyed by the pair — who is reading, and what they are reading — and bounded. A
 * registration replaces the previous effect for that pair rather than
 * stacking, because stacked caps and decoys compose into behaviour nobody can
 * predict from any one effect — and an unbounded per-target list is a leak of a different kind.
 */
@CalledOn(ThreadRole.GAME)
public final class SpoofOverlay {

    private final Map<SpoofEffect.Link, SpoofEffect> effects = new LinkedHashMap<>();

    /**
     * Registers or replaces the effect on one target.
     *
     * @param effect the effect
     */
    public void apply(SpoofEffect effect) {
        Objects.requireNonNull(effect, "effect");
        effects.put(effect.link(), effect);
    }

    /**
     * Removes any effect on one observer reading one target.
     *
     * @param link the pair whose effect to drop
     */
    public void clear(SpoofEffect.Link link) {
        effects.remove(Objects.requireNonNull(link, "link"));
    }

    /**
     * Drops effects that have expired.
     *
     * @param now the current tick
     * @return how many were dropped
     */
    public int expire(TickStamp now) {
        Objects.requireNonNull(now, "now");
        List<SpoofEffect.Link> expired = new ArrayList<>();
        effects.forEach((link, effect) -> {
            if (!effect.activeAt(now)) {
                expired.add(link);
            }
        });
        expired.forEach(effects::remove);
        return expired.size();
    }

    /**
     * The effect in force on one observer reading one target.
     *
     * @param observerShip the hull doing the observing
     * @param target the ship being observed
     * @param now the current tick
     * @return the effect, empty when none is in force
     */
    public Optional<SpoofEffect> effectOn(ShipKey observerShip, ShipKey target, TickStamp now) {
        Objects.requireNonNull(observerShip, "observerShip");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        return Optional.ofNullable(effects.get(new SpoofEffect.Link(observerShip, target)))
                .filter(effect -> effect.activeAt(now));
    }

    /**
     * Rewrites one observation according to whatever is in force.
     *
     * @param observerShip the hull that earned this return
     * @param observation the genuine return
     * @return the return the observer will actually get, marked spoofed whenever an effect was in
     *     force — including an effect that happened to change nothing, because "a jammer was
     *     running" is what a diagnostic needs to answer, not "the jammer succeeded"
     */
    public Observation distort(ShipKey observerShip, Observation observation) {
        Objects.requireNonNull(observerShip, "observerShip");
        Objects.requireNonNull(observation, "observation");
        Optional<SpoofEffect> held =
                effectOn(observerShip, observation.target(), observation.at());
        if (held.isEmpty()) {
            return observation;
        }
        SpoofEffect effect = held.get();
        ScanTier tier = observation.tier().atLeast(effect.tierCap())
                ? effect.tierCap()
                : observation.tier();
        ContactEstimate estimate = effect.falseEstimate().orElse(observation.estimate());
        List<BelievedField> believed = new ArrayList<>(observation.believed().size());
        for (BelievedField field : observation.believed()) {
            if (effect.suppressed().contains(field.field()) || field.field() == KnowledgeField.SHIELD_ASPECT
                    || field.field() == KnowledgeField.HULL_POLARIZATION) {
                continue;
            }
            Optional<BelievedField> kept = rebuilt(field, estimate, tier);
            kept.ifPresent(believed::add);
        }
        return new Observation(
                observation.target(),
                tier,
                observation.confidence().atLeast(effect.confidenceCap())
                        ? effect.confidenceCap()
                        : observation.confidence(),
                estimate,
                observation.provenance(),
                believed,
                observation.at(),
                true);
    }

    /**
     * Carries one believed value through the effect, at the capped tier.
     *
     * <p>The two kinematic fields are rebuilt rather than tested. Replacing
     * {@link Observation#estimate()} alone would be theatre: the estimate is server-side, and what
     * a client actually plots is {@link KnowledgeField#ESTIMATED_POSITION} and
     * {@link KnowledgeField#ESTIMATED_VELOCITY}, which {@link TruthReduction} already derived. A
     * decoy that did not rewrite those two would hide nothing while the true coordinates shipped
     * anyway.
     *
     * <p>Rebuilding is also what lets a tier cap <em>coarsen</em> a plot instead of erasing it.
     * Decay has to drop a value it cannot honestly re-derive, because the truth behind it is gone;
     * an overlay still holds the estimate, so a jam that caps an analysis to a classification
     * yields a banded position rather than none at all. Every other field has no such source and
     * is dropped when the capped tier no longer grants its precision.
     *
     * @return the value to keep, or empty when the capped tier no longer discloses it
     */
    private static Optional<BelievedField> rebuilt(
            BelievedField field, ContactEstimate estimate, ScanTier tier) {
        DisclosurePrecision precision =
                DisclosureMatrix.INSTANCE.row(field.field()).precisionAt(tier);
        return switch (field.field()) {
            case ESTIMATED_POSITION -> precision == DisclosurePrecision.ABSENT
                    ? Optional.empty()
                    : Optional.of(new BelievedField(field.field(), TruthReduction.quantised(
                            estimate.position().x(), estimate.position().y(),
                            estimate.position().z(), precision), precision));
            case ESTIMATED_VELOCITY -> precision == DisclosurePrecision.ABSENT
                    ? Optional.empty()
                    : Optional.of(new BelievedField(field.field(), TruthReduction.quantised(
                            estimate.velocity().x(), estimate.velocity().y(),
                            estimate.velocity().z(), precision), precision));
            default -> field.survivesAt(tier) ? Optional.of(field) : Optional.empty();
        };
    }
}
