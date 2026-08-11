// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a dedicated-server type inside a client-only module.
package dev.voidcraft.adapter.vs.client;

import net.minecraft.server.level.ServerLevel;

/** Illustrative client adapter that would classload a server type. */
public final class ServerTypeInClientAdapter {

    public int level(ServerLevel level) {
        return level.hashCode();
    }
}
