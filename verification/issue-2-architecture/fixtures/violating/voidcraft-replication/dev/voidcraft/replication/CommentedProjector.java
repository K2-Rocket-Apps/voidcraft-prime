// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violations: one import and one reflection string. The block comment
// below names forbidden packages on purpose and must not be reported.
package dev.voidcraft.replication;

/*
 * Historical note: an earlier draft called org.valkyrienskies.core.impl and
 * net.minecraft.server.level.ServerLevel from this module. Both are forbidden
 * and the checker must not report this prose.
 */

import org.valkyrienskies.core.api.ships.ServerShip;

/** Illustrative projector carrying one import and one reflective violation. */
public final class CommentedProjector {

    public String describe() {
        return "org.valkyrienskies.core.api.ships.ServerShip";
    }
}
