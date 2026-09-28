package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.inventory.ContainerData;

/**
 * Lossless sixteen-bit packing for viewscreen menu fields. Since ADR-0078 a screen syncs no component
 * key, so only the camera cell's coordinates need more than one word.
 */
final class ViewscreenStatusWords {

    private ViewscreenStatusWords() {
    }

    static void writeInt(ContainerData data, int firstIndex, int value) {
        data.set(firstIndex, value & 0xFFFF);
        data.set(firstIndex + 1, (value >>> Short.SIZE) & 0xFFFF);
    }

    static int readInt(ContainerData data, int firstIndex) {
        return word(data, firstIndex) | word(data, firstIndex + 1) << Short.SIZE;
    }

    private static int word(ContainerData data, int index) {
        return data.get(index) & 0xFFFF;
    }
}
