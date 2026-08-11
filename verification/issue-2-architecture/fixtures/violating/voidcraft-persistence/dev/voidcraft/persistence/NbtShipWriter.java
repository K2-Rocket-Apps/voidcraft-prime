// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: persistence coupling to a Minecraft storage type.
package dev.voidcraft.persistence;

import net.minecraft.nbt.CompoundTag;

/** Illustrative codec that persists through a Minecraft tag type directly. */
public final class NbtShipWriter {

    public CompoundTag write() {
        return new CompoundTag();
    }
}
