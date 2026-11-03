package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The Tactical console's firing-feedback line: what the server said the seat's last press did
 * (ADR-0067), in words and a colour, and how long ago.
 *
 * <p>Pure and engine-agnostic. It reads one {@link FireResult} the server decided and derives
 * nothing about the shot: whether it hit, what it hit, and whether the thing it hit was the seat's
 * designated contact are all fields of the result. A beam the client drew is never evidence of a
 * hit here. The line names a struck ship only by the seat's own contact token, the number its
 * target section and lock indicator show.
 *
 * <p>A result is prominent for {@link #FRESH_TICKS}, then drawn as stale until {@link #SHOWN_TICKS},
 * and then the line reads as waiting for the next press; the age travels with it either way.
 */
public final class FireFeedbackPresentation {

    /** How long a result keeps its outcome's colour, in client ticks. */
    public static final long FRESH_TICKS = 6L * 20L;

    /** How long a result is shown at all, in client ticks. */
    public static final long SHOWN_TICKS = 60L * 20L;

    private static final long TICKS_PER_SECOND = 20L;

    private FireFeedbackPresentation() {
    }

    /**
     * One drawn feedback line.
     *
     * @param text the result, in words
     * @param state the colour it is drawn in
     * @param age how long ago the server decided it, empty when there is no result to age
     */
    public record Line(ConsoleText text, ConsoleState state, Optional<ConsoleText> age) {

        public Line {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(age, "age");
        }
    }

    /**
     * The line for the seat's latest result.
     *
     * @param latest the most recently changed result, empty before the seat has pressed anything
     * @param ageTicks client ticks since this client received that result in its current form
     * @return the line
     */
    public static Line lineOf(Optional<FireResult> latest, long ageTicks) {
        Objects.requireNonNull(latest, "latest");
        if (latest.isEmpty() || ageTicks > SHOWN_TICKS) {
            return new Line(ConsoleText.of("voidcraft.fire.idle"), ConsoleState.DISABLED, Optional.empty());
        }
        FireResult result = latest.get();
        ConsoleText text = ConsoleText.of("voidcraft.fire.line", mountOf(result), headlineOf(result),
                relationOf(result), detailOf(result));
        ConsoleState state = ageTicks > FRESH_TICKS ? ConsoleState.STALE : stateOf(result);
        return new Line(text, state, Optional.of(ConsoleText.of("voidcraft.fire.age",
                Math.max(0L, ageTicks) / TICKS_PER_SECOND)));
    }

    /**
     * The colour an outcome is drawn in while fresh: a hit on the designated contact is the normal
     * case; a hit on anything else, a miss or a lost round is a warning; a refusal, a shot the claims
     * refused and a shot into the firing ship itself demand action; a shot still in flight is stale
     * until it ends.
     *
     * @param result the result
     * @return its state
     */
    static ConsoleState stateOf(FireResult result) {
        return switch (result.outcome()) {
            case HIT_SHIELD, HIT_HULL -> result.relation() == FireTargetRelation.DESIGNATED
                    ? ConsoleState.NORMAL : ConsoleState.WARNING;
            case FIRED, LAUNCHED -> ConsoleState.STALE;
            case MISS, UNRESOLVED, DUD, INTERCEPTED, EXPIRED, HIT_WORLD_BLOCK, HIT_PERSONNEL -> ConsoleState.WARNING;
            case REFUSED, NOT_AUTHORISED, HIT_OWN_HULL -> ConsoleState.CRITICAL;
        };
    }

    private static ConsoleText mountOf(FireResult result) {
        String key = result.mount() == FireMount.WEAPON
                ? "voidcraft.fire.mount.weapon" : "voidcraft.fire.mount.launcher";
        return result.slot() > 0
                ? ConsoleText.of(key, result.slot())
                : ConsoleText.of(key + ".unknown");
    }

    private static ConsoleText headlineOf(FireResult result) {
        if (result.outcome() == FireOutcome.REFUSED) {
            FireRefusal refusal = result.refusal().orElseThrow();
            return refusal == FireRefusal.COOLDOWN
                    ? ConsoleText.of("voidcraft.fire.refused_cooldown", result.cooldownSeconds())
                    : ConsoleText.of("voidcraft.fire.refused", ConsoleText.of(refusalKey(refusal)));
        }
        return ConsoleText.of("voidcraft.fire.outcome." + result.outcome().name().toLowerCase(Locale.ROOT));
    }

    /**
     * The lang key of one refusal's words.
     *
     * @param refusal the refusal
     * @return its key
     */
    public static String refusalKey(FireRefusal refusal) {
        return "voidcraft.fire.refusal." + refusal.name().toLowerCase(Locale.ROOT);
    }

    private static ConsoleText relationOf(FireResult result) {
        return switch (result.relation()) {
            case NONE -> ConsoleText.of("voidcraft.fire.empty");
            case DESIGNATED -> ConsoleText.of("voidcraft.fire.relation.designated",
                    result.contact().orElseThrow().value());
            case OTHER_CONTACT -> ConsoleText.of("voidcraft.fire.relation.other",
                    result.contact().orElseThrow().value());
            case UNIDENTIFIED -> ConsoleText.of("voidcraft.fire.relation.unidentified");
        };
    }

    private static ConsoleText detailOf(FireResult result) {
        return switch (result.outcome()) {
            case HIT_SHIELD -> ConsoleText.of(result.faceCollapsed()
                            ? "voidcraft.fire.detail.shield_collapsed" : "voidcraft.fire.detail.shield_held",
                    regionOf(result.face().orElseThrow()), result.absorbed());
            case HIT_HULL -> result.face().isPresent()
                    ? ConsoleText.of("voidcraft.fire.detail.hull_through", regionOf(result.face().get()),
                            result.absorbed(), result.blocksDestroyed(), result.blocksDamaged(), result.componentsHit())
                    : ConsoleText.of("voidcraft.fire.detail.hull", result.blocksDestroyed(), result.blocksDamaged(),
                            result.componentsHit());
            case HIT_OWN_HULL -> ConsoleText.of("voidcraft.fire.detail.own_hull", result.blocksDestroyed(),
                    result.blocksDamaged(), result.componentsHit());
            case MISS -> missDetail(result);
            case NOT_AUTHORISED -> ConsoleText.of("voidcraft.fire.detail.not_authorised");
            default -> ConsoleText.of("voidcraft.fire.empty");
        };
    }

    private static ConsoleText missDetail(FireResult result) {
        ConsoleText facing = result.mountFacing()
                .map(region -> ConsoleText.of("voidcraft.fire.detail.faces", regionOf(region)))
                .orElse(ConsoleText.of("voidcraft.fire.empty"));
        if (result.offAxisDegrees() < 0) {
            return ConsoleText.of("voidcraft.fire.detail.miss_undesignated", facing);
        }
        if (result.maxRangeMetres() > 0 && result.rangeMetres() > result.maxRangeMetres()) {
            return ConsoleText.of("voidcraft.fire.detail.miss_range", facing, result.rangeMetres(),
                    result.maxRangeMetres());
        }
        return ConsoleText.of("voidcraft.fire.detail.miss_axis", facing, result.offAxisDegrees());
    }

    private static ConsoleText regionOf(ShieldRegion region) {
        return ConsoleText.of("voidcraft.fire.face." + region.name().toLowerCase(Locale.ROOT));
    }
}
