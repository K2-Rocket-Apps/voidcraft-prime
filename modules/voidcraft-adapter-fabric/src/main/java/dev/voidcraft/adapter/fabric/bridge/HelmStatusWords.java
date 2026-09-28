package dev.voidcraft.adapter.fabric.bridge;

import java.util.function.IntUnaryOperator;

/**
 * Lossless packing of a wide Helm reading into two sixteen-bit menu slots (Issue #283).
 *
 * <p>Vanilla's {@code ClientboundContainerSetDataPacket} carries each {@code ContainerData} entry as
 * a <b>signed short</b>. An integrated server hands the packet over in memory and never encodes it,
 * so a singleplayer world shows a full {@code int}; a dedicated server encodes it and keeps the low
 * sixteen bits. The Helm console carried its commanded thrust in newtons and its velocities in
 * centimetres a second in one slot each, so the Endeavour's 25 MN of weight support read correctly
 * in singleplayer and as noise on a dedicated server. Every Helm field that can leave the short
 * range now rides in two slots, low word first, exactly as {@code ViewscreenStatusWords} already
 * does for the viewscreen.
 */
public final class HelmStatusWords {

    private HelmStatusWords() {
    }

    /**
     * Writes one {@code int} into two consecutive slots.
     *
     * @param out the status array
     * @param firstIndex the low word's slot
     * @param value the value
     */
    public static void writeInt(int[] out, int firstIndex, int value) {
        out[firstIndex] = value & 0xFFFF;
        out[firstIndex + 1] = (value >>> Short.SIZE) & 0xFFFF;
    }

    /**
     * Writes a rounded {@code double} into two slots, pinned to the {@code int} range rather than
     * wrapped: a reading past two billion is shown as the largest one, not as a negative one.
     *
     * @param out the status array
     * @param firstIndex the low word's slot
     * @param value the value
     */
    public static void writeRounded(int[] out, int firstIndex, double value) {
        long rounded = Double.isFinite(value) ? Math.round(value) : 0L;
        writeInt(out, firstIndex, (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, rounded)));
    }

    /**
     * Reads one {@code int} back out of two consecutive slots, as a client holding sign-extended
     * shorts sees them.
     *
     * @param slots the menu's slots
     * @param firstIndex the low word's slot
     * @return the value
     */
    public static int readInt(IntUnaryOperator slots, int firstIndex) {
        return (slots.applyAsInt(firstIndex) & 0xFFFF) | (slots.applyAsInt(firstIndex + 1) & 0xFFFF) << Short.SIZE;
    }

    /**
     * What a slot holds after the vanilla wire: its low sixteen bits, sign-extended.
     *
     * @param value what the server wrote
     * @return what a dedicated-server client reads
     */
    public static int overTheWire(int value) {
        return (short) value;
    }
}
