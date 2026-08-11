// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: decoding client bytes in the one module that can reach the
// domain.
package dev.voidcraft.bootstrap;

import dev.voidcraft.domain.power.PowerNetworkSolver;

import net.minecraft.network.FriendlyByteBuf;

/** Illustrative composition root that also handles packets. */
public final class PacketRegistrationInRoot {

    public void onPacket(FriendlyByteBuf buffer, PowerNetworkSolver solver) {
        solver.hashCode();
    }
}
