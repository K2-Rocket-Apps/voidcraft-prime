// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a client-only type inside a server-side platform module,
// which would classload a client class on a dedicated server.
package dev.voidcraft.adapter.fabric;

import net.minecraft.client.Minecraft;

/** Illustrative server transport that reaches for a client-only type. */
public final class ClientTypeOnServer {

    public int describe(Minecraft client) {
        return client.hashCode();
    }
}
