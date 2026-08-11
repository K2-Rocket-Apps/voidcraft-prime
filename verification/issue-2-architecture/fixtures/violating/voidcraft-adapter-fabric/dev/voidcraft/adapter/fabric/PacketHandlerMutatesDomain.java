// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a packet handler reaching straight into a domain mutator.
package dev.voidcraft.adapter.fabric;

import dev.voidcraft.domain.power.PowerNetworkSolver;

import net.minecraft.network.FriendlyByteBuf;

/** Illustrative transport class that applies a client payload directly. */
public final class PacketHandlerMutatesDomain {

    public void onPacket(FriendlyByteBuf buffer, PowerNetworkSolver solver) {
        solver.hashCode();
    }
}
