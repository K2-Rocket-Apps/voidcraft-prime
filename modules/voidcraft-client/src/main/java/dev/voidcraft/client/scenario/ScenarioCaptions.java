package dev.voidcraft.client.scenario;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import java.util.Objects;
import java.util.Optional;

/**
 * The client's one scenario caption (chasestage, 2026-12-30): the latest the server sent, until its time is up, the
 * next
 * takes its place or {@link ScenarioCaption#CLEAR} takes it away. What a screen draws it from; it is not drawn here.
 * Times are the client's own {@code System.nanoTime()}.
 */
public final class ScenarioCaptions {

    private static final long NANOS_A_TICK = 50_000_000L;
    /** How long the chat shows a line it was sent. */
    private static final long CHAT_NANOS = 10_000_000_000L;

    /**
     * The caption to show now.
     *
     * @param caption what the server sent
     * @param ageSeconds how long it has been shown
     * @param leftSeconds how long it stays
     * @param sequence how many captions this client has been sent, this one counted: a new number is a new caption,
     *     even when its words are the same as the last
     */
    public record Shown(ScenarioCaption caption, double ageSeconds, double leftSeconds, long sequence) {
    }

    private ScenarioCaption caption;
    private long since;
    /** When the last caption's time is up, or was. */
    private long quietFrom;
    private long sequence;

    /**
     * @param caption what the server sent
     * @param nowNanos when it came
     */
    public synchronized void accept(ScenarioCaption caption, long nowNanos) {
        Objects.requireNonNull(caption, "caption");
        this.caption = caption.clears() ? null : caption;
        this.since = nowNanos;
        this.quietFrom = nowNanos + caption.holdTicks() * NANOS_A_TICK;
        sequence++;
    }

    /**
     * @param nowNanos now
     * @return the caption to show, if one is shown
     */
    public synchronized Optional<Shown> current(long nowNanos) {
        if (caption == null) {
            return Optional.empty();
        }
        long age = nowNanos - since;
        long hold = caption.holdTicks() * NANOS_A_TICK;
        if (age >= hold) {
            caption = null;
            return Optional.empty();
        }
        return Optional.of(new Shown(caption, age / 1e9, (hold - age) / 1e9, sequence));
    }

    /**
     * @param nowNanos now
     * @return whether the scenario has words up, or had until so lately that the chat still shows the same ones
     */
    public synchronized boolean speaks(long nowNanos) {
        return sequence > 0 && nowNanos - quietFrom <= CHAT_NANOS;
    }

    /** Forgets the caption: the client left the server. */
    public synchronized void clear() {
        caption = null;
        sequence = 0;
    }
}
