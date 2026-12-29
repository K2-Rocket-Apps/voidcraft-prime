package dev.voidcraft.client.planet;

import dev.voidcraft.model.planet.PlanetTransition.Approach;
import dev.voidcraft.model.planet.PlanetTransition.ApproachStatus;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170 D7: what the crew's client shows of a planet crossing, from the server's progress records only.
 * Read-only presentation: it never decides that a crossing succeeded, and shows ARRIVED or RETURNED only when the
 * server said so. Bounded: one record held, a terminal one for {@link #TERMINAL_NANOS}, a live one dropped when
 * nothing has been heard for {@link #STALE_NANOS}, and everything forgotten on disconnect, join or reload.
 */
public final class PlanetTransitionView {
    public static final long TERMINAL_NANOS = 5_000_000_000L;
    public static final long STALE_NANOS = 15_000_000_000L;

    private Progress current;
    private long heardAt;

    /** Takes a record; an older request's record never replaces a newer one's. */
    public void accept(Progress progress, long nowNanos) {
        Objects.requireNonNull(progress, "progress");
        if (current != null && progress.request() != 0 && current.request() != 0
                && progress.request() < current.request() && !expired(nowNanos)) {
            return;
        }
        current = progress;
        heardAt = nowNanos;
    }

    /** Disconnect, join, reload or quarantine: nothing held survives. */
    public void invalidate() {
        current = null;
        heardAt = 0;
    }

    private boolean expired(long nowNanos) {
        if (current == null) { return true; }
        long age = nowNanos - heardAt;
        return current.terminal() ? age > TERMINAL_NANOS : age > STALE_NANOS;
    }

    /** The record to show now, if any. */
    public Optional<Progress> shown(long nowNanos) {
        if (expired(nowNanos)) {
            current = null;
            return Optional.empty();
        }
        return Optional.of(current);
    }

    /** Whether a crossing is under way (shown on Minecraft's level-loading screen while it changes worlds). */
    public boolean crossing(long nowNanos) {
        return shown(nowNanos).filter(p -> p.phase() == Phase.CROSSING || p.phase() == Phase.ARRIVING
                || p.phase() == Phase.FENCED).isPresent();
    }

    /** The headline: what is happening, to which body. */
    public static String headline(Progress p) {
        String body = bodyName(p);
        String what = p.intent() == Intent.LEAVE_ORBIT ? "Leaving " + body + "'s orbit"
                : p.intent() == Intent.ENTER_ORBIT ? "Orbit entry: " + body : "Planet transition: " + body;
        return switch (p.phase()) {
            case APPROACHING -> what + " - " + p.approach().map(a -> statusWord(a.status())).orElse("approaching");
            case QUEUED -> what + " - waiting, #" + p.queuePosition() + " in line";
            case SURVEYING -> what + " - surveying the hull";
            case PREPARING -> what + " - preparing the destination";
            case FENCED -> what + " - systems secured for the crossing";
            case CROSSING -> what + " - crossing";
            case ARRIVING -> what + " - arriving";
            case ARRIVED -> "In " + body + "'s upper orbit";
            case RETURNED -> "Released from " + body + "'s orbit into space";
            case CANCELLED -> what + " - cancelled";
            case REFUSED -> what + " - refused: " + p.refusal().text();
            case QUARANTINED -> what + " - held for an operator";
        };
    }

    /** The detail line, with the stage's bounded work when the server reported one. */
    public static String detail(Progress p) {
        String work = p.percent().map(percent -> " (" + percent + "%)").orElse("");
        return p.detail().isEmpty() ? work.trim() : p.detail() + work;
    }

    /** What an interception's status reads as on the Helm (ADR-0181). */
    public static String statusWord(ApproachStatus status) {
        return switch (status) {
            case INTERCEPTING -> "intercepting";
            case HOLDING_FOR_BODY -> "holding on its track";
            case MANUAL -> "plotted, flying by hand";
            case CAPTURE_IMMINENT -> "capture line ahead";
            case NO_SOLUTION -> "no interception she can fly";
        };
    }

    /**
     * The interception's numbers as one line (ADR-0181): distance to the capture line, closing rate, speed relative to
     * the body, the time to the crossing, and the acceleration the plan counts on. Empty outside an approach.
     */
    public static Optional<String> telemetry(Progress p) {
        return p.approach().map(PlanetTransitionView::telemetry);
    }

    /** As above, for one approach record. */
    public static String telemetry(Approach a) {
        String eta = a.eta().isPresent() ? clock(a.eta().orElseThrow()) : "--:--";
        return String.format(Locale.ROOT, "%s to the line  closing %s  rel %s  ETA %s  %.2f m/s2",
                distance(a.distanceMetres()), speed(a.closingMetresPerSecond()),
                speed(a.relativeSpeedMetresPerSecond()), eta, a.accelerationMetresPerSecondSquared());
    }

    static String distance(double metres) {
        return metres >= 10_000 ? String.format(Locale.ROOT, "%.0f km", metres / 1_000)
                : metres >= 1_000 ? String.format(Locale.ROOT, "%.1f km", metres / 1_000)
                : String.format(Locale.ROOT, "%.0f m", metres);
    }

    static String speed(double metresPerSecond) {
        return String.format(Locale.ROOT, "%.0f m/s", metresPerSecond);
    }

    static String clock(double seconds) {
        long whole = Math.max(0, Math.round(seconds));
        return whole >= 3_600 ? String.format(Locale.ROOT, "%d:%02d:%02d", whole / 3_600, whole / 60 % 60, whole % 60)
                : String.format(Locale.ROOT, "%d:%02d", whole / 60, whole % 60);
    }

    private static String bodyName(Progress p) {
        String path = p.body().path();
        String last = path.substring(path.lastIndexOf('/') + 1);
        return last.isEmpty() ? path
                : Character.toUpperCase(last.charAt(0)) + last.substring(1).toLowerCase(Locale.ROOT);
    }
}
