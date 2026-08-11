// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.persistence;

import dev.voidcraft.domain.power.PowerNetworkSolver;
import dev.voidcraft.model.ShipRuntimeId;

import java.nio.ByteBuffer;

/**
 * Illustrative persistence codec. It emits a Voidcraft-owned byte form. The
 * Minecraft storage attachment that writes those bytes lives in the Fabric
 * adapter, which is why no Minecraft NBT type appears in this module.
 */
public final class ShipStateCodec {

    public ByteBuffer encode(ShipRuntimeId ship, PowerNetworkSolver solver) {
        ByteBuffer buffer = ByteBuffer.allocate(Long.BYTES * 2);
        buffer.putLong(ship.value());
        buffer.putLong(ship.epoch());
        return buffer.flip();
    }
}
