// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violations: client-side authority, and a dedicated-server type inside
// a presentation module.
package dev.voidcraft.client;

import dev.voidcraft.domain.power.PowerNetworkSolver;

import net.minecraft.server.level.ServerLevel;

/** Illustrative presentation class that decides an authoritative outcome. */
public final class ClientDamageResolver {

    public int resolve(PowerNetworkSolver solver, ServerLevel level) {
        return level.hashCode();
    }
}
