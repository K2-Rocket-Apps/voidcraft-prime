package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * Turns a flak cannon's line toward a designation in to the cannon's arc (Issue #716, Stage 7).
 *
 * <p>A seat that has designated a target fires its flak at it, single shot or Barrage alike. A target
 * outside the arc is not refused: the shell goes along the arc's edge nearest the target, as a turret
 * at its traverse stop would fire, and the fuse is then set from that line exactly as for any shot. A
 * line the arc already holds is returned unchanged. Pure arithmetic in the ship's own frame.
 */
public final class FlakAim {

    private FlakAim() {
    }

    /**
     * @param line the ship-local line from the cannon toward its designation
     * @param forward the cannon's facing
     * @param maxDegrees the widest angle off the facing the shot may fly
     * @return a unit line no more than {@code maxDegrees} off {@code forward}, in the plane of
     *     {@code forward} and {@code line}; {@code forward} itself when the line is degenerate or points
     *     straight back
     */
    public static ModelVector clamp(ModelVector line, ModelVector forward, double maxDegrees) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(forward, "forward");
        double fl = forward.length();
        if (!(fl > 1e-9)) {
            throw new IllegalArgumentException("a cannon's facing must not be zero");
        }
        ModelVector f = forward.scaled(1.0 / fl);
        double ll = line.length();
        if (!(ll > 1e-9) || !Double.isFinite(ll)) {
            return f;
        }
        ModelVector l = line.scaled(1.0 / ll);
        double max = Math.toRadians(Math.max(0.0, maxDegrees));
        double cos = Math.max(-1.0, Math.min(1.0, f.dot(l)));
        if (Math.acos(cos) <= max) {
            return l;
        }
        ModelVector across = l.minus(f.scaled(cos));
        double al = across.length();
        if (!(al > 1e-9)) {
            return f;
        }
        return f.scaled(Math.cos(max)).plus(across.scaled(Math.sin(max) / al));
    }
}
