package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.contract.warp.WarpSurveyProjection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0193: what her crew's charting instruments have read ahead of their ship in warp, as last sent on
 * {@code voidcraft:warp_survey}, for a screen to draw. It holds exactly what the server sent and nothing it worked out
 * itself: the picture is replaced whole by each one received and dropped on a new connection. Charts only: chart keys
 * and names, never a coordinate, a ship or a station's state.
 *
 * <p>What it offers to draw ({@link WarpSurveyProjection}):
 * <ul>
 *   <li>{@code survey()}, while she holds a survey: {@code lane} (a chart key), {@code from} and {@code toward} (each a
 *       {@code Place}: chart {@code key} and {@code name}), {@code underway} (in warp on that lane now; false once she
 *       arrived, dropped out or aborted, when what she read is kept and nothing more is read) and {@code instruments},
 *       one per kind she has used, at most 3: {@code instrument} (PLANET_SCANNER, DEEP_PLANET_SCANNER or
 *       STELLAR_SCANNER), {@code grade}, {@code donePermille} (0 to 1000 of what that class can read) and
 *       {@code reading} (whether it reads now).</li>
 *   <li>{@code finds()}, newest first, at most 24: each {@code destination} (a {@code Place}), {@code level} (CHARTED,
 *       SURVEYED or RESOLVED: what she knows of it now), the {@code instrument} and {@code grade} that found it, the
 *       server {@code tick} it was found at (see {@link #ageTicks}) and {@code current} (part of the survey she holds
 *       now); {@code omittedFinds()} older ones were left out.</li>
 * </ul>
 */
public final class WarpSurveyView {

    private static volatile Held held = new Held(WarpSurveyProjection.NONE, 0);

    private record Held(WarpSurveyProjection picture, long receivedNanos) {
    }

    private WarpSurveyView() {
    }

    /** @return the picture last received, or nothing before any */
    public static WarpSurveyProjection current() {
        return held.picture();
    }

    /** @return her survey ahead, while she holds one */
    public static Optional<WarpSurveyProjection.Toward> survey() {
        return held.picture().survey();
    }

    /** @return her finds, newest first */
    public static List<WarpSurveyProjection.Find> finds() {
        return held.picture().finds();
    }

    /**
     * How long ago a find was made, by the server's tick when the picture was made plus how long this client has held
     * the picture (20 ticks a second).
     *
     * @param find a find of the current picture
     * @param nowNanos {@link System#nanoTime()} now
     * @return its age, ticks, never negative
     */
    public static long ageTicks(WarpSurveyProjection.Find find, long nowNanos) {
        Held now = held;
        long sinceReceived = Math.max(0, nowNanos - now.receivedNanos()) / 50_000_000L;
        return Math.max(0, now.picture().asOfTick() - find.tick()) + sinceReceived;
    }

    /**
     * @param picture the picture just received
     * @param nowNanos {@link System#nanoTime()} when it arrived
     */
    static void received(WarpSurveyProjection picture, long nowNanos) {
        held = new Held(Objects.requireNonNull(picture, "picture"), nowNanos);
    }

    /** A new connection, or none. */
    static void forget() {
        held = new Held(WarpSurveyProjection.NONE, 0);
    }
}
