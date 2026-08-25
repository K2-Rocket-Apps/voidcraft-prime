package dev.voidcraft.model.pointdefense;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * What point defense is allowed to know about one incoming threat: which projectile it is and
 * where it currently is. Deliberately minimal: point defense decides whether to engage a threat,
 * not who fired it or with what, so it is never handed a full {@code ProjectileState} carrying
 * attacker, owner, or tuning.
 *
 * @param key the projectile's stable identity
 * @param position where the projectile currently is, in world space
 */
public record ProjectileThreatView(ProjectileKey key, WorldPoint position) {

    public ProjectileThreatView {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(position, "position");
    }
}
