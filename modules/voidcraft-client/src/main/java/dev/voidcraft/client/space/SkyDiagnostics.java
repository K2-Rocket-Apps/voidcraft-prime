package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What the sky's last frame did with each body, and why (Issue #40's diagnostics): the frame's inspection, kept so a
 * player or a developer can ask "why is that planet a dot", "why is it not drawn" or "what turn and time is it drawn
 * at" and be told by the renderer's own record, not by guessing.
 *
 * <p>The renderer records one {@link Entry} per presented body as it decides, then {@link #commit}s the frame; a
 * reader takes the last committed {@link Frame}, which is immutable. Reading changes nothing, and recording costs a
 * handful of fields per body (at most {@code BodyPresentation#MAX_PER_SKY} of them).
 *
 * <p>Thread ownership: the render thread, which is also the thread the client command that prints it runs on.
 */
public final class SkyDiagnostics {

    /** What became of a body in a frame. */
    public enum Outcome {
        /** Drawn as a cube with the space shader. */
        CUBE,
        /** Drawn as a star's cube of light. */
        STAR,
        /** Drawn as its plain disc because it is too small to hold a surface (see {@link BodyDetail#DISC}). */
        DISC_SMALL,
        /** Drawn as its plain disc because a setting caps it there, though it is big enough to be more. */
        DISC_CAPPED,
        /** Drawn as its plain disc because cube bodies are off (a setting, or a shader pack in use). */
        DISC_SETTING,
        /** Drawn as its plain disc because its shader did not load. */
        DISC_NO_SHADER,
        /** Drawn as its plain disc while its map paints. */
        DISC_PAINTING,
        /** Drawn as its plain disc because its map could not be painted. */
        DISC_MAP_FAILED,
        /** Not drawn: wholly outside the camera's view. */
        CULLED_OFF_SCREEN,
        /** Not drawn: wholly behind a nearer body. */
        CULLED_OCCLUDED
    }

    /**
     * One body in one frame.
     *
     * @param key the body
     * @param category its surface
     * @param star whether it is a star
     * @param depthRank the server's order, 0 the farthest
     * @param apparentDiameterPixels how many pixels across its disc is
     * @param detail the tier it was drawn at, or the one it would have had if it was culled
     * @param outcome what became of it
     * @param spinRadians how far it had turned, the angle it was drawn at
     * @param hasSunward whether the server told it which way its star lies
     * @param nightLight the light its night side keeps, as a fraction of daylight
     */
    public record Entry(CelestialKey key, SurfaceCategory category, boolean star, int depthRank,
            double apparentDiameterPixels, BodyDetail detail, Outcome outcome, double spinRadians,
            boolean hasSunward, double nightLight) {

        public Entry {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(outcome, "outcome");
        }
    }

    /**
     * One committed frame.
     *
     * @param number how many frames have been committed since the last reset
     * @param gameTime the client's synced game time the frame was drawn at, in ticks
     * @param partialTick how far into the next tick it was, 0 to 1
     * @param secondaryPass whether it was the viewscreen's nested pass
     * @param skyRevision the revision of the sky it was drawn from
     * @param skyAvailable whether the server had given this client a sky
     * @param passNanos the render thread's time in the celestial pass, in nanoseconds
     * @param entries every presented body
     * @param refusal why the last sky the server sent was refused, or empty
     */
    public record Frame(long number, long gameTime, float partialTick, boolean secondaryPass, long skyRevision,
            boolean skyAvailable, long passNanos, List<Entry> entries, Optional<String> refusal) {

        public Frame {
            entries = List.copyOf(entries);
            Objects.requireNonNull(refusal, "refusal");
        }

        /** @return how many bodies had this outcome */
        public int count(Outcome outcome) {
            int n = 0;
            for (Entry entry : entries) {
                if (entry.outcome() == outcome) {
                    n++;
                }
            }
            return n;
        }

        /** @return how many bodies were drawn at all, by any means */
        public int drawn() {
            return entries.size() - count(Outcome.CULLED_OFF_SCREEN) - count(Outcome.CULLED_OCCLUDED);
        }

        /** @return the frame as display lines */
        public List<String> lines() {
            List<String> lines = new ArrayList<>();
            lines.add(String.format(Locale.ROOT,
                    "sky frame %d (%s): game time %d + %.2f, sky revision %d%s; %d bodies: %d cubes, %d stars, "
                            + "%d discs, %d culled; celestial pass %.3f ms",
                    number, secondaryPass ? "viewscreen pass" : "main view", gameTime, partialTick, skyRevision,
                    skyAvailable ? "" : " (no sky from the server)", entries.size(), count(Outcome.CUBE),
                    count(Outcome.STAR), count(Outcome.DISC_SMALL) + count(Outcome.DISC_CAPPED)
                            + count(Outcome.DISC_SETTING)
                            + count(Outcome.DISC_NO_SHADER) + count(Outcome.DISC_PAINTING)
                            + count(Outcome.DISC_MAP_FAILED),
                    count(Outcome.CULLED_OFF_SCREEN) + count(Outcome.CULLED_OCCLUDED), passNanos / 1.0e6));
            for (Entry entry : entries) {
                lines.add(String.format(Locale.ROOT,
                        "  %s %s rank %d: %.1f px across, %s, %s, turned %.3f rad, night %.0f%%%s", entry.key(),
                        entry.category().id(), entry.depthRank(), entry.apparentDiameterPixels(), entry.detail(),
                        entry.outcome(), entry.spinRadians(), entry.nightLight() * 100.0,
                        entry.star() || entry.hasSunward() ? "" : ", no star to light it"));
            }
            // Said once, with the main view: it is the client's, not the pass's.
            if (!secondaryPass) {
                refusal.ifPresent(reason -> lines.add("  the last sky the server sent was refused: " + reason));
            }
            return lines;
        }
    }

    /**
     * Why a body drawn as a {@link BodyDetail#DISC} is one: a setting capped it there although it is big enough to be
     * more, or it is too small. Only a cap of {@code DISC} can make a body a disc, so with any other cap it is small,
     * whatever size it is: a body the tier's hysteresis holds a disc just past the boundary is small, not capped.
     *
     * @param diameterPixels how many pixels across it is
     * @param cap the best tier the frame allowed
     * @return {@link Outcome#DISC_CAPPED} or {@link Outcome#DISC_SMALL}
     */
    public static Outcome discOutcome(double diameterPixels, BodyDetail cap) {
        Objects.requireNonNull(cap, "cap");
        return cap == BodyDetail.DISC && BodyDetail.choose(diameterPixels, null, BodyDetail.FULL) != BodyDetail.DISC
                ? Outcome.DISC_CAPPED : Outcome.DISC_SMALL;
    }

    private long committed;
    private List<Entry> building = new ArrayList<>();
    private Frame last;

    /** Starts a frame, dropping any that was started and not committed. */
    public void begin() {
        building = new ArrayList<>();
    }

    /** @param entry one body's record in the frame being built */
    public void record(Entry entry) {
        building.add(Objects.requireNonNull(entry, "entry"));
    }

    /**
     * Ends the frame being built, making it the last one.
     *
     * @param gameTime the game time it was drawn at
     * @param partialTick the partial tick
     * @param secondaryPass whether it was the viewscreen's nested pass
     * @param skyRevision the sky's revision
     * @param skyAvailable whether the server had given this client a sky
     * @param passNanos the time in the celestial pass
     * @param refusal why the last sky was refused, if it was
     */
    public void commit(long gameTime, float partialTick, boolean secondaryPass, long skyRevision,
            boolean skyAvailable, long passNanos, Optional<String> refusal) {
        last = new Frame(++committed, gameTime, partialTick, secondaryPass, skyRevision, skyAvailable, passNanos,
                building, refusal);
        building = new ArrayList<>();
    }

    /** @return the last committed frame, if any */
    public Optional<Frame> last() {
        return Optional.ofNullable(last);
    }

    /** Forgets every frame: a new world, a new dimension. */
    public void reset() {
        committed = 0L;
        building = new ArrayList<>();
        last = null;
    }
}
