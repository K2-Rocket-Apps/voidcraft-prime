// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: an undeclared third-party dependency inside the domain.
package dev.voidcraft.domain.net;

import io.netty.buffer.ByteBuf;

/** Illustrative domain type bound to a transport library. */
public final class UndeclaredExternal {

    public int size(ByteBuf buffer) {
        return buffer.readableBytes();
    }
}
