package dev.voidcraft.verification.contact;

import java.util.Arrays;

/** First entry time and selected sliding plane for a cell pair within one callback. */
final class ContactIndex {
    // The low word is the second cell id. It follows all first-body ids so zero cannot occur.
    private long[] keys = new long[128];
    private double[] times = new double[128];
    private byte[] planes = new byte[128];
    private int size;

    void clear() {
        Arrays.fill(keys, 0);
        size = 0;
    }

    private int slot(long key) {
        long mix = (key ^ (key >>> 33)) * 0xff51afd7ed558ccdL;
        int mask = keys.length - 1;
        int i = (int) (mix ^ (mix >>> 33)) & mask;
        while (keys[i] != 0 && keys[i] != key) i = (i + 1) & mask;
        return i;
    }

    private void grow() {
        long[] old = keys;
        double[] previous = times;
        byte[] selected = planes;
        keys = new long[Math.multiplyExact(old.length, 2)];
        times = new double[keys.length];
        planes = new byte[keys.length];
        for (int i = 0; i < old.length; i++) {
            if (old[i] == 0) continue;
            int j = slot(old[i]);
            keys[j] = old[i];
            times[j] = previous[i];
            planes[j] = selected[i];
        }
    }

    private int reserve(long key) {
        if (key == 0) throw new IllegalArgumentException("zero contact id");
        int i = slot(key);
        if (keys[i] != 0) return i;
        if (size >= keys.length / 2) {
            grow();
            i = slot(key);
        }
        size++;
        keys[i] = key;
        planes[i] = -1;
        times[i] = Double.NaN;
        return i;
    }

    double time(long key) {
        int i = slot(key);
        return keys[i] == 0 ? Double.NaN : times[i];
    }

    int plane(long key) {
        int i = slot(key);
        return keys[i] == 0 ? -1 : planes[i];
    }

    void enter(long key, double time) {
        int i = reserve(key);
        times[i] = time;
    }

    void slide(long key, int plane) {
        if (plane < 0 || plane >= 60) throw new IllegalArgumentException("invalid contact plane");
        int i = reserve(key);
        planes[i] = (byte) plane;
    }
}
