package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.inventory.ContainerData;

/** Lossless sixteen-bit packing for viewscreen menu fields. */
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

    static void writeLong(ContainerData data, int firstIndex, long value) {
        for (int word = 0; word < Long.SIZE / Short.SIZE; word++) {
            data.set(firstIndex + word, (int) ((value >>> (word * Short.SIZE)) & 0xFFFFL));
        }
    }

    static long readLong(ContainerData data, int firstIndex) {
        long value = 0L;
        for (int word = 0; word < Long.SIZE / Short.SIZE; word++) {
            value |= (long) word(data, firstIndex + word) << (word * Short.SIZE);
        }
        return value;
    }

    private static int word(ContainerData data, int index) {
        return data.get(index) & 0xFFFF;
    }
}
